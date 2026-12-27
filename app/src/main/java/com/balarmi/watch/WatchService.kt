package com.balarmi.watch

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.balarmi.app

/**
 * Keeps Balarmi ready between charges. Android doesn't tell a closed app that the phone was plugged
 * in, so something has to stay open. It does nothing until power is connected.
 */
class WatchService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val watcher = app.watcher
        try {
            val note = watcher.notes.status(watcher.state, watcher.minutesLeft())
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(Notes.STATUS, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(Notes.STATUS, note)
            }
        } catch (e: IllegalStateException) {
            Log.w("Balarmi", "Android refused a background start, trying again with an alarm", e)
            Wakes.soon(this)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!app.prefs.on) {
            stopSelf()
            return START_NOT_STICKY
        }
        watcher.start()
        return START_STICKY
    }

    /** Some phones close the whole app when it is swiped away, so check on it right after. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (app.prefs.on) Wakes.soon(this)
    }

    override fun onDestroy() = app.watcher.stop()

    companion object {
        /** Returns false if Android didn't allow it. */
        fun start(context: Context): Boolean {
            val watcher = context.app.watcher
            if (watcher.running) {
                watcher.start()
                return true
            }
            return try {
                context.startForegroundService(Intent(context, WatchService::class.java))
                true
            } catch (e: IllegalStateException) {
                Log.w("Balarmi", "Can't start from the background now", e)
                false
            }
        }
    }
}
