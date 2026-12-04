package org.enciyo.agentspawn.data

import kotlinx.browser.localStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Last known string lists (repositories, branches, models) so screens can show them instantly
 * while a fresh copy loads (stale-while-revalidate). Kept in memory and in localStorage.
 * Lists belong to one user, so a login or logout wipes everything.
 */
class ListCache(sessionStore: SessionStore) {

    private val memory = mutableMapOf<String, List<String>>()
    private val serializer = ListSerializer(String.serializer())

    init {
        // Entries from earlier page loads join the LRU, so eviction trims localStorage to MAX_ENTRIES as well
        runCatching {
            persistedKeys().map { it.removePrefix(PREFIX) }.forEach { key ->
                readPersisted(key)?.let { remember(key, it) } ?: localStorage.removeItem(PREFIX + key)
            }
        }
        sessionStore.token
            .drop(1)
            .onEach { clear() }
            .launchIn(CoroutineScope(SupervisorJob() + Dispatchers.Default))
    }

    /** Reading moves the entry to the newest position, so the least recently used one is dropped first. */
    fun get(key: String): List<String>? {
        val value = memory.remove(key) ?: readPersisted(key)
        if (value != null) remember(key, value)
        return value
    }

    fun put(key: String, value: List<String>) {
        remember(key, value)
        // Storage can be full or blocked; the in-memory copy still works
        runCatching { localStorage.setItem(PREFIX + key, Json.encodeToString(serializer, value)) }
    }

    /** Evicted entries leave localStorage too, so both stay at [MAX_ENTRIES]. */
    private fun remember(key: String, value: List<String>) {
        memory.remove(key)
        memory[key] = value
        while (memory.size > MAX_ENTRIES) {
            val oldest = memory.keys.first()
            memory.remove(oldest)
            runCatching { localStorage.removeItem(PREFIX + oldest) }
        }
    }

    private fun clear() {
        memory.clear()
        // Blocked storage throws here; that must not end the collector that clears on the next session change
        runCatching { clearPersisted() }
    }

    private fun readPersisted(key: String): List<String>? = runCatching {
        localStorage.getItem(PREFIX + key)?.let { Json.decodeFromString(serializer, it) }
    }.getOrNull()

    companion object {
        private const val PREFIX = "agentspawn.cache."
        private const val MAX_ENTRIES = 50

        /**
         * Removes the lists kept in localStorage. [SessionStore] calls it on every login and logout: this cache is
         * only created with the chat screen, so a session change before that would otherwise leave them in place.
         */
        fun clearPersisted() {
            persistedKeys().forEach { localStorage.removeItem(it) }
        }

        /** Full localStorage keys of this cache, prefix included. */
        private fun persistedKeys() = (0 until localStorage.length).mapNotNull { localStorage.key(it) }
            .filter { it.startsWith(PREFIX) }

        fun modelsKey(provider: String) = "models:$provider"
        fun reposKey(query: String) = "repos:$query"
        fun branchesKey(repo: String, query: String) = "branches:$repo:$query"
    }
}
