package org.enciyo.agentspawn.cli.providers

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.enciyo.agentspawn.api.ShellResult
import org.enciyo.agentspawn.cli.FileCli
import org.enciyo.agentspawn.cli.ProcessLauncher
import org.enciyo.agentspawn.features.agent.RecordingShell
import org.enciyo.agentspawn.features.auth.UserContext
import org.enciyo.agentspawn.features.secrets.FakeSecretStore
import org.enciyo.agentspawn.features.secrets.SecretKind
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClaudeCliTest {

    private val home = Files.createTempDirectory("claude-home").toFile()
    private val user = UserContext(
        userId = 3,
        username = "user3",
        isAdmin = false,
        linuxUser = "as_u3",
        uid = 10_003,
        home = home.canonicalPath,
    )
    private val token = "sk-ant-oat01-" + "Ab3_-x".repeat(16)

    private val shell = RecordingShell()
    private val store = FakeSecretStore()

    @AfterTest
    fun tearDown() {
        home.deleteRecursively()
    }

    @Test
    fun `login runs setup-token without the stored token and saves the token it prints`() = runBlocking {
        val claude = ClaudeCli(shell, FileCli(shell), fakeSetupTokenLauncher(), store)

        // Waits LOGIN_URL_WAIT_SECONDS (8 s): the fake CLI keeps waiting for the code like the real one
        val started = withContext(user) { claude.login() }.getOrNull()?.output.orEmpty()
        val submitted = withContext(user) { claude.submitLoginCode("code-from-browser") }

        assertTrue("token in env: []" in started, started)
        assertTrue("https://claude.ai/oauth/authorize" in started, started)
        assertEquals(token, store.get(user.userId, SecretKind.CLAUDE))
        val output = submitted.getOrNull()?.output.orEmpty()
        assertTrue(ClaudeSetupToken.HIDDEN in output, output)
        assertFalse(token.takeLast(15) in output, output)
    }

    @Test
    fun `a login that finishes at start saves the token and hides it`() = runBlocking {
        val claude = ClaudeCli(shell, FileCli(shell), fakeSetupTokenLauncher(waitsForCode = false), store)

        val output = withContext(user) { claude.login() }.getOrNull()?.output.orEmpty()

        assertEquals(token, store.get(user.userId, SecretKind.CLAUDE))
        assertTrue(ClaudeSetupToken.HIDDEN in output, output)
        assertFalse(token.takeLast(15) in output, output)
    }

    @Test
    fun `a login that printed no token is an error and saves nothing`() = runBlocking {
        val claude = ClaudeCli(shell, FileCli(shell), ProcessLauncher(false), store)

        val result = withContext(user) { claude.saveSetupToken(loginOutput("Paste code here if prompted > ****")) }

        assertTrue("without printing a token" in result.leftOrNull()?.message.orEmpty(), result.toString())
        assertNull(store.get(user.userId, SecretKind.CLAUDE))
    }

    @Test
    fun `a token that cannot be saved is an error that does not show it`() = runBlocking {
        val claude = ClaudeCli(shell, FileCli(shell), ProcessLauncher(false), store)
        store.failPut = true

        val result = withContext(user) { claude.saveSetupToken(loginOutput("Your OAuth token:\n$token")) }

        val message = result.leftOrNull()?.message.orEmpty()
        assertTrue("could not be saved" in message, message)
        assertFalse("sk-ant-" in message, message)
    }

    @Test
    fun `a token login without email is logged in`() = runBlocking {
        shell.output = { """{"loggedIn":true,"authMethod":"oauth_token","apiProvider":"firstParty"}""" }

        assertEquals("Logged in as Claude token", status())
    }

    @Test
    fun `a stored login shows its email`() = runBlocking {
        shell.output = { """{"loggedIn":true,"authMethod":"claude.ai","email":"ayse@example.com"}""" }

        assertEquals("Logged in as ayse@example.com", status())
    }

    @Test
    fun `logged out status stays as the CLI printed it`() = runBlocking {
        val loggedOut = """{"loggedIn":false,"authMethod":"none"}"""
        shell.output = { loggedOut }

        assertEquals(loggedOut, status())
    }

    @Test
    fun `logout deletes the stored token before the CLI logs out`() = runBlocking {
        store.put(user.userId, SecretKind.CLAUDE, token)
        shell.output = { "token during logout: ${store.get(user.userId, SecretKind.CLAUDE)}" }
        val claude = ClaudeCli(shell, FileCli(shell), ProcessLauncher(false), store)

        val result = withContext(user) { claude.logout() }

        assertNull(store.get(user.userId, SecretKind.CLAUDE))
        assertEquals(listOf("claude auth logout"), shell.calls.map { it.command })
        assertEquals("token during logout: null", result.getOrNull()?.output)
    }

    private suspend fun status(): String? {
        val claude = ClaudeCli(shell, FileCli(shell), ProcessLauncher(false), store)
        return withContext(user) { claude.status() }.getOrNull()?.output
    }

    private fun loginOutput(output: String) = ShellResult(output = output, error = "", exitCode = 0, isTimeout = false)

    /**
     * A launcher whose user has a stale stored Claude token and a fake `claude` first on PATH. The fake shows
     * which token reached it, prints a login URL, waits for the code, then prints [token] colored and cut at
     * 80 columns, like the real terminal UI.
     */
    private fun fakeSetupTokenLauncher(waitsForCode: Boolean = true): ProcessLauncher {
        val bin = File(home, "bin").apply { mkdirs() }
        // Without a code wait, the fake finishes at once, like a login a local browser approved
        val readCode = if (waitsForCode) "printf 'Paste code here if prompted > '; read code" else ":"
        File(bin, "claude").apply {
            writeText(
                """
                #!/bin/sh
                [ "${'$'}1" = "setup-token" ] || exit 2
                echo "token in env: [${'$'}CLAUDE_CODE_OAUTH_TOKEN]"
                echo "https://claude.ai/oauth/authorize?code=true"
                $readCode
                printf '\033[33m%s\n%s\033[39m\n\n' '${token.take(80)}' '${token.drop(80)}'
                echo "Store this token securely. You won't be able to see it again."
                """.trimIndent()
            )
            setExecutable(true)
        }
        val path = "${bin.canonicalPath}:${System.getenv("PATH")}"
        return ProcessLauncher(isolationEnabled = false) {
            mapOf("PATH" to path, SecretKind.CLAUDE.envVar to "stale-token")
        }
    }
}
