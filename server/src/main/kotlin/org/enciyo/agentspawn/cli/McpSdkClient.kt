package org.enciyo.agentspawn.cli

import io.ktor.client.HttpClient
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.SseClientTransport
import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpClientTransport
import io.modelcontextprotocol.kotlin.sdk.shared.Transport
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ListToolsRequest
import io.modelcontextprotocol.kotlin.sdk.types.PaginatedRequestParams
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import org.enciyo.agentspawn.api.McpToolDto

/** What a connected MCP server told us about itself. */
data class McpServerInfo(
    val name: String?,
    val version: String?,
    val tools: List<McpToolDto>,
)

/** Connects to a remote MCP server and reads its tools. A seam so callers can be tested without a server. */
fun interface McpProbe {
    suspend fun probe(url: String, headers: Map<String, String>): McpServerInfo
}

/** Servers published under .../sse speak the older SSE transport, which Streamable HTTP clients cannot open. */
internal fun String.isLegacySseEndpoint() = substringBefore('?').trimEnd('/').endsWith("/sse")

/** The real probe: the official MCP Kotlin SDK over Streamable HTTP. */
class McpSdkClient : McpProbe {

    private val httpClient = HttpClient { install(SSE) }

    override suspend fun probe(url: String, headers: Map<String, String>): McpServerInfo {
        require(url.startsWith("http://") || url.startsWith("https://")) {
            "URL must start with http:// or https://"
        }
        val client = Client(clientInfo = Implementation(name = CLIENT_NAME, version = CLIENT_VERSION))
        val addHeaders: HttpRequestBuilder.() -> Unit = {
            headers.forEach { (name, value) -> header(name, value) }
        }
        val transport: Transport = if (url.isLegacySseEndpoint()) {
            SseClientTransport(httpClient, url, requestBuilder = addHeaders)
        } else {
            StreamableHttpClientTransport(httpClient, url, requestBuilder = addHeaders)
        }
        client.connect(transport)
        try {
            return McpServerInfo(
                name = client.serverVersion?.name,
                version = client.serverVersion?.version,
                tools = listAllTools(client),
            )
        } finally {
            client.close()
        }
    }

    /** Follows `nextCursor` so servers that page their tools are listed completely (capped, to stay bounded). */
    private suspend fun listAllTools(client: Client): List<McpToolDto> {
        val tools = mutableListOf<McpToolDto>()
        var cursor: String? = null
        repeat(MAX_PAGES) {
            val page = client.listTools(ListToolsRequest(cursor?.let { PaginatedRequestParams(cursor = it) }))
            tools += page.tools.map { tool ->
                McpToolDto(
                    name = tool.name,
                    description = tool.description,
                    inputSchema = schemaJson.encodeToJsonElement(tool.inputSchema),
                )
            }
            cursor = page.nextCursor ?: return tools
        }
        return tools
    }

    private companion object {
        const val CLIENT_NAME = "agentspawn"
        const val CLIENT_VERSION = "1.0"
        const val MAX_PAGES = 10
        val schemaJson = Json { encodeDefaults = false }
    }
}
