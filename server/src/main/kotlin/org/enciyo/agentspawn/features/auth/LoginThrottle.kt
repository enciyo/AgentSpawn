package org.enciyo.agentspawn.features.auth

import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Slows down password guessing per username, in memory.
 *
 * Example: the first 5 attempts for "ayse" since her last successful login go through. After the 5th the
 * name is locked for 30 seconds, after the 6th for 1 minute, doubling up to 15 minutes; a success clears it.
 * An attempt is counted before its password is checked, so parallel requests cannot all slip in before the lock.
 */
class LoginThrottle(private val clock: () -> Long) {

    private class Attempts(val count: Int, val lockedUntil: Long, val lastAt: Long)

    private val attempts = ConcurrentHashMap<String, Attempts>()

    /** Counts an attempt for [username]; false when the name is locked and the attempt must be refused. */
    fun tryAttempt(username: String): Boolean {
        val now = clock()
        forgetQuiet(now)
        var allowed = false
        attempts.compute(username) { _, previous ->
            if (previous != null && now < previous.lockedUntil) return@compute previous
            allowed = true
            val count = (previous?.count ?: 0) + 1
            Attempts(count, lockedUntil = now + lockFor(count), lastAt = now)
        }
        return allowed
    }

    /** A successful login starts the count over. */
    fun reset(username: String) {
        attempts.remove(username)
    }

    private fun lockFor(count: Int): Long {
        if (count < FREE_ATTEMPTS) return 0
        val doublings = (count - FREE_ATTEMPTS).coerceAtMost(MAX_DOUBLINGS)
        return minOf(FIRST_LOCK_MS shl doublings, MAX_LOCK_MS)
    }

    /** Names nobody tried for an hour are forgotten, so guessing random names cannot grow the map forever. */
    private fun forgetQuiet(now: Long) {
        attempts.values.removeIf { now - it.lastAt > FORGET_AFTER_MS }
    }

    private companion object {
        const val FREE_ATTEMPTS = 5

        /** Past this many doublings the lock is far above [MAX_LOCK_MS]; also keeps the shift from overflowing. */
        const val MAX_DOUBLINGS = 10
        val FIRST_LOCK_MS = 30.seconds.inWholeMilliseconds
        val MAX_LOCK_MS = 15.minutes.inWholeMilliseconds
        val FORGET_AFTER_MS = 1.hours.inWholeMilliseconds
    }
}
