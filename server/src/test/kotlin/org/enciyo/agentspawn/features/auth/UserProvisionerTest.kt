package org.enciyo.agentspawn.features.auth

import arrow.core.Either
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.cli.ProcessLauncher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class UserProvisionerTest {

    private val shell = RecordingServerShell()
    private val ayse = UserContextFactory(USERS_ROOT).of(User(4, "ayse", "hash", isAdmin = false))

    @Test
    fun `ensure creates account with fixed uid`() = runBlocking {
        assertEquals(Either.Right(Unit), provisioner().ensure(ayse))

        assertEquals(
            listOf(
                "getent group as_u4 >/dev/null || groupadd --gid 10004 as_u4",
                "id -u as_u4 >/dev/null 2>&1 || useradd --uid 10004 --gid 10004 --no-create-home " +
                    "--home-dir '/data/users/4' --shell /bin/sh as_u4",
                "mkdir -p '/data/users/4' && chown 10004:10004 '/data/users/4' && chmod 700 '/data/users/4'",
                "env -i PATH=/usr/sbin:/usr/bin:/sbin:/bin " +
                    "/usr/bin/setpriv --reuid=10004 --regid=10004 --clear-groups --no-new-privs --inh-caps=-all -- " +
                    "sh -c 'mkdir -p \"\$1\" && chmod 700 \"\$1\"' _ '/data/users/4/tmp'",
            ),
            shell.commands,
        )
    }

    @Test
    fun `commands run as the user do not inherit the server environment`() = runBlocking {
        // The server's environment holds POSTGRES_PASSWORD and ADMIN_PASSWORD; the user can read the
        // environment of its own processes
        provisioner().ensure(ayse)

        // `env -i` comes before setpriv: once setpriv drops to the user's uid, the program it starts is
        // readable by the user, so setpriv itself must already run without the server's environment
        val asUser = shell.commands.filter { "setpriv --reuid=10004 " in it }
        assertTrue(asUser.isNotEmpty())
        assertTrue(asUser.all { it.startsWith("env -i PATH=/usr/sbin:/usr/bin:/sbin:/bin /usr/bin/setpriv ") }, asUser.toString())
    }

    @Test
    fun `root never changes paths inside the home`() = runBlocking {
        // The user owns the home, so they can swap ~/tmp for a link to /etc or another home;
        // a root chown or chmod through that link would hand them the target
        provisioner().ensure(ayse)

        val asRoot = shell.commands.filterNot { "setpriv --reuid=10004 " in it }
        assertTrue(asRoot.none { "/data/users/4/" in it }, asRoot.toString())
    }

    @Test
    fun `ensure is idempotent`() = runBlocking {
        // Every start ensures every user again, so creating an existing group or account must be skipped
        provisioner().ensure(ayse)

        assertTrue(shell.commands[0].startsWith("getent group as_u4 >/dev/null || groupadd"))
        assertTrue(shell.commands[1].startsWith("id -u as_u4 >/dev/null 2>&1 || useradd"))
        assertTrue(shell.commands[2].startsWith("mkdir -p"))
        assertTrue(shell.commands[3].contains("mkdir -p"))
    }

    @Test
    fun `ensure stops at the first failing command`() = runBlocking {
        shell.failOn = "useradd"

        val result = provisioner().ensure(ayse)

        assertIs<AppError.Internal>(result.leftOrNull())
        assertTrue(shell.commands.none { it.startsWith("mkdir") })
    }

    @Test
    fun `isolation off only makes the dir`() = runBlocking {
        val provisioner = provisioner(isolationEnabled = false)

        assertEquals(Either.Right(Unit), provisioner.ensure(ayse))
        assertEquals(Either.Right(Unit), provisioner.remove(ayse))

        // Processes still need their home as cwd and its tmp as TMPDIR; there is no account to create or remove
        assertEquals(
            listOf("mkdir -p '/data/users/4' '/data/users/4/tmp' && chmod 700 '/data/users/4' '/data/users/4/tmp'"),
            shell.commands,
        )
    }

    @Test
    fun `remove kills processes then deletes account and home`() = runBlocking {
        assertEquals(Either.Right(Unit), provisioner().remove(ayse))

        assertEquals(
            listOf(
                "pkill -KILL -u 10004 || [ \$? -eq 1 ]",
                "! id -u as_u4 >/dev/null 2>&1 || userdel as_u4",
                "! getent group as_u4 >/dev/null || groupdel as_u4",
                "rm -rf '/data/users/4'",
            ),
            shell.commands,
        )
    }

    @Test
    fun `remove stops at the first failing command`() = runBlocking {
        shell.failOn = "userdel"

        assertIs<AppError.Internal>(provisioner().remove(ayse).leftOrNull())
        assertTrue(shell.commands.none { it.startsWith("rm") })
    }

    @Test
    fun `remove refuses path outside users root`() = runBlocking {
        listOf("/", "", USERS_ROOT, "$USERS_ROOT/", "$USERS_ROOT/../../etc", "/data/other/4", "$USERS_ROOT/4/projects").forEach { home ->
            val result = provisioner().remove(ayse.withHome(home))

            assertIs<AppError.Internal>(result.leftOrNull(), home)
        }
        // Refused before anything runs: no processes killed, no account or files removed
        assertEquals(emptyList(), shell.commands)
    }

    @Test
    fun `paths are quoted for the shell`() = runBlocking {
        val user = UserContextFactory("/srv/it's here").of(User(4, "ayse", "hash", isAdmin = false))

        LinuxUserProvisioner(shell, isolationEnabled = true, usersRoot = "/srv/it's here").remove(user)

        assertEquals("rm -rf '/srv/it'\\''s here/4'", shell.commands.last())
    }

    @Test
    fun `ensureAll continues after a failing user`() = runBlocking {
        shell.failOn = "as_u4"
        val bora = UserContextFactory(USERS_ROOT).of(User(5, "bora", "hash", isAdmin = false))

        provisioner().ensureAll(listOf(ayse, bora))

        assertTrue(shell.commands.any { "useradd --uid 10005" in it })
    }

    @Test
    fun `server shell reports exit code and output`() = runBlocking {
        val shell = LauncherServerShell(ProcessLauncher(isolationEnabled = false))

        assertEquals(Either.Right(Unit), shell.run("true"))
        assertEquals(Either.Left("exit 3: boom"), shell.run("echo boom >&2; exit 3"))
    }

    @Test
    fun `server shell runs as the server user inside a user request`() = runBlocking {
        // A user's command would go through setpriv as that user; useradd must run as the server (root) instead
        val shell = LauncherServerShell(ProcessLauncher(isolationEnabled = true))

        val result = withContext(ayse) { shell.run("test \"\$HOME\" = '${System.getenv("HOME")}'") }

        assertEquals(Either.Right(Unit), result)
    }

    private fun provisioner(isolationEnabled: Boolean = true) =
        LinuxUserProvisioner(shell, isolationEnabled, usersRoot = USERS_ROOT)

    private fun UserContext.withHome(home: String) =
        UserContext(userId, username, isAdmin, linuxUser, uid, home)

    private class RecordingServerShell : ServerShell {
        val commands = mutableListOf<String>()

        /** Commands containing this text fail. */
        var failOn: String? = null

        override suspend fun run(command: String): Either<String, Unit> {
            commands += command
            val fails = failOn?.let { it in command } ?: false
            return if (fails) Either.Left("exit 1: failed") else Either.Right(Unit)
        }
    }

    private companion object {
        const val USERS_ROOT = "/data/users"
    }
}
