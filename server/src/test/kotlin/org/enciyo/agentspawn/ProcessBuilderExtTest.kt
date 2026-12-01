package org.enciyo.agentspawn

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.enciyo.agentspawn.cli.ProcessLauncher
import org.enciyo.agentspawn.features.auth.UserContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * With a user, the launcher runs `sh -c "umask 077; <command>"`. bash does not exec the last command of
 * a list, so the command is a child of the root process; stopping a run must kill that child too.
 */
class ProcessBuilderExtTest {

    private val launcher = ProcessLauncher(isolationEnabled = false)
    private val dir = Files.createTempDirectory("exec-test").toFile()
    private val pidFile = File(dir, "pid")
    private val user = UserContext(
        userId = 3, username = "user3", isAdmin = false, linuxUser = "as_u3", uid = 10_003, home = dir.path,
    )

    // A child shell that records its pid and then becomes a long sleep
    private val command = "sh -c 'echo \$\$ > ${pidFile.path}; exec sleep 30'"

    @AfterTest
    fun cleanUp() {
        childPid()?.let { pid -> ProcessHandle.of(pid).ifPresent { it.destroyForcibly() } }
        dir.deleteRecursively()
    }

    @Test
    fun `timeout kills the child of a user command`(): Unit = runBlocking {
        command.exec(launcher, user, timeout = 1)
        assertChildExited()
    }

    @Test
    fun `cancel kills the child of a user command`(): Unit = runBlocking {
        val run = launch(Dispatchers.IO) { command.exec(launcher, user, timeout = 30) }
        while (childPid() == null) delay(50)
        run.cancelAndJoin()
        assertChildExited()
    }

    @Test
    fun `output written right before exit is not lost`(): Unit = runBlocking {
        // The process can exit while its last output still waits in the pipe; closing the streams at exit
        // dropped it, and an MCP read that came back empty was then written back as an empty config
        repeat(20) { run ->
            val result = "seq 1 20000".exec(launcher, user).getOrThrow()

            assertEquals("20000", result.output.lines().last(), "run $run")
        }
    }

    @Test
    fun `stdin reaches the command`(): Unit = runBlocking {
        val file = File(dir, "out")

        "cat > ${file.path}".exec(launcher, user, timeout = 5, stdin = "{\"token\": \"t0k\"}")

        assertEquals("{\"token\": \"t0k\"}", file.readText())
    }

    @Test
    fun `mcp config is never logged`(): Unit = runBlocking {
        // The config holds the tokens of the user's MCP servers; the server log is not the place for them
        val config = File(dir, ".agentspawn/mcp.json").apply { parentFile.mkdirs(); writeText("{\"TOKEN\": \"t0k\"}") }

        val log = captureStdout { "cat ${config.path}".exec(launcher, user) }

        assertFalse("t0k" in log, log)
    }

    private suspend fun captureStdout(block: suspend () -> Unit): String {
        val original = System.out
        val captured = ByteArrayOutputStream()
        System.setOut(PrintStream(captured, true))
        try {
            block()
        } finally {
            System.setOut(original)
        }
        return captured.toString()
    }

    private suspend fun assertChildExited() {
        val child = ProcessHandle.of(checkNotNull(childPid()) { "command never started" })
        // SIGKILL is delivered asynchronously; give the OS a moment to reap the child
        repeat(50) {
            if (child.map { it.isAlive }.orElse(false)) delay(100)
        }
        assertFalse(child.map { it.isAlive }.orElse(false), "child process still running")
    }

    private fun childPid(): Long? = pidFile.takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull()
}
