package org.enciyo.agentspawn.cli

import kotlinx.coroutines.runBlocking
import org.enciyo.agentspawn.features.auth.UserContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProcessLauncherTest {

    @Test
    fun `isolated command drops privileges and sets the user's env`() {
        val argv = ProcessLauncher(true).command(user(id = 3, home = "/data/users/3"), "gh auth status")
        assertEquals(
            listOf(
                "/usr/bin/setpriv", "--reuid=10003", "--regid=10003", "--clear-groups", "--no-new-privs", "--inh-caps=-all", "--",
                "/usr/bin/env",
            ),
            argv.take(8),
        )
        assertTrue("HOME=/data/users/3" in argv)
        assertTrue("TMPDIR=/data/users/3/tmp" in argv)
        assertEquals("umask 077; gh auth status", argv.last())
        assertTrue(argv.none { it.startsWith("POSTGRES_") })
    }

    @Test
    fun `isolated command passes caller env after the user's env`() {
        val argv = ProcessLauncher(true).command(user(id = 3, home = "/data/users/3"), "gh auth login", mapOf("BROWSER" to "true"))
        assertEquals(
            listOf(
                "/usr/bin/setpriv", "--reuid=10003", "--regid=10003", "--clear-groups", "--no-new-privs", "--inh-caps=-all", "--",
                "/usr/bin/env", "HOME=/data/users/3", "USER=as_u3",
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", "LANG=C.UTF-8",
                "TMPDIR=/data/users/3/tmp",
                "BROWSER=true",
                "sh", "-c", "umask 077; gh auth login",
            ),
            argv,
        )
    }

    @Test
    fun `isolated start passes no server environment to setpriv`() {
        // setpriv, and the `env` it starts after dropping to the user's uid, would otherwise hold the server's
        // POSTGRES_PASSWORD and ADMIN_PASSWORD, readable by the user in /proc/<pid>/environ
        val builder = runBlocking {
            ProcessLauncher(true).processBuilder(
                user = user(id = 3, home = "/data/users/3"),
                command = "gh auth status",
                workingDir = ".",
                env = mapOf("BROWSER" to "true"),
            )
        }

        assertEquals(emptyMap(), builder.environment())
    }

    @Test
    fun `isolated start passes the user's tokens in the environment and never in argv`() {
        // Other users can read any argv in /proc/<pid>/cmdline, but not another uid's /proc/<pid>/environ
        val builder = runBlocking {
            launcherWithTokens(isolationEnabled = true).processBuilder(
                user = user(id = 3, home = "/data/users/3"),
                command = "gh auth status",
                workingDir = ".",
            )
        }

        assertEquals(mapOf("GH_TOKEN" to "token-of-3"), builder.environment())
        assertTrue(builder.command().none { "token-of-3" in it }, builder.command().toString())
    }

    @Test
    fun `isolated env keeps the tokens and adds the user's env and caller env`() {
        val builder = runBlocking {
            launcherWithTokens(isolationEnabled = true).processBuilder(
                user = user(id = 3, home = "/data/users/3"),
                command = "echo \"\$HOME|\$GH_TOKEN|\$BROWSER\"",
                workingDir = ".",
                env = mapOf("BROWSER" to "true"),
            )
        }
        // Runs what setpriv would exec as the user, since setpriv itself needs root and Linux
        builder.command(builder.command().dropWhile { it != "/usr/bin/env" })

        assertEquals(listOf("/data/users/3|token-of-3|true"), builder.start().outputLines())
    }

    @Test
    fun `non isolated start gives the user's tokens to the process`() {
        val process = runBlocking {
            launcherWithTokens(isolationEnabled = false).start(
                user = user(id = 3, home = "/data/users/3"),
                command = "echo \"\$GH_TOKEN\"",
                workingDir = ".",
            )
        }
        assertEquals(listOf("token-of-3"), process.outputLines())
    }

    @Test
    fun `caller env wins over a stored token of the same name`() {
        val user = user(id = 3, home = "/data/users/3")
        val explicit = mapOf("GH_TOKEN" to "explicit")

        val isolated = runBlocking {
            launcherWithTokens(isolationEnabled = true).processBuilder(user, "x", ".", env = explicit)
        }
        val plain = runBlocking {
            launcherWithTokens(isolationEnabled = false).start(user, "echo \"\$GH_TOKEN\"", ".", env = explicit)
        }

        assertEquals(emptyMap(), isolated.environment())
        assertTrue("GH_TOKEN=explicit" in isolated.command())
        assertEquals(listOf("explicit"), plain.outputLines())
    }

    @Test
    fun `no user gets no tokens`() {
        val asked = mutableListOf<Int>()
        val launcher = ProcessLauncher(true) { userId -> asked += userId; mapOf("AGENTSPAWN_TEST_TOKEN" to "secret") }

        val builder = runBlocking { launcher.processBuilder(user = null, command = "x", workingDir = ".") }

        assertFalse("AGENTSPAWN_TEST_TOKEN" in builder.environment())
        assertEquals(emptyList(), asked)
    }

    @Test
    fun `non isolated command only adds umask`() {
        assertEquals(listOf("sh", "-c", "umask 077; x"), ProcessLauncher(false).command(user(id = 3, home = "/data/users/3"), "x"))
    }

    @Test
    fun `non isolated sets HOME and TMPDIR only`() {
        val process = runBlocking {
            ProcessLauncher(false).start(
                user = user(id = 3, home = "/data/users/3"),
                command = "echo \"\$HOME\"; echo \"\$TMPDIR\"; umask; echo \"\${PATH:+inherited}\"",
                workingDir = ".",
            )
        }
        // HOME and TMPDIR are the user's, files are private, and the rest of the server environment is kept
        assertEquals(listOf("/data/users/3", "/data/users/3/tmp", "0077", "inherited"), process.outputLines())
    }

    @Test
    fun `no user runs plain sh`() {
        assertEquals(listOf("sh", "-c", "x"), ProcessLauncher(true).command(null, "x"))
        assertEquals(listOf("sh", "-c", "x"), ProcessLauncher(false).command(null, "x"))
    }

    @Test
    fun `no user keeps the server environment plus caller env`() {
        val process = runBlocking {
            ProcessLauncher(true).start(
                user = null,
                command = "echo \"\$HOME|\$GREETING\"",
                workingDir = ".",
                env = mapOf("GREETING" to "hello"),
            )
        }
        assertEquals(listOf("${System.getenv("HOME")}|hello"), process.outputLines())
    }

    @Test
    fun `mergeStderr sends stderr to stdout`() {
        val process = runBlocking {
            ProcessLauncher(false).start(user = null, command = "echo out; echo err >&2", workingDir = ".", mergeStderr = true)
        }
        assertEquals(listOf("out", "err"), process.outputLines())
    }

    /** Every user has a stored GitHub token `token-of-<id>`. */
    private fun launcherWithTokens(isolationEnabled: Boolean) =
        ProcessLauncher(isolationEnabled) { userId -> mapOf("GH_TOKEN" to "token-of-$userId") }

    private fun Process.outputLines(): List<String> {
        val lines = inputStream.bufferedReader().readLines()
        waitFor()
        return lines
    }

    private fun user(id: Int, home: String) = UserContext(
        userId = id,
        username = "user$id",
        isAdmin = false,
        linuxUser = "as_u$id",
        uid = 10_000 + id,
        home = home,
    )
}
