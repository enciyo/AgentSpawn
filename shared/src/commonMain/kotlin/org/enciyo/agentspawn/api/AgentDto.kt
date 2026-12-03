package org.enciyo.agentspawn.api

import kotlinx.serialization.Serializable

@Serializable
data class AgentDto(
    val id: String,
    val status: AgentStatus,
    val title: String,
    val branchName: String,
    val ref: String,
    val repository: String,
    val provider: String,
    val lastModel: String,
    /** Owner of the chat. */
    val userId: Int,
    /** ACP session id; null for pre-ACP agents (whose session id is then [id]). */
    val sessionId: String? = null,
    /** Running token and cost total over all of the chat's turns. */
    val usage: AgentUsage = AgentUsage(),
) {
    /** Started without a repository: runs in an empty local workspace, never pushes or opens a PR. */
    val isScratch: Boolean get() = repository.isBlank()
}
