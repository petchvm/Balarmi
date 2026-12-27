package com.balarmi

import android.app.Activity
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.balarmi.core.Engine
import com.balarmi.core.Phase
import com.balarmi.ui.BatteryView
import com.balarmi.ui.Problem
import com.balarmi.watch.WatchService
import com.balarmi.watch.listen

class MainActivity : Activity() {

    private val watcher get() = app.watcher
    private val prefs get() = app.prefs
    private val words by lazy { Words(this) }

    private val title by lazy { findViewById<TextView>(R.id.title) }
    private val power by lazy { findViewById<Switch>(R.id.power) }
    private val battery by lazy { findViewById<BatteryView>(R.id.battery) }
    private val level by lazy { findViewById<TextView>(R.id.level) }
    private val status by lazy { findViewById<TextView>(R.id.status) }
    private val scroll by lazy { findViewById<View>(R.id.scroll) }
    private val fixCard by lazy { findViewById<View>(R.id.fix_card) }
    private val fixText by lazy { findViewById<TextView>(R.id.fix_text) }
    private val fixOpen by lazy { findViewById<Button>(R.id.fix_open) }
    private val fixSkip by lazy { findViewById<Button>(R.id.fix_skip) }
    private val soundName by lazy { findViewById<TextView>(R.id.sound_name) }
    private val vibrate by lazy { findViewById<Switch>(R.id.vibrate) }

    private val onChange = { show() }
    private var inFront = false
    private var shownProblem: Problem? = null

    private val volumeNews = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = watcher.refresh()
    }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        setContentView(R.layout.main)
        // The volume keys should change the volume that matters here.
        volumeControlStream = AudioManager.STREAM_ALARM
        if (!prefs.decided) watcher.setOn(true)

        power.setOnCheckedChangeListener { _, on -> if (on != isOn()) watcher.setOn(on) }
        battery.onDrag = ::showStatus
        battery.onTarget = watcher::setTarget
        fixOpen.setOnClickListener {
            problem()?.fix(this)
            watcher.refresh()
        }
        fixSkip.setOnClickListener {
            problem()?.let { prefs.skipped += it.name }
            show()
        }
        findViewById<View>(R.id.sound_row).setOnClickListener { pickSound() }
        vibrate.setOnCheckedChangeListener { _, on -> prefs.vibrate = on }
        findViewById<View>(R.id.test).setOnClickListener {
            watcher.test()
            openRing()
        }
    }

    override fun onStart() {
        super.onStart()
        watcher.addListener(onChange)
        watcher.setScreenOpen(true)
        listen(
            volumeNews,
            "android.media.VOLUME_CHANGED_ACTION",
            // When the volume comes back from 0, it still reads as 0 until this.
            "android.media.STREAM_MUTE_CHANGED_ACTION",
            NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED,
        )
    }

    override fun onResume() {
        super.onResume()
        inFront = true
        watcher.setInFront(true)
        watcher.notes.renew()
        if (prefs.on) WatchService.start(this)
        // Opening the app is enough to settle an alarm that was missed.
        if (watcher.state.phase != Phase.RINGING) watcher.answer()
        findSoundName()
        show()
    }

    override fun onPause() {
        inFront = false
        watcher.setInFront(false)
        super.onPause()
    }

    override fun onStop() {
        unregisterReceiver(volumeNews)
        watcher.setScreenOpen(false)
        watcher.removeListener(onChange)
        shownProblem = null
        super.onStop()
    }

    private fun show() {
        val s = watcher.state
        if (inFront && s.phase == Phase.RINGING) openRing()
        power.isChecked = isOn()
        battery.show(s, watcher.gaining)
        level.text = if (s.level < 0) "" else words.percent(s.level)
        showStatus()
        vibrate.isChecked = prefs.vibrate

        soundName.text =
            if (prefs.sound == null) getString(R.string.sound_default) else prefs.soundName

        val problem = problem()
        // The card is at the top, which may be out of sight on a small phone.
        if (problem != null && problem != shownProblem) scroll.scrollTo(0, 0)
        shownProblem = problem
        fixCard.visibility = if (problem == null) View.GONE else View.VISIBLE
        if (problem != null) {
            val maker = Build.MANUFACTURER.replaceFirstChar(Char::uppercase)
            fixText.text = getString(problem.text, maker)
            fixOpen.setText(problem.button)
            fixSkip.visibility = if (problem.skip == 0) View.GONE else View.VISIBLE
            if (problem.skip != 0) fixSkip.setText(problem.skip)
        }
    }

    /** While the line is dragged, this already says what letting go will do. */
    private fun showStatus() {
        val s = Engine.aim(watcher.state, battery.target)
        title.setText(words.title(s))
        status.text = words.status(s, watcher.minutesLeft(s)).replace('\n', ' ')
    }

    private fun isOn() = watcher.state.phase != Phase.OFF

    private fun problem() = if (isOn()) Problem.find(this) else null

    private fun openRing() = startActivity(Intent(this, AlarmActivity::class.java))

    private fun pickSound() {
        val standard = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val picker = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, getString(R.string.sound_pick))
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, standard)
            .putExtra(
                RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
                prefs.sound?.let(Uri::parse) ?: standard,
            )
        try {
            startActivityForResult(picker, 0)
        } catch (e: ActivityNotFoundException) {
            say(R.string.sound_no_picker)
        }
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (result != RESULT_OK || data == null) return
        @Suppress("DEPRECATION")
        val picked = data.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        if (picked == null || picked == RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)) {
            prefs.sound = null
            show()
            return
        }
        lookUp(picked) { name ->
            if (name == null) {
                say(R.string.sound_refused)
            } else {
                prefs.sound = picked.toString()
                prefs.soundName = name
            }
        }
    }

    /** Only needed after updating from version 2, which didn't save the name. */
    private fun findSoundName() {
        val sound = prefs.sound ?: return
        if (prefs.soundName != null) return
        lookUp(Uri.parse(sound)) { prefs.soundName = it ?: getString(R.string.sound_missing) }
    }

    /** Finds the name of a sound, or null if Balarmi can't open it. Slow on some phones. */
    private fun lookUp(sound: Uri, then: (String?) -> Unit) {
        val context = applicationContext
        Thread {
            val name = try {
                context.contentResolver.openAssetFileDescriptor(sound, "r")!!.close()
                RingtoneManager.getRingtone(context, sound).getTitle(context)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                then(name)
                show()
            }
        }.start()
    }

    private fun say(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
