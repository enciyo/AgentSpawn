package org.enciyo.agentspawn.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed interface AgentLifecycleEvent {

    @Serializable
    @SerialName("AgentCreated")
    data class AgentCreated(val agent: AgentDto) : AgentLifecycleEvent

    @Serializable
    @SerialName("AgentStatusChanged")
    data class AgentStatusChanged(val id: String, val status: AgentStatus) : AgentLifecycleEvent

    @Serializable
    @SerialName("AgentDeleted")
    data class AgentDeleted(val id: String) : AgentLifecycleEvent

    @Serializable
    @SerialName("ProviderAuthChanged")
    data class ProviderAuthChanged(val provider: String, val isLoggedIn: Boolean) : AgentLifecycleEvent
}
