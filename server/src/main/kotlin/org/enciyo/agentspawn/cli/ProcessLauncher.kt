package org.enciyo.agentspawn.cli

import org.enciyo.agentspawn.features.auth.UserContext
import java.io.File

/**
 * The only place that starts child processes, so every process runs as the user it works for.
 *
 * Example: with isolation on, `gh auth status` for user 3 runs as
 * `setpriv --reuid=10003 ... env -i HOME=/data/users/3 ... sh -c "umask 077; gh auth status"`,
 * so it can't read other users' files or the server's secrets (`POSTGRES_PASSWORD`).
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
            "setpriv", "--reuid=${user.uid}", "--regid=${user.uid}", "--clear-groups", "--",
            "env", "-i", "HOME=${user.home}", "USER=${user.linuxUser}", "PATH=$AGENT_PATH", "LANG=C.UTF-8",
        ) + env.map { (key, value) -> "$key=$value" } + listOf("sh", "-c", "umask 077; $command")
    }

    /** Starts [command] for [user] in [workingDir]; [mergeStderr] sends stderr to stdout. */
    fun start(
        user: UserContext?,
        command: String,
        workingDir: String,
        env: Map<String, String> = emptyMap(),
        mergeStderr: Boolean = false,
    ): Process {
        val builder = ProcessBuilder(command(user, command, env))
            .directory(File(workingDir))
            .redirectErrorStream(mergeStderr)
        val environment = builder.environment()
        when {
            user == null -> environment.putAll(env)
            !isolationEnabled -> {
                environment["HOME"] = user.home
                environment.putAll(env)
            }
            // Isolated: `env -i` in the argv sets the whole environment
        }
        return builder.start()
    }

    private companion object {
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
