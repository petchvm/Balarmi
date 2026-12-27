package com.balarmi.core

/** Learns how fast this charge is going, one percent at a time. */
class Pace {
    private val levels = IntArray(KEEP)
    private val times = LongArray(KEEP)
    private var count = 0
    private var last = -1

    fun add(level: Int, now: Long) {
        if (level == last) return
        // The first level seen may be half used up, so only the steps after it are timed.
        if (last < 0 || level < last) count = 0 else push(level, now)
        last = level
    }

    fun reset() {
        count = 0
        last = -1
    }

    /** 0 until one whole percent has been timed. */
    fun msPerPercent(): Long {
        if (count < 2) return 0
        val steps = levels[count - 1] - levels[0]
        return (times[count - 1] - times[0]) / steps
    }

    /** Whole minutes from [level] to [target], rounded to 5 once it is 10 or more. 0 is unknown. */
    fun minutesLeft(level: Int, target: Int): Int {
        val pace = msPerPercent()
        if (pace <= 0 || level >= target) return 0
        val minutes = ((target - level) * pace + 59_999) / 60_000
        return (if (minutes < 10) minutes else (minutes + 2) / 5 * 5).toInt()
    }

    private fun push(level: Int, now: Long) {
        if (count == KEEP) {
            for (i in 1 until KEEP) {
                levels[i - 1] = levels[i]
                times[i - 1] = times[i]
            }
            count--
        }
        levels[count] = level
        times[count] = now
        count++
    }

    private companion object {
        const val KEEP = 6
    }
}
