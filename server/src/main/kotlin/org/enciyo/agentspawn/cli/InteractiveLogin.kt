package org.enciyo.agentspawn.cli

import arrow.core.Either
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.api.ShellResult
import org.enciyo.agentspawn.features.auth.UserContext
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * A CLI login that keeps its process alive so a code can be typed into its stdin later.
 *
 * Example: in Docker `claude setup-token` can't open a browser. It prints an OAuth URL and waits at
 * "Paste code here if prompted >". [start] returns that URL; [submitCode] writes the code the user
 * copied from the browser into the waiting process.
 */
class InteractiveLogin(
    private val command: String,
    private val launcher: ProcessLauncher,
    /** Env of the login process; a var here wins over the user's stored token of the same name. */
    private val env: Map<String, String> = emptyMap(),
    /**
     * Hides secrets the CLI prints (e.g. a token) in error messages, which reach the client.
     * A successful result keeps the full output: the caller may need what the CLI printed.
     */
    private val hideSecrets: (String) -> String = { it },
    /**
     * Runs the CLI in a pseudo-terminal. Some CLIs print nothing without one.
     *
     * Example: `claude setup-token` 2.1.333 writes no login URL to a pipe; under `script` it prints the URL
     * and "Paste code here if prompted >" at once. A terminal UI reads keys in raw mode, so the code
     * is followed by a separate `\r` (Enter), not `\n`.
     */
    terminal: Boolean = false,
) {

    /** Without util-linux `script` (macOS) the CLI runs in a pipe as before; there a browser finishes the login. */
    private val inTerminal = terminal && terminalAvailable

    private var process: Process? = null
    private var outputReader: Thread? = null
    private val output = StringBuffer()

    /** Starts the login for [user] (replacing a pending one) and returns what it printed within [waitSeconds]. */
    suspend fun start(user: UserContext?, waitSeconds: Long): Either<AppError, ShellResult> = withContext(Dispatchers.IO) {
        Either.catch {
            cancel()
            output.setLength(0)
            // `exec` makes the CLI replace the shell, so killing the process kills the CLI too.
            // A user's login runs in its home: an isolated uid may not be able to read the server's cwd.
            val shellCommand = if (inTerminal) terminalCommand(command) else "exec $command"
            val started = launcher.start(user, shellCommand, workingDir = user?.home ?: ".", env = env, mergeStderr = true)
            process = started
            outputReader = thread(isDaemon = true) {
                started.inputStream.bufferedReader().forEachLine { output.appendLine(it) }
            }
            // Return early once the process exits (e.g. a browser on this machine finished the login)
            withTimeoutOrNull(TimeUnit.SECONDS.toMillis(waitSeconds)) {
                while (started.isAlive) delay(200)
            }
            result(started)
        }.mapLeft { AppError.Internal(it.message ?: "Login could not start") }
    }

    /** Sends [code] to the pending login and waits up to [waitSeconds] for it to finish. */
    suspend fun submitCode(code: String, waitSeconds: Long): Either<AppError, ShellResult> = withContext(Dispatchers.IO) {
        val pending = process?.takeIf { it.isAlive }
            ?: return@withContext Either.Left(AppError.Internal("No login is waiting for a code. Start the login again."))
        Either.catch {
            pending.outputStream.bufferedWriter().apply {
                write(code.trim())
                if (inTerminal) {
                    // Enter in the same write is read as part of a paste and doesn't submit the code
                    flush()
                    delay(ENTER_DELAY_MILLIS)
                    write("\r")
                } else {
                    newLine()
                }
                flush()
            }
            pending.waitFor(waitSeconds, TimeUnit.SECONDS)
            if (pending.isAlive) {
                cancel()
                raise("Login did not finish after the code was sent.\n${outputTail()}")
            }
            process = null
            result(pending)
        }.mapLeft { AppError.Internal(it.message ?: "Login failed") }
    }

    /** Kills the pending login, if any. */
    fun cancel() {
        // The CLI may start helpers of its own; don't leave them behind
        process?.takeIf { it.isAlive }?.destroyTree()
        process = null
    }

    private fun result(process: Process): ShellResult {
        val exitCode = process.exitValueOrNull()
        // The process is gone, but its last lines (e.g. a token printed just before exiting) may still be in the pipe
        if (exitCode != null) outputReader?.join(OUTPUT_DRAIN_MILLIS)
        if (exitCode != null && exitCode != 0) raise("Login failed (exit $exitCode).\n${outputTail()}")
        return ShellResult(output = output.toString().trim(), error = "", exitCode = exitCode, isTimeout = exitCode == null)
    }

    /** The end of the output for an error message; secrets are hidden before cutting, so no part of one is left. */
    private fun outputTail(): String = hideSecrets(output.toString()).takeLast(400)

    private fun Process.exitValueOrNull(): Int? = if (isAlive) null else exitValue()

    private fun raise(message: String): Nothing = throw IllegalStateException(message)

    internal companion object {
        /** A helper the CLI started may keep the pipe open after it exits; don't wait on it forever. */
        const val OUTPUT_DRAIN_MILLIS = 2_000L

        /** Gap between a pasted code and Enter, so the terminal UI sees them as two inputs. */
        const val ENTER_DELAY_MILLIS = 500L

        /** util-linux `script` is in the Docker image; macOS has a BSD `script` with other flags. */
        val terminalAvailable: Boolean by lazy {
            runCatching {
                val process = ProcessBuilder("script", "-V").redirectErrorStream(true).start()
                process.inputStream.readBytes()
                process.waitFor() == 0
            }.getOrDefault(false)
        }

        /**
         * Runs [command] under util-linux `script`. `-e` returns the CLI's exit code; the wide terminal keeps
         * a long URL or token on one line.
         *
         * Example: `claude setup-token` becomes
         * `exec script -qfec 'stty cols 1000 rows 50 2>/dev/null; exec claude setup-token' /dev/null`
         */
        fun terminalCommand(command: String): String {
            val script = "stty cols $TERMINAL_COLUMNS rows 50 2>/dev/null; exec $command"
            return "exec script -qfec '${script.replace("'", "'\\''")}' /dev/null"
        }

        private const val TERMINAL_COLUMNS = 1000
    }
}
