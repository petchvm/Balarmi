package com.balarmi

import android.content.Context
import android.text.format.DateFormat
import com.balarmi.alarm.Ringer
import com.balarmi.core.Phase
import com.balarmi.core.State
import java.text.NumberFormat
import java.util.Date

/** Turns the state into sentences. The screen and the notifications share these. */
class Words(private val context: Context) {

    fun percent(level: Int): String = NumberFormat.getPercentInstance().format(level / 100.0)

    fun time(wall: Long): String = DateFormat.getTimeFormat(context).format(Date(wall))

    /** The app's name with a face that shows how things are going. */
    fun title(s: State): Int = when {
        s.phase == Phase.OFF -> R.string.app_title_off
        s.held || obstacle(s) != 0 -> R.string.app_title_worried
        s.phase == Phase.READY -> R.string.app_title
        s.phase == Phase.WATCHING -> R.string.app_title_charging
        else -> R.string.app_title_reached
    }

    /** The phone is charging, on its way to an alarm that can be heard. */
    fun isCounting(s: State) = s.phase == Phase.WATCHING && !s.held && obstacle(s) == 0

    /** Always says whether the alarm will ring, in two sentences with a line break between them. */
    fun status(s: State, minutesLeft: Int): String {
        val target = percent(s.target)
        val obstacle = obstacle(s)
        return when {
            obstacle != 0 -> context.getString(obstacle)
            s.held -> context.getString(R.string.status_held, percent(s.level), target)
            else -> when (s.phase) {
                Phase.OFF -> context.getString(R.string.status_off)
                Phase.READY -> context.getString(R.string.status_ready, target)
                Phase.WATCHING -> if (minutesLeft == 0) {
                    context.getString(R.string.status_watching, target)
                } else {
                    context.getString(R.string.status_watching_time, target, duration(minutesLeft))
                }
                Phase.PAST -> context.getString(
                    if (s.level > s.target) R.string.status_past else R.string.status_at,
                    target,
                )
                Phase.RINGING -> context.getString(R.string.status_ringing, percent(s.reachedLevel))
                Phase.MISSED -> context.getString(
                    R.string.status_missed, percent(s.reachedLevel), time(s.reachedAt),
                )
                Phase.DONE -> context.getString(R.string.status_done, percent(s.reachedLevel))
            }
        }
    }

    /** What would keep the next alarm from being heard, or 0. */
    private fun obstacle(s: State): Int = when {
        s.phase != Phase.READY && s.phase != Phase.WATCHING -> 0
        Ringer.isSilenced(context) -> R.string.status_silenced
        Ringer.isMuted(context) -> R.string.status_muted
        else -> 0
    }

    private fun duration(minutes: Int) = when {
        minutes < 60 -> context.getString(R.string.minutes, minutes)
        minutes % 60 == 0 -> context.getString(R.string.hours, minutes / 60)
        else -> context.getString(R.string.hours_minutes, minutes / 60, minutes % 60)
    }
}
