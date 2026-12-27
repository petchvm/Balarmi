package com.balarmi.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PaceTest {
    private val minute = 60_000L

    @Test fun `knows nothing until a whole percent has been timed`() {
        val p = Pace()
        p.add(50, 0)
        p.add(51, minute / 4)
        assertEquals(0, p.msPerPercent())
        assertEquals(0, p.minutesLeft(51, 80))
        p.add(52, minute / 4 + minute)
        assertEquals(minute, p.msPerPercent())
        assertEquals(30, p.minutesLeft(52, 80))
    }

    @Test fun `repeated readings of one level change nothing`() {
        val p = Pace()
        for (t in 0L..9L) p.add(50, t)
        p.add(51, 100)
        for (t in 101L..109L) p.add(51, t)
        p.add(52, 1_100)
        assertEquals(1_000, p.msPerPercent())
    }

    @Test fun `follows a charge that slows down`() {
        val p = Pace()
        var t = 0L
        for (level in 60..70) p.add(level, t.also { t += minute })
        for (level in 71..80) p.add(level, t.also { t += 3 * minute })
        assertEquals(3 * minute, p.msPerPercent())
    }

    @Test fun `handles a charger that skips percents`() {
        val p = Pace()
        p.add(50, 0)
        p.add(52, 10_000)
        p.add(56, 50_000)
        assertEquals(10_000, p.msPerPercent())
    }

    @Test fun `starts over when the level drops`() {
        val p = Pace()
        p.add(50, 0)
        p.add(51, minute)
        p.add(52, 2 * minute)
        p.add(51, 3 * minute)
        assertEquals(0, p.msPerPercent())
    }

    @Test fun `rounds the estimate`() {
        val p = Pace()
        p.add(50, 0)
        p.add(51, 0)
        p.add(52, 70_000)
        assertEquals(2, p.minutesLeft(79, 80))
        assertEquals(10, p.minutesLeft(71, 80))
        assertEquals(35, p.minutesLeft(52, 82))
        assertEquals(0, p.minutesLeft(80, 80))
    }
}
