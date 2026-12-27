package com.balarmi.watch

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.balarmi.alarm.Ringer
import com.balarmi.core.Charge
import com.balarmi.core.Engine
import com.balarmi.core.Moment
import com.balarmi.core.Pace
import com.balarmi.core.Phase
import com.balarmi.core.Reading
import com.balarmi.core.State
import com.balarmi.data.Prefs

/**
 * The one place that knows what is going on. Battery news, timers and taps all end up here, the
 * [Engine] decides what they mean, and the answer becomes sound, notifications and the next
 * wake-up. Everything runs on the main thread.
 */
class Watcher(private val context: Context, private val prefs: Prefs) {

    val notes = Notes(context)
    private val ringer = Ringer(context, prefs)
    private val pace = Pace()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = ArrayList<() -> Unit>()
    private val checkAgain = Runnable { check() }
    private val testOver = Runnable { endTest() }
    private val resend = Runnable { resendAlarm() }
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)

    var state = prefs.load()
        private set

    /** The sound is only a test. */
    var testing = false
        private set

    /** The service is up, so sound and notifications are allowed. */
    var running = false
        private set

    /** The level is going up. A charge limit can stop it while the phone is still plugged in. */
    var gaining = false
        private set

    private var screenOpen = false
    private var inFront = false
    private var powered = false
    private var listening = false

    /** Which ring is sounding, or 0. */
    private var sounding = 0

    /** When the next wake-up is planned, or 0. */
    private var wakeAt = 0L

    private val powerNews = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // The battery level can lag a moment behind this, so keep listening for it.
            powered = i.action == Intent.ACTION_POWER_CONNECTED
            if (powered) notes.hidden = false
            listen()
            check()
        }
    }

    private val batteryNews = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = look(i)
    }

    /** The service is in the foreground. Safe to call again at any time. */
    fun start() {
        if (!running) {
            running = true
            context.listen(powerNews, Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED)
            if (state.phase != Phase.RINGING) notes.clearAlarm()
            notes.missed(state)
            Wakes.keepJob(context)
        }
        wakeAt = 0
        check()
        act()
    }

    /** The service is going away. Planned wake-ups stay, so that they can bring it back. */
    fun stop() {
        if (!running) return
        running = false
        context.unregisterReceiver(powerNews)
        main.removeCallbacks(checkAgain)
        if (sounding > 0) ringer.stop()
        sounding = 0
        listen()
    }

    /** Looks at the battery and the clock, and does whatever is due. */
    fun check() {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let(::look)
    }

    fun setOn(on: Boolean) {
        prefs.on = on
        change(Engine.switch(state, on))
        if (on) {
            WatchService.start(context)
        } else {
            stop()
            context.stopService(Intent(context, WatchService::class.java))
            Wakes.cancelAll(context)
            notes.clear()
        }
    }

    fun setTarget(target: Int) {
        prefs.target = target
        change(Engine.aim(state, target))
    }

    /** Stops a ringing alarm, or settles a missed one. */
    fun answer() = change(Engine.answer(state))

    fun test() {
        if (sounding > 0) return
        testing = true
        ringer.start()
        main.postDelayed(testOver, TEST_MS)
        tellListeners()
    }

    fun endTest() {
        if (!testing) return
        testing = false
        main.removeCallbacks(testOver)
        ringer.stop()
        tellListeners()
    }

    /** The main screen shows the level even when nothing is being watched. */
    fun setScreenOpen(open: Boolean) {
        screenOpen = open
        listen()
        if (open) check()
    }

    /**
     * One of Balarmi's screens came to the front, or left it. The alarm pops up over other apps, but
     * here it would only cover the alarm screen.
     */
    fun setInFront(front: Boolean) {
        inFront = front
        main.removeCallbacks(resend)
        // Going from one of the screens to the other takes a moment, and doesn't count as leaving.
        if (front) resendAlarm() else main.postDelayed(resend, LEAVING_MS)
    }

    fun addListener(l: () -> Unit) {
        listeners += l
    }

    fun removeListener(l: () -> Unit) {
        listeners -= l
    }

    /** How long until the alarm, or 0 if unknown. */
    fun minutesLeft(s: State = state) =
        if (s.phase == Phase.WATCHING) pace.minutesLeft(s.level, s.target) else 0

    /** Settings outside the state changed, such as the alarm volume. */
    fun refresh() {
        if (running) notes.update(state, minutesLeft())
        tellListeners()
    }

    private fun look(i: Intent) {
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return
        val reading = Reading(
            level = level * 100 / scale,
            plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
            charge = when (i.getIntExtra(BatteryManager.EXTRA_STATUS, 0)) {
                BatteryManager.BATTERY_STATUS_CHARGING -> Charge.CHARGING
                BatteryManager.BATTERY_STATUS_FULL -> Charge.FULL
                // Plugged in, but not gaining: a charge limit, or a charger that is too weak.
                BatteryManager.BATTERY_STATUS_NOT_CHARGING,
                BatteryManager.BATTERY_STATUS_DISCHARGING -> Charge.HOLDING
                else -> Charge.OTHER
            },
        )
        val now = now()
        if (reading.plugged) pace.add(reading.level, now.elapsed) else pace.reset()
        change(Engine.read(Engine.tick(state, now), reading, now))

        val gains = reading.plugged &&
            reading.charge != Charge.FULL && reading.charge != Charge.HOLDING
        if (gains == gaining) return
        gaining = gains
        tellListeners()
    }

    private fun change(new: State) {
        val old = state
        if (new == old) return
        state = new
        prefs.save(new)
        if (new.held != old.held) notes.held(new)
        if (new.unanswered != old.unanswered || new.phase != old.phase) notes.missed(new)
        if (running) act()
        tellListeners()
    }

    /** Makes the outside world match the state. */
    private fun act() {
        val ring = if (state.phase == Phase.RINGING) state.rings else 0
        if (ring != sounding) {
            sounding = ring
            if (ring > 0) {
                testing = false
                main.removeCallbacks(testOver)
                ringer.start()
                notes.alarm(state, popUp = !inFront)
            } else {
                ringer.stop()
                notes.clearAlarm()
            }
        }
        notes.update(state, minutesLeft())
        listen()
        plan()
    }

    /** Makes the alarm notification fit what is in front now. */
    private fun resendAlarm() {
        // Turning the screen off doesn't close the alarm screen. On a locked phone nothing pops up, but
        // the alarm screen would open again, right after someone left it.
        if (sounding == 0 || !power.isInteractive || keyguard.isKeyguardLocked) return
        notes.alarm(state, popUp = !inFront)
    }

    /** Battery news is only wanted during a charge or while someone is looking. */
    private fun listen() {
        val want = screenOpen || running && (state.plugged || powered)
        if (want == listening) return
        listening = want
        if (want) {
            context.listen(batteryNews, Intent.ACTION_BATTERY_CHANGED)
        } else {
            context.unregisterReceiver(batteryNews)
        }
    }

    private fun plan() {
        val now = now()
        main.removeCallbacks(checkAgain)
        if (state.dueAt > 0) main.postDelayed(checkAgain, state.dueAt - now.elapsed)

        val at = Engine.wakeAt(state, now, pace.msPerPercent())
        // Battery news comes often. A wake-up that is already close to the right time will do.
        val closeEnough = wakeAt > now.elapsed && wakeAt <= at && at - wakeAt < 20_000
        if (at == wakeAt || closeEnough) return
        wakeAt = at
        if (at == 0L) Wakes.cancel(context) else Wakes.at(context, at, wakePhone = state.plugged)
    }

    private fun tellListeners() = listeners.toTypedArray().forEach { it() }

    private fun now() = Moment(SystemClock.elapsedRealtime(), System.currentTimeMillis())

    private companion object {
        const val TEST_MS = 60_000L
        const val LEAVING_MS = 1_000L
    }
}

/** Registers for news from Android itself. */
fun Context.listen(receiver: BroadcastReceiver, vararg actions: String) {
    val filter = IntentFilter()
    actions.forEach(filter::addAction)
    if (Build.VERSION.SDK_INT >= 33) {
        registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
    } else {
        registerReceiver(receiver, filter)
    }
}
