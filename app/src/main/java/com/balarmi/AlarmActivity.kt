package com.balarmi

import android.app.Activity
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.balarmi.core.Phase

/** The red screen with the Stop button. Shows over the lock screen, and closes itself. */
class AlarmActivity : Activity() {

    private val watcher get() = app.watcher
    private val words by lazy { Words(this) }
    private val onChange = { show() }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        if (Build.VERSION.SDK_INT < 27) {
            // Newer versions read this from the manifest.
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        setContentView(R.layout.ring)
        volumeControlStream = AudioManager.STREAM_ALARM
        findViewById<View>(R.id.stop).setOnClickListener {
            watcher.endTest()
            watcher.answer()
        }
    }

    override fun onStart() {
        super.onStart()
        watcher.addListener(onChange)
        show()
    }

    override fun onResume() {
        super.onResume()
        watcher.setInFront(true)
    }

    override fun onPause() {
        watcher.setInFront(false)
        super.onPause()
    }

    override fun onStop() {
        watcher.removeListener(onChange)
        if (!isChangingConfigurations) watcher.endTest()
        super.onStop()
    }

    private fun show() {
        val s = watcher.state
        if (s.phase != Phase.RINGING && !watcher.testing) {
            finishAndRemoveTask()
            return
        }
        findViewById<View>(R.id.ring_test).visibility =
            if (watcher.testing) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.ring_level).text = words.percent(maxOf(s.level, 0))
    }
}
