package org.enciyo.agentspawn.features.mcp

import kotlinx.coroutines.test.runTest
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.api.McpServerConfig
import org.enciyo.agentspawn.api.UpsertMcpServerRequest
import org.enciyo.agentspawn.cli.FileCli
import org.enciyo.agentspawn.features.agent.RecordingShell
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Upsert and delete rewrite the whole MCP config from what they read.
 * Example: a read that comes back empty although the file lists three servers must not save a config with one.
 */
class McpServiceTest {

    private val shell = RecordingShell()
    private val service = McpService(FileCli(shell), McpStatusService { _, _ -> error("not used") })

    @Test
    fun `upsert refuses to overwrite a config it could not read`() = runTest {
        // `cat` succeeded but printed nothing, while `test -s` says the file has content: the output was lost
        shell.output = { "" }

        val result = service.upsert(UpsertMcpServerRequest(name = "docs", command = "npx"))

        assertIs<AppError.Internal>(result.leftOrNull())
        assertTrue(writes().isEmpty(), writes().toString())
    }

    @Test
    fun `delete refuses to overwrite a config it could not read`() = runTest {
        shell.output = { "" }

        val result = service.delete("docs")

        assertIs<AppError.Internal>(result.leftOrNull())
        assertTrue(writes().isEmpty(), writes().toString())
    }

    @Test
    fun `upsert starts a new config when there is none`() = runTest {
        // `cat` and `test -s` both fail for a missing file
        shell.exitCode = { if (it.startsWith("cat ~/") || it.startsWith("test -s")) 1 else 0 }

        val result = service.upsert(UpsertMcpServerRequest(name = "docs", command = "npx"))

        assertEquals(mapOf("docs" to McpServerConfig(command = "npx")), result.getOrNull()?.mcpServers)
        assertTrue(writes().isNotEmpty())
    }

    @Test
    fun `headers of existing servers survive an upsert`() = runTest {
        // The header was dropped on the way through, then the rewritten file lost it for good
        shell.output = { """{"mcpServers":{"github":{"url":"https://example.com/mcp","headers":{"Authorization":"Bearer x"}}}}""" }

        val result = service.upsert(
            UpsertMcpServerRequest(name = "docs", url = "https://docs.example.com", headers = mapOf("X-Key" to "1"))
        )

        val servers = result.getOrNull()?.mcpServers
        assertEquals(mapOf("Authorization" to "Bearer x"), servers?.get("github")?.headers)
        assertEquals(mapOf("X-Key" to "1"), servers?.get("docs")?.headers)
    }

    @Test
    fun `upsert keeps the servers already configured`() = runTest {
        shell.output = { """{"mcpServers":{"github":{"url":"https://example.com/mcp"}}}""" }

        val result = service.upsert(UpsertMcpServerRequest(name = "docs", command = "npx"))

        assertEquals(setOf("github", "docs"), result.getOrNull()?.mcpServers?.keys)
    }

    /** Commands that replace a config file. */
    private fun writes() = shell.calls.map { it.command }.filter { ">" in it }
}
