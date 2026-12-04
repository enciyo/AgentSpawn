package org.enciyo.agentspawn.cli

import kotlinx.coroutines.runBlocking
import org.enciyo.agentspawn.features.auth.UserContext
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InteractiveLoginTest {

    private val home = Files.createTempDirectory("login-home").toFile()
    private val user = UserContext(
        userId = 3,
        username = "user3",
        isAdmin = false,
        linuxUser = "as_u3",
        uid = 10_003,
        home = home.canonicalPath,
    )

    /** User 3 has a stored Claude token. */
    private val launcher = ProcessLauncher(isolationEnabled = false) { mapOf("CLAUDE_CODE_OAUTH_TOKEN" to "stored-token") }

    @AfterTest
    fun tearDown() {
        home.deleteRecursively()
    }

    @Test
    fun `login env wins over the user's stored token`() = runBlocking {
        val login = InteractiveLogin(
            "echo \"token=[\$CLAUDE_CODE_OAUTH_TOKEN]\"",
            launcher,
            env = mapOf("CLAUDE_CODE_OAUTH_TOKEN" to ""),
        )

        val result = login.start(user, waitSeconds = 5)

        assertEquals("token=[]", result.getOrNull()?.output)
    }

    @Test
    fun `lines printed right before the login exits are in the result`() = runBlocking {
        val login = InteractiveLogin("sh -c 'read code; echo \"saved \$code\"'", launcher)
        login.start(user, waitSeconds = 0)

        val result = login.submitCode("abc", waitSeconds = 5)

        assertEquals("saved abc", result.getOrNull()?.output)
    }

    @Test
    fun `a terminal command runs in a terminal and keeps single quotes`() {
        // Needs util-linux `script` (Docker image, Linux CI); macOS has none
        org.junit.Assume.assumeTrue(InteractiveLogin.terminalAvailable)
        val command = "[ -t 1 ] && echo 'it'\\''s a terminal'"
        val process = ProcessBuilder("sh", "-c", InteractiveLogin.terminalCommand(command))
            .redirectErrorStream(true)
            .redirectInput(ProcessBuilder.Redirect.from(java.io.File("/dev/null")))
            .start()

        val output = process.inputStream.bufferedReader().readText()
        process.waitFor()

        assertTrue("it's a terminal" in output, output)
        assertEquals(0, process.exitValue(), output)
    }

    @Test
    fun `a failed login hides secrets in its error`() = runBlocking {
        val login = InteractiveLogin(
            "sh -c 'read code; echo \"token: secret-123\"; exit 3'",
            launcher,
            hideSecrets = { it.replace("secret-123", "[hidden]") },
        )
        login.start(user, waitSeconds = 0)

        val message = login.submitCode("abc", waitSeconds = 5).leftOrNull()?.message.orEmpty()

        assertTrue("exit 3" in message, message)
        assertTrue("token: [hidden]" in message, message)
        assertFalse("secret-123" in message, message)
    }
}
