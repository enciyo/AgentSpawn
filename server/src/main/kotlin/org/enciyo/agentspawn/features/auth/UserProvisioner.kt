package org.enciyo.agentspawn.features.auth

import arrow.core.Either
import arrow.core.flatMap
import arrow.core.left
import arrow.core.raise.either
import arrow.core.right
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.cli.ProcessLauncher
import java.io.File

/** Creates and removes the Linux account and home directory behind an app user. */
interface UserProvisioner {
    /** Idempotent: safe to call for a user whose account already exists. */
    suspend fun ensure(user: UserContext): Either<AppError, Unit>
    suspend fun remove(user: UserContext): Either<AppError, Unit>
}

/**
 * Gives each app user a Linux account `as_u<id>` (uid = gid = `10000 + id`) and a private home.
 *
 * Example: for user 4, [ensure] runs `useradd --uid 10004 --gid 10004 ... as_u4` and makes `/data/users/4`
 * and `/data/users/4/tmp` mode 700, owned by 10004. With isolation off every process runs as the server
 * user, so only the directories are made.
 */
class LinuxUserProvisioner(
    private val shell: ServerShell,
    private val isolationEnabled: Boolean,
    private val usersRoot: String,
) : UserProvisioner {

    override suspend fun ensure(user: UserContext): Either<AppError, Unit> = either {
        val home = quote(user.home)
        val tmp = quote("${user.home}/tmp")
        if (!isolationEnabled) {
            // Processes still need their home as cwd and its tmp as TMPDIR. Every process already runs as
            // the server user here, so a link planted at ~/tmp reaches nothing that user could not change anyway.
            run(user, "mkdir -p $home $tmp && chmod 700 $home $tmp").bind()
            return@either
        }
        // Each step is skipped when already done, so a start after a partial failure finishes the job
        run(user, "getent group ${user.linuxUser} >/dev/null || groupadd --gid ${user.uid} ${user.linuxUser}").bind()
        run(
            user,
            "id -u ${user.linuxUser} >/dev/null 2>&1 || useradd --uid ${user.uid} --gid ${user.uid} --no-create-home " +
                "--home-dir $home --shell /bin/sh ${user.linuxUser}",
        ).bind()
        // Root only touches the home itself: its parent belongs to root, so the user cannot swap it for a link
        run(user, "mkdir -p $home && chown ${user.uid}:${user.uid} $home && chmod 700 $home").bind()
        // Everything inside the home is made as the user. The user can replace ~/tmp with a link to /etc or
        // another home, and a root chown or chmod would follow that link and hand them the target.
        // `env -i` before setpriv: the server's environment holds POSTGRES_PASSWORD and ADMIN_PASSWORD, and the
        // user can read the environment of the program setpriv starts as them.
        run(
            user,
            "env -i PATH=/usr/sbin:/usr/bin:/sbin:/bin " +
                "/usr/bin/setpriv --reuid=${user.uid} --regid=${user.uid} --clear-groups --no-new-privs --inh-caps=-all -- " +
                "sh -c 'mkdir -p \"\$1\" && chmod 700 \"\$1\"' _ $tmp",
        ).bind()
    }

    /** Kills the user's processes, then deletes the account and the home with everything in it. */
    override suspend fun remove(user: UserContext): Either<AppError, Unit> = either {
        if (!isolationEnabled) return@either
        if (!isUserHome(user.home)) {
            raise(AppError.Internal("Refusing to delete ${user.home}: not a home under $usersRoot"))
        }
        // userdel refuses an account that still runs processes; pkill exits 1 when none were running
        run(user, "pkill -KILL -u ${user.uid} || [ \$? -eq 1 ]").bind()
        run(user, "! id -u ${user.linuxUser} >/dev/null 2>&1 || userdel ${user.linuxUser}").bind()
        // userdel usually deletes the user's group as well
        run(user, "! getent group ${user.linuxUser} >/dev/null || groupdel ${user.linuxUser}").bind()
        run(user, "rm -rf ${quote(user.home)}").bind()
    }

    /**
     * Ensures every user at startup: container rebuilds wipe `/etc/passwd` but keep the homes.
     * A failing user is logged and skipped, so one broken account does not stop the server.
     */
    suspend fun ensureAll(users: List<UserContext>) {
        users.forEach { user -> ensure(user) }
    }

    /** Only a direct child of [usersRoot] may be deleted, so a wrong home can never wipe `/` or a whole tree. */
    private fun isUserHome(home: String): Boolean {
        val root = File(usersRoot).normalize()
        return root.isAbsolute && root.parentFile != null && File(home).normalize().parentFile == root
    }

    /** Runs [command] as the server user; the failure details go to the log, not to the client. */
    private suspend fun run(user: UserContext, command: String): Either<AppError, Unit> =
        shell.run(command).mapLeft { failure ->
            println("[Provisioner] ${user.linuxUser}: `$command` failed: $failure")
            AppError.Internal("Could not update the Linux account of ${user.username}")
        }

    /** Single-quotes [value] for `sh`, so a path with spaces or quotes stays one argument. */
    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"
}

/** Runs a command as the server user (root in Docker); the seam that lets tests record provisioning commands. */
fun interface ServerShell {
    /** Runs [command] with `sh -c`; Left describes the failure, e.g. `exit 9: groupadd: group 'as_u4' already exists`. */
    suspend fun run(command: String): Either<String, Unit>
}

/**
 * [ServerShell] on [ProcessLauncher] with no user. It never uses ShellRunner, which picks up the request's
 * user: inside an admin's request `useradd` would otherwise run as the admin's uid and fail.
 */
class LauncherServerShell(private val launcher: ProcessLauncher) : ServerShell {
    override suspend fun run(command: String): Either<String, Unit> = withContext(Dispatchers.IO) {
        Either.catch {
            val process = launcher.start(user = null, command = command, workingDir = "/", mergeStderr = true)
            val output = process.inputStream.bufferedReader().readText().trim()
            process.waitFor() to output
        }
            .mapLeft { "could not start: ${it.message}" }
            .flatMap { (exitCode, output) -> if (exitCode == 0) Unit.right() else "exit $exitCode: $output".left() }
    }
}
