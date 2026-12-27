package com.balarmi.watch

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.balarmi.app

/**
 * Ways back in if the phone closes Balarmi. An exact alarm is always planned: during a charge it
 * wakes the phone every few minutes, and between charges it only runs once the phone is awake, so it
 * costs nothing. In case that alarm is ever lost, a job runs now and then while charging.
 */
object Wakes {
    private const val JOB = 1
    private const val QUARTER_HOUR = 15 * 60_000L

    fun at(context: Context, elapsed: Long, wakePhone: Boolean = true) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val exact = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
        val wakeUp = AlarmManager.ELAPSED_REALTIME_WAKEUP
        val pending = wake(context)
        when {
            exact && wakePhone -> alarms.setExactAndAllowWhileIdle(wakeUp, elapsed, pending)
            // Only an exact alarm may start Balarmi again from the background.
            exact -> alarms.setExact(AlarmManager.ELAPSED_REALTIME, elapsed, pending)
            wakePhone -> alarms.setAndAllowWhileIdle(wakeUp, elapsed, pending)
            else -> alarms.set(AlarmManager.ELAPSED_REALTIME, elapsed, pending)
        }
    }

    fun soon(context: Context) = at(context, SystemClock.elapsedRealtime() + 2_000)

    fun later(context: Context) = at(context, SystemClock.elapsedRealtime() + QUARTER_HOUR)

    fun cancel(context: Context) =
        context.getSystemService(AlarmManager::class.java).cancel(wake(context))

    fun keepJob(context: Context) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (jobs.getPendingJob(JOB) != null) return
        jobs.schedule(
            JobInfo.Builder(JOB, ComponentName(context, RescueJob::class.java))
                .setRequiresCharging(true)
                .setPeriodic(QUARTER_HOUR)
                .setPersisted(true)
                .build()
        )
    }

    fun cancelAll(context: Context) {
        cancel(context)
        context.getSystemService(JobScheduler::class.java).cancel(JOB)
    }

    private fun wake(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(WakeReceiver.WAKE, null, context, WakeReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** Runs only while charging. If Balarmi is gone, it comes back. */
class RescueJob : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        if (app.prefs.on && !WatchService.start(this)) Wakes.soon(this)
        return false
    }

    override fun onStopJob(params: JobParameters?) = false
}

/** Planned wake-ups, a restarted phone, an updated app, and taps on notification buttons. */
class WakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val watcher = context.app.watcher
        when (intent.action) {
            OFF -> watcher.setOn(false)
            HIDE -> watcher.notes.hidden = true
            else -> {
                if (intent.action == STOP) watcher.answer()
                if (!context.app.prefs.on) return
                // Keeps the phone awake until the service has taken over.
                context.getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Balarmi:wake")
                    .acquire(5_000)
                if (!WatchService.start(context)) Wakes.later(context)
            }
        }
    }

    companion object {
        const val WAKE = "com.balarmi.WAKE"
        const val STOP = "com.balarmi.STOP"
        const val OFF = "com.balarmi.OFF"
        const val HIDE = "com.balarmi.HIDE"
    }
}
