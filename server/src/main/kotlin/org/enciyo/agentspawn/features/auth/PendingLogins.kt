package org.enciyo.agentspawn.features.auth

/** CLI logins kept waiting for a code, one per user; a deleted user's login must not outlive them. */
fun interface PendingLogins {
    /** Cancels user [userId]'s pending login, if any, and drops it. */
    fun forget(userId: Int)
}
