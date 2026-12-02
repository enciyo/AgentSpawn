package org.enciyo.agentspawn.features.mcp

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.enciyo.agentspawn.api.McpConnectionState
import org.enciyo.agentspawn.api.McpServerConfig
import org.enciyo.agentspawn.api.McpStatusDto
import org.enciyo.agentspawn.cli.McpProbe
import java.nio.channels.UnresolvedAddressException
import kotlin.time.Duration.Companion.seconds

/**
 * Checks whether a remote MCP server answers and which tools it offers.
 * Any failure becomes a FAILED status with a reason, never an exception, so one broken server cannot break the page.
 * Example: a refused connection shows as "Connection refused".
 */
class McpStatusService(
    private val probe: McpProbe,
) {

    suspend fun check(server: McpServerConfig): McpStatusDto {
        val url = server.url ?: return McpStatusDto(
            state = McpConnectionState.UNSUPPORTED,
            error = "Only URL servers can be checked",
        )
        return try {
            val info = withTimeout(TIMEOUT) { probe.probe(url, server.headers) }
            McpStatusDto(
                state = McpConnectionState.CONNECTED,
                serverName = info.name,
                serverVersion = info.version,
                tools = info.tools,
            )
        } catch (e: TimeoutCancellationException) {
            failed("Timed out after ${TIMEOUT.inWholeSeconds}s")
        } catch (e: Exception) {
            failed(e.reason())
        }
    }

    /** The SDK wraps the real cause ("Error while sending message: null"), so show the innermost one. */
    private fun Throwable.reason(): String {
        val root = generateSequence(this) { it.cause }.last()
        val text = when (root) {
            is UnresolvedAddressException -> "Host not found"
            else -> root.message?.takeIf { it.isNotBlank() } ?: message ?: root::class.simpleName.orEmpty()
        }
        return text.lineSequence().first().take(MAX_REASON_LENGTH)
    }

    private fun failed(reason: String) = McpStatusDto(state = McpConnectionState.FAILED, error = reason)

    private companion object {
        val TIMEOUT = 15.seconds
        const val MAX_REASON_LENGTH = 160
    }
}
