package org.enciyo.agentspawn.features.shell

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.enciyo.agentspawn.cli.ProcessLauncher
import org.enciyo.agentspawn.features.auth.UserContext
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** `POST /shell/create` sends no working dir; the command must still start somewhere the user can enter. */
class ShellServiceTest {

    // Canonical, so `pwd` compares equal on macOS (/var -> /private/var)
    private val home = Files.createTempDirectory("home").toFile().canonicalPath
    private val user = UserContext(userId = 3, username = "user3", isAdmin = false, linuxUser = "as_u3", uid = 10_003, home = home)
    private val service = ShellService(ProcessLauncher(isolationEnabled = false))

    @AfterTest
    fun cleanUp() {
        File(home).deleteRecursively()
    }

    @Test
    fun `command without a working dir runs in the user home`(): Unit = runBlocking {
        val result = withContext(user) { service.runSyncCommand("pwd") }

        assertEquals(home, result.getOrNull()?.output, result.leftOrNull()?.toString())
    }

    @Test
    fun `command without a working dir or user runs in the server dir`(): Unit = runBlocking {
        val result = service.runSyncCommand("pwd")

        assertEquals(File(".").canonicalPath, result.getOrNull()?.output, result.leftOrNull()?.toString())
    }
}
