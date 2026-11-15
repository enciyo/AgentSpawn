package org.enciyo.agentspawn.api

import kotlinx.serialization.Serializable

@Serializable
data class AgentDiffDto(
    val id: String,
    val diff: String,
    val hasChanges: Boolean,
)

@Serializable
data class ApproveAgentRequest(
    val commitMessage: String? = null,
    val prTitle: String? = null,
    val prBody: String? = null,
)
