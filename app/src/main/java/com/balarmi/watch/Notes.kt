package com.balarmi.watch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.balarmi.AlarmActivity
import com.balarmi.MainActivity
import com.balarmi.R
import com.balarmi.Words
import com.balarmi.core.Phase
import com.balarmi.core.State

/** Every notification Balarmi shows. */
class Notes(private val context: Context) {

    private val manager = context.getSystemService(NotificationManager::class.java)
    private val words = Words(context)

    /** What the status notification says now, so that it is only sent again when that changes. */
    private var said = ""

    /** The person swiped the status away. It stays away until the next charge. */
    var hidden = false

    init {
        manager.createNotificationChannels(
            listOf(
                channel(ALARM_CHANNEL, R.string.channel_alarm, NotificationManager.IMPORTANCE_HIGH)
                    .apply { lockscreenVisibility = Notification.VISIBILITY_PUBLIC },
                channel(NOTE_CHANNEL, R.string.channel_notes, NotificationManager.IMPORTANCE_DEFAULT),
                channel(STATUS_CHANNEL, R.string.channel_status, NotificationManager.IMPORTANCE_LOW)
                    .apply { setShowBadge(false) },
            )
        )
    }

    fun status(s: State, minutesLeft: Int): Notification {
        val sentences = words.status(s, minutesLeft)
        val counting = words.isCounting(s)
        val title = if (counting) {
            context.getString(R.string.note_charging, words.percent(s.level))
        } else {
            sentences.substringBefore('\n').removeSuffix(".")
        }
        val text = sentences.substringAfter('\n')
        said = title + text
        val note = builder(STATUS_CHANNEL, title, text)
            .setContentIntent(open(MainActivity::class.java))
            .setDeleteIntent(tell(WakeReceiver.HIDE))
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .addAction(action(R.string.note_turn_off, tell(WakeReceiver.OFF)))
        if (counting) addBar(note, s)
        return note.build()
    }

    /**
     * Shows how far the charge is. On newer phones the bar goes up to 100% and marks the target. On
     * older ones it can't, so there it is full when the target is reached.
     */
    private fun addBar(note: Notification.Builder, s: State) {
        if (Build.VERSION.SDK_INT < 36) {
            note.setProgress(s.target, s.level, false)
            return
        }
        val bar = Notification.ProgressStyle().setProgress(s.level).addProgressSegment(
            Notification.ProgressStyle.Segment(s.target).setColor(context.getColor(R.color.charge))
        )
        if (s.target < 100) {
            bar.addProgressSegment(
                Notification.ProgressStyle.Segment(100 - s.target)
                    .setColor(context.getColor(R.color.outline))
            )
            bar.addProgressPoint(
                Notification.ProgressStyle.Point(s.target).setColor(context.getColor(R.color.accent))
            )
        }
        note.setStyle(bar)
    }

    /** Notifications may only just have been allowed, so the status has to be sent once more. */
    fun renew() {
        said = ""
    }

    fun update(s: State, minutesLeft: Int) {
        if (hidden || s.phase == Phase.OFF) return
        val before = said
        val note = status(s, minutesLeft)
        if (said != before) manager.notify(STATUS, note)
    }

    /**
     * With [popUp], it pops up over the app someone is using, or opens the alarm screen if the phone
     * is locked. Without, it only waits at the top of the list of notifications.
     */
    fun alarm(s: State, popUp: Boolean) {
        val screen = open(AlarmActivity::class.java)
        val note = builder(
            ALARM_CHANNEL,
            context.getString(R.string.note_alarm, words.percent(s.reachedLevel)),
            context.getString(R.string.ring_unplug),
        )
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(screen)
            .setDeleteIntent(tell(WakeReceiver.STOP))
            .addAction(action(R.string.stop, tell(WakeReceiver.STOP)))
            .setGroup(ALARM_CHANNEL)
        if (popUp) {
            note.setFullScreenIntent(screen, true)
        } else {
            // Leaves the popping up to the summary of its group, and there is none.
            note.setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
        }
        manager.notify(ALARM, note.build())
    }

    fun clearAlarm() = manager.cancel(ALARM)

    /** After an alarm nobody answered, says when it was. Swiping it away counts as an answer. */
    fun missed(s: State) {
        if (!s.unanswered || s.phase != Phase.MISSED && s.phase != Phase.DONE) {
            manager.cancel(MISSED)
            return
        }
        val text = if (s.phase == Phase.MISSED) R.string.note_missed_again else R.string.note_missed
        manager.notify(
            MISSED,
            builder(
                NOTE_CHANNEL,
                context.getString(
                    R.string.note_missed_title, words.percent(s.reachedLevel), words.time(s.reachedAt),
                ),
                context.getString(text),
            )
                .setContentIntent(open(MainActivity::class.java))
                .setDeleteIntent(tell(WakeReceiver.STOP))
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .build()
        )
    }

    /** The phone stopped charging by itself before reaching the target. */
    fun held(s: State) {
        if (!s.held) {
            manager.cancel(HELD)
            return
        }
        manager.notify(
            HELD,
            builder(
                NOTE_CHANNEL,
                context.getString(R.string.note_held_title, words.percent(s.level)),
                context.getString(R.string.note_held, words.percent(s.target)),
            )
                .setContentIntent(open(MainActivity::class.java))
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .build()
        )
    }

    fun clear() {
        manager.cancelAll()
        hidden = false
        said = ""
    }

    private fun channel(id: String, name: Int, importance: Int) =
        NotificationChannel(id, context.getString(name), importance).apply {
            setSound(null, null)
            enableVibration(false)
        }

    private fun builder(channel: String, title: String, text: String) =
        Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_status)
            .setColor(context.getColor(R.color.accent))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))

    private fun action(label: Int, intent: PendingIntent) =
        Notification.Action.Builder(null, context.getString(label), intent).build()

    private fun open(screen: Class<*>): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS,
    )

    private fun tell(what: String): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(what, null, context, WakeReceiver::class.java), FLAGS,
    )

    companion object {
        const val STATUS = 1
        private const val ALARM = 2
        private const val MISSED = 3
        private const val HELD = 4

        const val ALARM_CHANNEL = "balarmi_alarm"
        private const val STATUS_CHANNEL = "balarmi_monitor"
        private const val NOTE_CHANNEL = "balarmi_notes"

        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }
}
