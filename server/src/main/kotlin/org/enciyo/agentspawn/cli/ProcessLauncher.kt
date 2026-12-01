package org.enciyo.agentspawn.cli

import org.enciyo.agentspawn.features.auth.UserContext
import java.io.File

/**
 * The only place that starts child processes, so every process runs as the user it works for.
 *
 * Example: with isolation on, `gh auth status` for user 3 runs as
 * `/usr/bin/setpriv --reuid=10003 ... /usr/bin/env -i HOME=/data/users/3 ... sh -c "umask 077; gh auth status"`
 * with an empty environment, so it can't read other users' files or the server's secrets (`POSTGRES_PASSWORD`).
 * `--no-new-privs` and `--inh-caps=-all` stop it from regaining root through a setuid binary or
 * inherited capabilities, and `TMPDIR` points at the user's own `~/tmp` instead of the shared `/tmp`.
 */
class ProcessLauncher(private val isolationEnabled: Boolean) {

    /**
     * The argv that runs [command] for [user].
     * `null` user (startup and system jobs) runs as the server user with the server's environment.
     */
    fun command(user: UserContext?, command: String, env: Map<String, String> = emptyMap()): List<String> = when {
        user == null -> listOf("sh", "-c", command)
        !isolationEnabled -> listOf("sh", "-c", "umask 077; $command")
        else -> listOf(
            SETPRIV, "--reuid=${user.uid}", "--regid=${user.uid}", "--clear-groups",
            "--no-new-privs", "--inh-caps=-all", "--",
            ENV, "-i", "HOME=${user.home}", "USER=${user.linuxUser}", "PATH=$AGENT_PATH", "LANG=C.UTF-8",
            "TMPDIR=${user.tmpDir}",
        ) + env.map { (key, value) -> "$key=$value" } + listOf("sh", "-c", "umask 077; $command")
    }

    /** Starts [command] for [user] in [workingDir]; [mergeStderr] sends stderr to stdout. */
    fun start(
        user: UserContext?,
        command: String,
        workingDir: String,
        env: Map<String, String> = emptyMap(),
        mergeStderr: Boolean = false,
    ): Process = processBuilder(user, command, workingDir, env, mergeStderr).start()

    /** The builder [start] runs; tests check its environment without needing `setpriv`. */
    internal fun processBuilder(
        user: UserContext?,
        command: String,
        workingDir: String,
        env: Map<String, String> = emptyMap(),
        mergeStderr: Boolean = false,
    ): ProcessBuilder {
        val builder = ProcessBuilder(command(user, command, env))
            .directory(File(workingDir))
            .redirectErrorStream(mergeStderr)
        val environment = builder.environment()
        when {
            user == null -> environment.putAll(env)
            !isolationEnabled -> {
                environment["HOME"] = user.home
                environment["TMPDIR"] = user.tmpDir
                environment.putAll(env)
            }
            // Isolated: setpriv starts with an empty environment and `env -i` in the argv sets the user's.
            // Once setpriv drops to the user's uid, the `env` it starts is readable by the user in
            // /proc/<pid>/environ, so the server's environment (POSTGRES_PASSWORD) must not reach it.
            else -> environment.clear()
        }
        return builder
    }

    /** Private temp dir (mode 700, made by the provisioner), so temp files never land in the shared `/tmp`. */
    private val UserContext.tmpDir get() = "$home/tmp"

    private companion object {
        /** Absolute, since setpriv starts with no PATH. */
        const val SETPRIV = "/usr/bin/setpriv"
        const val ENV = "/usr/bin/env"

        /** `env -i` drops the server's PATH; agent CLIs are installed under these directories. */
        const val AGENT_PATH = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
    }
}

/**
 * Kills this process and everything it started.
 *
 * Example: bash runs `sh -c "umask 077; sleep 8"` with `sleep` as a child, so killing only the root
 * would leave `sleep` running. Children are snapshotted first: once the root dies they are re-parented
 * and no longer its descendants.
 */
fun Process.destroyTree() {
    val children = descendants().toList()
    children.forEach { it.destroyForcibly() }
    destroyForcibly()
}
