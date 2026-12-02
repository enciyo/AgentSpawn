package org.enciyo.agentspawn.features.mcp

import kotlinx.coroutines.test.runTest
import org.enciyo.agentspawn.api.McpConnectionState
import org.enciyo.agentspawn.api.McpServerConfig
import org.enciyo.agentspawn.api.McpToolDto
import org.enciyo.agentspawn.cli.McpProbe
import org.enciyo.agentspawn.cli.McpServerInfo
import kotlin.test.Test
import kotlin.test.assertEquals

class McpStatusServiceTest {

    @Test
    fun `connected server lists its tools`() = runTest {
        var seen: Pair<String, Map<String, String>>? = null
        val service = McpStatusService { url, headers ->
            seen = url to headers
            McpServerInfo("docs", "2.1", listOf(McpToolDto(name = "search", description = "Find docs")))
        }

        val status = service.check(McpServerConfig(url = "https://x", headers = mapOf("Authorization" to "Bearer t")))

        assertEquals(McpConnectionState.CONNECTED, status.state)
        assertEquals("docs", status.serverName)
        assertEquals("search", status.tools.single().name)
        // the configured header is handed to the connection
        assertEquals("https://x" to mapOf("Authorization" to "Bearer t"), seen)
    }

    @Test
    fun `connection error becomes a failed status`() = runTest {
        val service = McpStatusService { _, _ -> error("Connection refused") }

        val status = service.check(McpServerConfig(url = "https://x"))

        assertEquals(McpConnectionState.FAILED, status.state)
        assertEquals("Connection refused", status.error)
    }

    @Test
    fun `command server is not supported`() = runTest {
        val service = McpStatusService(McpProbe { _, _ -> error("must not be called") })

        val status = service.check(McpServerConfig(command = "npx"))

        assertEquals(McpConnectionState.UNSUPPORTED, status.state)
    }
}
