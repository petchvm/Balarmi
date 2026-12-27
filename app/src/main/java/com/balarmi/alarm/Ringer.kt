package com.balarmi.alarm

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import com.balarmi.core.Engine
import com.balarmi.data.Prefs
import kotlin.math.PI
import kotlin.math.sin

/**
 * Makes the noise. If the chosen sound can't be played it tries the phone's own sounds, and if none
 * of those work it plays a tone it makes itself, so a broken file never means a silent alarm.
 */
class Ringer(private val context: Context, private val prefs: Prefs) {

    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(ALARM)
        .build()

    private var player: MediaPlayer? = null
    private var tone: AudioTrack? = null
    private var vibrator: Vibrator? = null
    private var lock: PowerManager.WakeLock? = null

    /** Changes with every attempt, so late callbacks from an older one are ignored. */
    private var attempt = 0

    fun start() {
        stop()
        lock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Balarmi:ring")
            .apply { acquire(Engine.RING_MS + 10_000) }
        audio.requestAudioFocus(focus)
        if (prefs.vibrate || isMuted(context)) vibrate()
        play(sources(), 0)
    }

    fun stop() {
        attempt++
        silence()
        vibrator?.cancel()
        vibrator = null
        audio.abandonAudioFocusRequest(focus)
        lock?.takeIf { it.isHeld }?.release()
        lock = null
    }

    private fun sources(): List<Uri> = listOfNotNull(
        prefs.sound?.let(Uri::parse),
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
    )

    private fun play(sources: List<Uri>, index: Int) {
        silence()
        val mine = ++attempt
        if (index >= sources.size) {
            Log.w(TAG, "No sound on this phone could be played, using the built-in tone")
            playTone()
            return
        }
        val giveUp = {
            if (mine == attempt) {
                Log.w(TAG, "Can't play ${sources[index]}, trying the next sound")
                play(sources, index + 1)
            }
        }
        val p = MediaPlayer()
        player = p
        try {
            p.setAudioAttributes(ALARM)
            p.setDataSource(context, sources[index])
            p.isLooping = true
            p.setOnErrorListener { _, _, _ -> giveUp(); true }
            p.setOnPreparedListener {
                if (mine == attempt) {
                    if (inCall()) p.setVolume(IN_CALL_VOLUME, IN_CALL_VOLUME)
                    p.start()
                }
            }
            p.prepareAsync()
            // Some files neither fail nor play. Move on if there is still no sound by then.
            main.postDelayed({ if (mine == attempt && !isPlaying(p)) giveUp() }, PATIENCE_MS)
        } catch (e: Exception) {
            giveUp()
        }
    }

    private fun isPlaying(p: MediaPlayer) = try {
        p.isPlaying
    } catch (e: IllegalStateException) {
        false
    }

    /** Four short beeps, then a pause, for as long as it takes. */
    private fun playTone() {
        val samples = ShortArray(TONE_RATE)
        val beep = TONE_RATE / 8
        for (i in 0 until beep * 6) {
            val at = i % (beep * 3 / 2)
            if (at >= beep) continue
            val edge = minOf(at, beep - at, 200) / 200.0
            samples[i] = (sin(2 * PI * 1_050 * i / TONE_RATE) * edge * Short.MAX_VALUE * 0.9)
                .toInt().toShort()
        }
        try {
            tone = AudioTrack.Builder()
                .setAudioAttributes(ALARM)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(TONE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(samples.size * 2)
                .build()
                .apply {
                    write(samples, 0, samples.size)
                    setLoopPoints(0, samples.size, -1)
                    if (inCall()) setVolume(IN_CALL_VOLUME)
                    play()
                }
        } catch (e: Exception) {
            Log.e(TAG, "Even the built-in tone failed, vibrating instead", e)
            if (vibrator == null) vibrate()
        }
    }

    private fun silence() {
        player?.release()
        player = null
        tone?.release()
        tone = null
    }

    private fun vibrate() {
        val v = if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            context.getSystemService(Vibrator::class.java)
        }
        val pattern = VibrationEffect.createWaveform(longArrayOf(0, 800, 500), 0)
        if (Build.VERSION.SDK_INT >= 33) {
            v.vibrate(pattern, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(pattern, ALARM)
        }
        vibrator = v
    }

    /** During a call the phone is at someone's ear, so keep it down. */
    private fun inCall() =
        audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION

    companion object {
        private const val TAG = "Balarmi"
        private const val PATIENCE_MS = 3_000L
        private const val TONE_RATE = 22_050
        private const val IN_CALL_VOLUME = 0.2f

        private val ALARM = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        fun isMuted(context: Context) = context.getSystemService(AudioManager::class.java)
            .getStreamVolume(AudioManager.STREAM_ALARM) == 0

        /** Do Not Disturb is on, and set so that not even alarms get through. */
        fun isSilenced(context: Context): Boolean {
            val notifications = context.getSystemService(NotificationManager::class.java)
            return when (notifications.currentInterruptionFilter) {
                NotificationManager.INTERRUPTION_FILTER_NONE -> true
                // The volume reads as 0 then too, so find out which of the two it is.
                NotificationManager.INTERRUPTION_FILTER_PRIORITY ->
                    isMuted(context) && blocksAlarms(notifications)
                else -> false
            }
        }

        private fun blocksAlarms(notifications: NotificationManager) = try {
            // Android 8 always lets alarms through, and versions 9 and 10 can't be asked.
            if (Build.VERSION.SDK_INT < 30) {
                Build.VERSION.SDK_INT >= 28
            } else {
                notifications.consolidatedNotificationPolicy.priorityCategories and
                    NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS == 0
            }
        } catch (e: SecurityException) {
            true
        }
    }
}
