package org.enciyo.agentspawn.cli.acp

import com.agentclientprotocol.model.Cost
import com.agentclientprotocol.model.Usage
import com.agentclientprotocol.rpc.ACPJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.enciyo.agentspawn.api.AgentUsage
import org.enciyo.agentspawn.api.acp.ContentBlock
import org.enciyo.agentspawn.api.acp.SessionUpdate
import com.agentclientprotocol.model.SessionUpdate as AcpSessionUpdate

// Converts the ACP SDK's types into the DTOs the web client gets.

private val appJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

/**
 * Both follow the ACP schema, so the SDK's update is converted through its wire JSON;
 * types the client doesn't render are dropped.
 */
internal fun AcpSessionUpdate.toAppUpdate(): SessionUpdate? {
    val wire = ACPJson.encodeToJsonElement(AcpSessionUpdate.serializer(), this).jsonObject
    if (wire["sessionUpdate"]?.jsonPrimitive?.contentOrNull !in SessionUpdate.SUPPORTED) return null
    return runCatching { appJson.decodeFromJsonElement(SessionUpdate.serializer(), wire) }
        .onFailure { println("[ACP] session/update not readable: ${it.message}") }
        .getOrNull()
}

/** Null when the agent reported neither tokens nor cost. Cost counts only when it is in USD. */
internal fun toAgentUsage(tokens: Usage?, cost: Cost?): AgentUsage? {
    val usdCost = cost?.takeIf { it.currency.equals("USD", ignoreCase = true) }?.amount ?: 0.0
    if (tokens == null && usdCost == 0.0) return null
    return AgentUsage(
        inputTokens = tokens?.let { it.inputTokens + (it.cachedReadTokens ?: 0) + (it.cachedWriteTokens ?: 0) } ?: 0,
        outputTokens = tokens?.outputTokens ?: 0,
        costUsd = usdCost,
    )
}

internal fun textBlock(text: String) = ContentBlock(type = "text", text = text)
