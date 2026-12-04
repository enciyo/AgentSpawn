package org.enciyo.agentspawn.data

import kotlinx.browser.localStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Holds the session token sent as `Authorization: Bearer <token>`.
 * It is kept in localStorage so a page reload keeps the user signed in.
 * When [token] becomes `null` (logout or a `401` from the server) the app returns to Login.
 */
class SessionStore {

    private val _token = MutableStateFlow(localStorage.getItem(TOKEN_KEY))
    val token: StateFlow<String?> = _token.asStateFlow()

    fun save(token: String) {
        // Cached lists belong to the previous user
        ListCache.clearPersisted()
        localStorage.setItem(TOKEN_KEY, token)
        _token.value = token
    }

    fun clear() {
        ListCache.clearPersisted()
        localStorage.removeItem(TOKEN_KEY)
        _token.value = null
    }

    private companion object {
        const val TOKEN_KEY = "agentspawn.token"
    }
}
