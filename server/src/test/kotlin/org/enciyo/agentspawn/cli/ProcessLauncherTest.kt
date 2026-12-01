package org.enciyo.agentspawn.cli

import org.enciyo.agentspawn.features.auth.UserContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProcessLauncherTest {

    @Test
    fun `isolated command drops privileges and clears env`() {
        val argv = ProcessLauncher(true).command(user(id = 3, home = "/data/users/3"), "gh auth status")
        assertEquals(
            listOf(
                "/usr/bin/setpriv", "--reuid=10003", "--regid=10003", "--clear-groups", "--no-new-privs", "--inh-caps=-all", "--",
                "/usr/bin/env", "-i",
            ),
            argv.take(9),
        )
        assertTrue("HOME=/data/users/3" in argv)
        assertTrue("TMPDIR=/data/users/3/tmp" in argv)
        assertEquals("umask 077; gh auth status", argv.last())
        assertTrue(argv.none { it.startsWith("POSTGRES_") })
    }

    @Test
    fun `isolated command passes caller env inside the cleared env`() {
        val argv = ProcessLauncher(true).command(user(id = 3, home = "/data/users/3"), "gh auth login", mapOf("BROWSER" to "true"))
        assertEquals(
            listOf(
                "/usr/bin/setpriv", "--reuid=10003", "--regid=10003", "--clear-groups", "--no-new-privs", "--inh-caps=-all", "--",
                "/usr/bin/env", "-i", "HOME=/data/users/3", "USER=as_u3",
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
        val builder = ProcessLauncher(true).processBuilder(
            user = user(id = 3, home = "/data/users/3"),
            command = "gh auth status",
            workingDir = ".",
            env = mapOf("BROWSER" to "true"),
        )

        assertEquals(emptyMap(), builder.environment())
    }

    @Test
    fun `non isolated command only adds umask`() {
        assertEquals(listOf("sh", "-c", "umask 077; x"), ProcessLauncher(false).command(user(id = 3, home = "/data/users/3"), "x"))
    }

    @Test
    fun `non isolated sets HOME and TMPDIR only`() {
        val process = ProcessLauncher(false).start(
            user = user(id = 3, home = "/data/users/3"),
            command = "echo \"\$HOME\"; echo \"\$TMPDIR\"; umask; echo \"\${PATH:+inherited}\"",
            workingDir = ".",
        )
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
        val process = ProcessLauncher(true).start(
            user = null,
            command = "echo \"\$HOME|\$GREETING\"",
            workingDir = ".",
            env = mapOf("GREETING" to "hello"),
        )
        assertEquals(listOf("${System.getenv("HOME")}|hello"), process.outputLines())
    }

    @Test
    fun `mergeStderr sends stderr to stdout`() {
        val process = ProcessLauncher(false).start(user = null, command = "echo out; echo err >&2", workingDir = ".", mergeStderr = true)
        assertEquals(listOf("out", "err"), process.outputLines())
    }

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
