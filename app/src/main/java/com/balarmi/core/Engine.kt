package com.balarmi.core

/** What Balarmi is doing right now. */
enum class Phase {
    /** Switched off by the user. */
    OFF,

    /** Waiting for a charger. */
    READY,

    /** Charging, below the target. */
    WATCHING,

    /** Charging, but already at the target when it started, so this charge stays quiet. */
    PAST,

    /** The alarm is sounding. */
    RINGING,

    /** Nobody answered. The alarm will sound again. */
    MISSED,

    /** The target was reached and answered, or every repeat was used. */
    DONE,
}

/** What the phone says about the charger it is connected to. */
enum class Charge { CHARGING, FULL, HOLDING, OTHER }

data class Reading(
    val level: Int,
    val plugged: Boolean,
    val charge: Charge = Charge.CHARGING,
)

/** [elapsed] counts from boot and never jumps. [wall] is the time people see. */
data class Moment(val elapsed: Long, val wall: Long)

/** Times are in [Moment.elapsed] unless noted, and 0 means not set. */
data class State(
    val phase: Phase = Phase.OFF,
    val target: Int = Engine.DEFAULT_TARGET,
    val level: Int = -1,
    val plugged: Boolean = false,
    /** How many times the alarm has sounded during this charge. */
    val rings: Int = 0,
    val unanswered: Boolean = false,
    val reachedLevel: Int = 0,
    /** Wall clock time. */
    val reachedAt: Long = 0,
    /** When a ring gives up, or when the next one starts. */
    val dueAt: Long = 0,
    /** Since when the phone has been plugged in without charging. */
    val idleSince: Long = 0,
    /** The phone stopped charging by itself below the target. */
    val held: Boolean = false,
    val unpluggedAt: Long = 0,
    /** The phase and due time before the last unplug, to survive a loose cable. */
    val before: Phase = Phase.READY,
    val beforeDue: Long = 0,
)

/**
 * Every rule about when to ring. It only turns one [State] into the next, so all of it can be
 * tested without a phone.
 */
object Engine {
    const val MIN_TARGET = 50
    const val MAX_TARGET = 100
    const val DEFAULT_TARGET = 90

    const val RING_MS = 3 * 60_000L
    const val REPEAT_MS = 5 * 60_000L
    const val REPEATS = 3

    /** A gap this short is a loose cable or a slipping pad, not a person. */
    const val BLIP_MS = 5_000L

    /** After a gap this short, it is still the same charge. */
    const val BRIEF_MS = 10 * 60_000L

    /** How long "full" or "not charging" must last before it counts. */
    const val FULL_MS = 60_000L
    const val HOLD_MS = 5 * 60_000L

    /** The level must fall this far below the target before the same charge can ring again. */
    const val REARM = 3

    fun read(s: State, r: Reading, now: Moment): State {
        val rising = r.level > s.level
        val next = s.copy(
            level = r.level,
            plugged = r.plugged,
            idleSince = if (rising) 0 else s.idleSince,
            held = s.held && !rising,
        )
        return when {
            s.phase == Phase.OFF -> next
            !r.plugged -> if (s.plugged) unplug(s, next, now) else next.copy(phase = Phase.READY)
            !s.plugged -> charging(plugIn(s, next, now), r, now)
            else -> charging(next, r, now)
        }
    }

    /** Moves on if a ring has timed out or a repeat is due. */
    fun tick(s: State, now: Moment): State = when {
        s.dueAt == 0L || now.elapsed < s.dueAt -> s
        s.phase == Phase.MISSED -> ring(s, now)
        s.phase != Phase.RINGING -> s.copy(dueAt = 0)
        s.rings > REPEATS -> s.copy(phase = Phase.DONE, unanswered = true, dueAt = 0)
        else -> s.copy(phase = Phase.MISSED, unanswered = true, dueAt = now.elapsed + REPEAT_MS)
    }

    /** Someone stopped the alarm or opened the app after a missed one. */
    fun answer(s: State): State = when (s.phase) {
        Phase.RINGING, Phase.MISSED -> s.copy(phase = Phase.DONE, unanswered = false, dueAt = 0)
        Phase.DONE -> s.copy(unanswered = false)
        else -> s
    }

    /** Moving the target never rings by itself, even when it lands below the current level. */
    fun aim(s: State, target: Int): State {
        val t = target.coerceIn(MIN_TARGET, MAX_TARGET)
        if (t == s.target) return s
        val next = s.copy(target = t, unpluggedAt = 0, before = Phase.READY, beforeDue = 0)
        return if (s.phase == Phase.OFF || !s.plugged) next else fresh(next)
    }

    fun switch(s: State, on: Boolean): State = when {
        !on -> State(Phase.OFF, s.target, s.level, s.plugged)
        s.phase == Phase.OFF -> fresh(s)
        else -> s
    }

    /** Times from before a restart mean nothing now, so an unfinished alarm is due at once. */
    fun reboot(s: State): State {
        val pending = s.phase == Phase.RINGING || s.phase == Phase.MISSED
        return s.copy(
            phase = if (pending) Phase.MISSED else s.phase,
            dueAt = if (pending) 1 else 0,
            idleSince = 0,
            unpluggedAt = 0,
            before = Phase.READY,
            beforeDue = 0,
        )
    }

    /**
     * When to look again even if no battery news arrives, or 0 for never. This is what brings
     * Balarmi back if the phone closes it. Between charges it can wait until the phone is awake
     * anyway, and connecting a charger wakes it.
     */
    fun wakeAt(s: State, now: Moment, msPerPercent: Long): Long = when (s.phase) {
        Phase.OFF -> 0
        Phase.RINGING -> minOf(s.dueAt, now.elapsed + MINUTE)
        Phase.MISSED -> s.dueAt
        Phase.WATCHING -> now.elapsed + when {
            s.idleSince > 0 -> MINUTE
            msPerPercent <= 0 -> 2 * MINUTE
            else -> ((s.target - s.level) * msPerPercent / 2).coerceIn(MINUTE, 5 * MINUTE)
        }
        Phase.READY, Phase.PAST, Phase.DONE -> now.elapsed + 15 * MINUTE
    }

    private fun unplug(s: State, next: State, now: Moment) = next.copy(
        phase = Phase.READY,
        unanswered = false,
        dueAt = 0,
        idleSince = 0,
        held = false,
        unpluggedAt = now.elapsed,
        before = s.phase,
        beforeDue = s.dueAt,
    )

    private fun plugIn(s: State, next: State, now: Moment): State {
        val gap = if (s.unpluggedAt == 0L) Long.MAX_VALUE else now.elapsed - s.unpluggedAt
        if (gap > BRIEF_MS || s.before == Phase.READY) {
            // If it was last seen well below the target and is past it now, this charger took it
            // there while Balarmi was closed.
            val climbed = s.level in 0..s.target - REARM
            return if (climbed) fresh(next).copy(phase = Phase.WATCHING) else fresh(next)
        }
        val blip = gap <= BLIP_MS
        return when (s.before) {
            Phase.WATCHING, Phase.PAST -> next.copy(phase = s.before)
            Phase.RINGING if blip -> next.copy(phase = s.before, dueAt = now.elapsed + RING_MS)
            Phase.MISSED if blip -> next.copy(phase = s.before, dueAt = s.beforeDue, unanswered = true)
            // Someone unplugged it, and that is as good as pressing Stop.
            else -> next.copy(phase = Phase.DONE)
        }
    }

    private fun charging(s: State, r: Reading, now: Moment): State = when (s.phase) {
        Phase.READY -> fresh(s)
        Phase.WATCHING -> watch(s, r, now)
        Phase.PAST, Phase.DONE -> if (s.level <= s.target - REARM) fresh(s) else s
        else -> s
    }

    private fun watch(s: State, r: Reading, now: Moment): State {
        if (s.level >= s.target) return ring(s, now)
        if (r.charge != Charge.FULL && r.charge != Charge.HOLDING) {
            return s.copy(idleSince = 0, held = false)
        }
        val since = if (s.idleSince == 0L) now.elapsed else s.idleSince
        val idle = now.elapsed - since
        return when {
            // The phone calls this full, so it will never get closer to the target.
            r.charge == Charge.FULL && idle >= FULL_MS -> ring(s, now)
            r.charge == Charge.HOLDING && idle >= HOLD_MS -> s.copy(idleSince = since, held = true)
            else -> s.copy(idleSince = since)
        }
    }

    private fun ring(s: State, now: Moment) = s.copy(
        phase = Phase.RINGING,
        rings = s.rings + 1,
        reachedLevel = if (s.rings == 0) s.level else s.reachedLevel,
        reachedAt = if (s.rings == 0) now.wall else s.reachedAt,
        dueAt = now.elapsed + RING_MS,
        idleSince = 0,
        held = false,
    )

    private fun fresh(s: State) = State(
        phase = when {
            !s.plugged -> Phase.READY
            s.level >= s.target -> Phase.PAST
            else -> Phase.WATCHING
        },
        target = s.target,
        level = s.level,
        plugged = s.plugged,
    )

    private const val MINUTE = 60_000L
}
