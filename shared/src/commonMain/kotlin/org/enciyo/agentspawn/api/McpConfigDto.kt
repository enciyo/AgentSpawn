package org.enciyo.agentspawn.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class McpServerConfig(
    val command: String? = null,
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val url: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

@Serializable
data class McpConfigDto(
    val mcpServers: Map<String, McpServerConfig> = emptyMap(),
)

@Serializable
data class UpsertMcpServerRequest(
    val name: String,
    val command: String? = null,
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val url: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

@Serializable
data class McpToolDto(
    val name: String,
    val description: String? = null,
    val inputSchema: JsonElement? = null,
)

@Serializable
enum class McpConnectionState { CONNECTED, FAILED, UNSUPPORTED }

/** Result of one live check of an MCP server: did it answer, and which tools does it offer. */
@Serializable
data class McpStatusDto(
    val state: McpConnectionState,
    val serverName: String? = null,
    val serverVersion: String? = null,
    val tools: List<McpToolDto> = emptyList(),
    val error: String? = null,
)
