package org.enciyo.agentspawn.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import org.enciyo.agentspawn.api.AgentContentDto

/**
 * Last fetched history of each chat, so reopening a chat shows it at once while a fresh copy loads.
 * Memory only: histories can be large and are not worth persisting.
 * A login or logout wipes it, since chats belong to one user.
 */
class AgentContentCache(sessionStore: SessionStore) {

    private val memory = mutableMapOf<String, AgentContentDto>()

    init {
        sessionStore.token
            .drop(1)
            .onEach { memory.clear() }
            .launchIn(CoroutineScope(SupervisorJob() + Dispatchers.Default))
    }

    /** Reading moves the chat to the newest position, so the least recently used one is dropped first. */
    fun get(id: String): AgentContentDto? = memory.remove(id)?.also { memory[id] = it }

    fun put(id: String, content: AgentContentDto) {
        memory.remove(id)
        memory[id] = content
        while (memory.size > MAX_CHATS) memory.remove(memory.keys.first())
    }

    fun remove(id: String) {
        memory.remove(id)
    }

    private companion object {
        const val MAX_CHATS = 20
    }
}
