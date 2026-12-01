package org.enciyo.agentspawn.features.auth

import kotlinx.coroutines.currentCoroutineContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * The authenticated user of a request. It is the Ktor principal and travels in the coroutine context,
 * so singleton services read it with [currentUser] instead of taking it as a parameter.
 */
class UserContext(
    val userId: Int,
    val username: String,
    val isAdmin: Boolean,
    /** Linux account that runs this user's processes. */
    val linuxUser: String,
    val uid: Int,
    /** `HOME` of every process started for this user. */
    val home: String,
) : AbstractCoroutineContextElement(UserContext) {
    companion object Key : CoroutineContext.Key<UserContext>
}

/** The user of the current request; fails outside an authenticated request. */
suspend fun currentUser(): UserContext =
    currentUserOrNull() ?: error("No user in coroutine context")

/** The user of the current request, or `null` for startup and system jobs that run as the server user. */
suspend fun currentUserOrNull(): UserContext? = currentCoroutineContext()[UserContext]

class UserContextFactory(private val usersRoot: String) {
    fun of(user: User) = UserContext(
        userId = user.id,
        username = user.username,
        isAdmin = user.isAdmin,
        linuxUser = "as_u${user.id}",
        uid = UID_BASE + user.id,
        home = "$usersRoot/${user.id}",
    )

    private companion object {
        /** Keeps app user ids clear of the system and regular Linux uid ranges. */
        const val UID_BASE = 10_000
    }
}
