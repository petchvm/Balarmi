package com.balarmi.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTest {

    /** Plays a story step by step, the way the service feeds the engine. */
    private class Phone(target: Int = 80) {
        var time = 1_000_000L
        var s = Engine.switch(State(target = target), on = true)

        fun now() = Moment(time, WALL + time)
        fun wait(ms: Long) = apply { time += ms }
        fun read(level: Int, plugged: Boolean = true, charge: Charge = Charge.CHARGING) = apply {
            s = Engine.read(Engine.tick(s, now()), Reading(level, plugged, charge), now())
        }
        fun unplug(level: Int = s.level) = read(level, plugged = false, charge = Charge.OTHER)
        fun tick() = apply { s = Engine.tick(s, now()) }
        fun answer() = apply { s = Engine.answer(s) }
        fun aim(target: Int) = apply { s = Engine.aim(s, target) }
        fun reboot() = apply { s = Engine.reboot(s); time = 20_000 }
    }

    private companion object {
        const val WALL = 1_700_000_000_000L
        const val SECOND = 1_000L
        const val MINUTE = 60_000L
    }

    private fun Phone.isIn(phase: Phase) = apply { assertEquals(phase, s.phase) }

    // The basics

    @Test fun `rings when the target is reached`() {
        Phone().unplug(60).isIn(Phase.READY).read(60).isIn(Phase.WATCHING)
            .read(79).isIn(Phase.WATCHING).read(80).isIn(Phase.RINGING)
    }

    @Test fun `rings when a fast charger jumps past the target`() {
        Phone().read(77).read(83).isIn(Phase.RINGING)
    }

    @Test fun `remembers when and at which level it was reached`() {
        val p = Phone().read(79).wait(MINUTE).read(80)
        assertEquals(80, p.s.reachedLevel)
        assertEquals(p.now().wall, p.s.reachedAt)
    }

    @Test fun `watches every charge, not just the first`() {
        val p = Phone()
        repeat(5) {
            p.read(70).isIn(Phase.WATCHING).read(80).isIn(Phase.RINGING)
                .unplug().isIn(Phase.READY).wait(60 * MINUTE).unplug(50)
        }
    }

    @Test fun `stays quiet when switched off`() {
        val p = Phone().read(70)
        p.s = Engine.switch(p.s, on = false)
        p.read(90).isIn(Phase.OFF)
        assertEquals(90, p.s.level)
    }

    @Test fun `switching on during a charge starts watching`() {
        val p = Phone()
        p.s = Engine.switch(p.s, on = false)
        p.read(60)
        p.s = Engine.switch(p.s, on = true)
        p.isIn(Phase.WATCHING).read(80).isIn(Phase.RINGING)
    }

    // Already at the target

    @Test fun `does not ring when plugged in at or above the target`() {
        Phone().read(80).isIn(Phase.PAST).read(95).isIn(Phase.PAST)
        Phone().read(91).isIn(Phase.PAST)
    }

    @Test fun `rings on the next charge after one that was already past`() {
        Phone().read(85).isIn(Phase.PAST).unplug(85).wait(60 * MINUTE).unplug(60)
            .read(60).isIn(Phase.WATCHING).read(80).isIn(Phase.RINGING)
    }

    @Test fun `watches again if the level falls well below the target while plugged in`() {
        Phone().read(81).isIn(Phase.PAST).read(79).isIn(Phase.PAST)
            .read(77).isIn(Phase.WATCHING).read(80).isIn(Phase.RINGING)
    }

    // Moving the target

    @Test fun `dragging the target below the level never rings`() {
        Phone(90).read(70).isIn(Phase.WATCHING).aim(65).isIn(Phase.PAST).read(71).isIn(Phase.PAST)
    }

    @Test fun `raising the target above the level starts watching again`() {
        Phone(80).read(85).isIn(Phase.PAST).aim(95).isIn(Phase.WATCHING).read(95).isIn(Phase.RINGING)
    }

    @Test fun `after an alarm a higher target rings again in the same charge`() {
        Phone(80).read(79).read(80).answer().isIn(Phase.DONE)
            .aim(90).isIn(Phase.WATCHING).read(90).isIn(Phase.RINGING)
    }

    @Test fun `lowering the target while unplugged does not ring on plugging in`() {
        Phone(80).read(70).unplug(70).wait(MINUTE).aim(60).read(70).isIn(Phase.PAST)
    }

    @Test fun `target stays between 50 and 100`() {
        assertEquals(50, Phone().aim(3).s.target)
        assertEquals(100, Phone().aim(140).s.target)
    }

    // Answering

    @Test fun `stop ends the alarm for this charge`() {
        Phone().read(79).read(80).answer().isIn(Phase.DONE)
            .wait(30 * MINUTE).tick().read(100).isIn(Phase.DONE)
    }

    @Test fun `a wobble around the target does not ring twice`() {
        Phone().read(79).read(80).answer().read(79).read(80).read(78).read(80).isIn(Phase.DONE)
    }

    @Test fun `unplugging stops the alarm`() {
        Phone().read(79).read(80).isIn(Phase.RINGING).unplug().isIn(Phase.READY)
    }

    // Nobody answers

    @Test fun `rings four times in total, then leaves a note`() {
        val p = Phone().read(79).read(80)
        for (ring in 1..4) {
            p.isIn(Phase.RINGING)
            assertEquals(ring, p.s.rings)
            p.wait(Engine.RING_MS - 1).tick().isIn(Phase.RINGING).wait(1).tick()
            assertTrue(p.s.unanswered)
            if (ring < 4) {
                p.isIn(Phase.MISSED).wait(Engine.REPEAT_MS - 1).tick().isIn(Phase.MISSED).wait(1).tick()
            }
        }
        p.isIn(Phase.DONE).wait(60 * MINUTE).tick().isIn(Phase.DONE)
        assertTrue(p.s.unanswered)
        assertEquals(80, p.s.reachedLevel)
    }

    @Test fun `keeps the first time and level across repeats`() {
        val p = Phone().read(79).read(80)
        val first = p.s.reachedAt
        p.wait(Engine.RING_MS).read(83).wait(Engine.REPEAT_MS).read(86).isIn(Phase.RINGING)
        assertEquals(first, p.s.reachedAt)
        assertEquals(80, p.s.reachedLevel)
    }

    @Test fun `unplugging cancels the repeats and the note`() {
        val p = Phone().read(79).read(80).wait(Engine.RING_MS).tick().isIn(Phase.MISSED).unplug()
        p.isIn(Phase.READY).wait(Engine.REPEAT_MS).tick().isIn(Phase.READY)
        assertFalse(p.s.unanswered)
    }

    @Test fun `opening the app after a missed alarm cancels the repeats`() {
        val p = Phone().read(79).read(80).wait(Engine.RING_MS).tick().answer().isIn(Phase.DONE)
        assertFalse(p.s.unanswered)
        p.wait(Engine.REPEAT_MS).tick().isIn(Phase.DONE)
    }

    // Loose cables and wireless pads

    @Test fun `a loose cable does not end the charge`() {
        Phone().read(70).unplug().wait(3 * SECOND).read(70).isIn(Phase.WATCHING)
            .unplug().wait(4 * MINUTE).read(72).isIn(Phase.WATCHING).read(80).isIn(Phase.RINGING)
    }

    @Test fun `still rings if the target is passed during a gap`() {
        Phone().read(79).unplug(79).wait(8 * SECOND).read(80).isIn(Phase.RINGING)
    }

    @Test fun `a blip while ringing does not silence the alarm for good`() {
        val p = Phone().read(79).read(80).unplug().isIn(Phase.READY).wait(2 * SECOND).read(80)
        p.isIn(Phase.RINGING)
        assertEquals(1, p.s.rings)
        assertEquals(p.time + Engine.RING_MS, p.s.dueAt)
    }

    @Test fun `plugging back in on purpose after an alarm stays quiet`() {
        Phone().read(79).read(80).unplug().wait(20 * SECOND).read(80).isIn(Phase.DONE)
    }

    @Test fun `a pad that keeps letting go rings only once`() {
        val p = Phone(100).read(99).read(100).isIn(Phase.RINGING).answer()
        repeat(5) {
            p.unplug(100).wait(3 * MINUTE).read(99).wait(MINUTE).read(100).isIn(Phase.DONE)
        }
    }

    @Test fun `topping up again later rings again`() {
        Phone().read(79).read(80).answer().unplug().wait(20 * MINUTE).unplug(78)
            .read(78).isIn(Phase.WATCHING).read(80).isIn(Phase.RINGING)
    }

    @Test fun `a blip after stop stays quiet`() {
        Phone().read(79).read(80).answer().unplug().wait(2 * SECOND).read(80).isIn(Phase.DONE)
    }

    @Test fun `a blip while waiting to repeat keeps the plan`() {
        val p = Phone().read(79).read(80).wait(Engine.RING_MS).tick()
        val due = p.s.dueAt
        p.unplug().wait(2 * SECOND).read(80).isIn(Phase.MISSED)
        assertEquals(due, p.s.dueAt)
        assertTrue(p.s.unanswered)
    }

    // Phones that limit charging

    @Test fun `rings when the phone says it is full below the target`() {
        Phone(100).read(97).read(98, charge = Charge.FULL).isIn(Phase.WATCHING)
            .wait(Engine.FULL_MS).read(98, charge = Charge.FULL).isIn(Phase.RINGING)
    }

    @Test fun `a moment of full does not ring`() {
        Phone(100).read(97, charge = Charge.FULL).wait(30 * SECOND).read(97)
            .wait(2 * MINUTE).read(97, charge = Charge.FULL).isIn(Phase.WATCHING)
    }

    @Test fun `says so when the phone holds the charge below the target`() {
        val p = Phone(90).read(80).read(80, charge = Charge.HOLDING)
        assertFalse(p.s.held)
        p.wait(Engine.HOLD_MS).read(80, charge = Charge.HOLDING).isIn(Phase.WATCHING)
        assertTrue(p.s.held)
        p.read(81).isIn(Phase.WATCHING)
        assertFalse(p.s.held)
        p.read(90).isIn(Phase.RINGING)
    }

    @Test fun `is not fooled by a phone that says not charging while it charges`() {
        val p = Phone(90).read(70, charge = Charge.HOLDING)
        for (level in 71..89) {
            p.wait(4 * MINUTE).read(level, charge = Charge.HOLDING)
            assertFalse("held at $level", p.s.held)
        }
    }

    // Restarts

    @Test fun `still rings if the phone restarts and passes the target meanwhile`() {
        Phone().read(75).reboot().read(82).isIn(Phase.RINGING)
    }

    @Test fun `an alarm cut off by a restart sounds again`() {
        val p = Phone().read(79).read(80).isIn(Phase.RINGING).reboot().read(81).isIn(Phase.RINGING)
        assertEquals(2, p.s.rings)
        assertEquals(80, p.s.reachedLevel)
    }

    @Test fun `unplugged during a restart goes back to waiting`() {
        Phone().read(79).read(80).reboot().unplug(80).isIn(Phase.READY)
    }

    @Test fun `ignores an old unplug time after a restart`() {
        Phone().read(79).unplug(79).reboot().read(80).isIn(Phase.PAST)
    }

    @Test fun `rings if it was charged past the target while Balarmi was closed`() {
        Phone().unplug(60).wait(60 * MINUTE).read(85).isIn(Phase.RINGING)
        Phone().read(70).unplug(70).reboot().read(85).isIn(Phase.RINGING)
    }

    // Safety wake-ups

    @Test fun `plans a wake-up in every phase except off`() {
        val p = Phone()
        val steps = listOf<Phone.() -> Unit>(
            { unplug(60) }, { read(70) }, { read(80) }, { wait(Engine.RING_MS); tick() }, { answer() },
        )
        for (step in steps) {
            p.step()
            assertTrue("no wake-up in ${p.s.phase}", Engine.wakeAt(p.s, p.now(), MINUTE) > p.time)
        }
        assertEquals(0, Engine.wakeAt(Engine.switch(p.s, on = false), p.now(), MINUTE))
    }

    @Test fun `wakes more often when the target is near`() {
        val p = Phone().read(20)
        val far = Engine.wakeAt(p.s, p.now(), MINUTE)
        val near = Engine.wakeAt(p.read(79).s, p.now(), MINUTE)
        assertNotEquals(far, near)
        assertEquals(p.time + 5 * MINUTE, far)
        assertEquals(p.time + MINUTE, near)
    }
}
