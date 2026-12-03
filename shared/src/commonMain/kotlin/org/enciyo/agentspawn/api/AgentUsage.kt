package org.enciyo.agentspawn.api

import kotlinx.serialization.Serializable

/** Token and cost usage of an agent; the same shape serves a single turn and a chat's running total. */
@Serializable
data class AgentUsage(
    /** Input tokens including cache reads and writes. */
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    /** Reported by the provider, in USD; 0 when it reports none. */
    val costUsd: Double = 0.0,
) {
    val totalTokens: Long get() = inputTokens + outputTokens

    operator fun plus(other: AgentUsage) = AgentUsage(
        inputTokens = inputTokens + other.inputTokens,
        outputTokens = outputTokens + other.outputTokens,
        costUsd = costUsd + other.costUsd,
    )
}
