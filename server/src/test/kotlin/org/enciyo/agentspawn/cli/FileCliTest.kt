package org.enciyo.agentspawn.cli

import kotlinx.coroutines.test.runTest
import org.enciyo.agentspawn.features.agent.RecordingShell
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class FileCliTest {

    private val shell = RecordingShell()

    @Test
    fun `write sends the content on stdin, never in argv`() = runTest {
        // Any user can read every process's argv in /proc/<pid>/cmdline, and the MCP config holds tokens
        val content = """{"mcpServers":{"docs":{"env":{"TOKEN":"t0k"}}}}"""

        FileCli(shell).write(Folders.MCP_CONFIG, content)

        val call = shell.calls.single()
        assertFalse("t0k" in call.command, call.command)
        assertEquals(content, call.stdin)
    }
}
