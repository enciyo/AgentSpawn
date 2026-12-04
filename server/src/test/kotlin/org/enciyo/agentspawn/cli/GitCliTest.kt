package org.enciyo.agentspawn.cli

import kotlinx.coroutines.runBlocking
import org.enciyo.agentspawn.features.agent.RecordingShell
import kotlin.test.Test
import kotlin.test.assertEquals

class GitCliTest {

    private val shell = RecordingShell()
    private val git = GitCli(shell)

    @Test
    fun `commands that reach the remote authenticate through gh`(): Unit = runBlocking {
        git.fetch(workSpace = "/repo")
        git.push(branch = "feature", workSpace = "/repo")
        git.pull(branch = "feature", workSpace = "/repo")

        val ghHelper = "-c credential.https://github.com.helper= " +
            "-c 'credential.https://github.com.helper=!gh auth git-credential'"
        assertEquals(
            listOf(
                "git -C /repo $ghHelper fetch origin --prune --no-tags",
                "git -C /repo $ghHelper push origin feature ",
                "git -C /repo $ghHelper pull origin feature",
            ),
            shell.calls.map { it.command },
        )
    }

    @Test
    fun `shellEscape keeps quotes and substitutions literal for sh`() {
        val text = "it's \"done\" \$(echo hacked) `id`"

        val process = ProcessBuilder("sh", "-c", "printf %s ${text.shellEscape()}").start()

        assertEquals(text, process.inputStream.bufferedReader().readText())
    }
}
