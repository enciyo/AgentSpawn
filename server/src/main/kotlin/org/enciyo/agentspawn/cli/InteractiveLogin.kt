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
 * Example: in Docker `claude auth login` can't open a browser. It prints an OAuth URL and waits at
 * "Paste code here if prompted >". [start] returns that URL; [submitCode] writes the code the user
 * copied from the browser into the waiting process.
 */
class InteractiveLogin(
    private val command: String,
    private val launcher: ProcessLauncher,
) {

    private var process: Process? = null
    private val output = StringBuffer()

    /** Starts the login for [user] (replacing a pending one) and returns what it printed within [waitSeconds]. */
    suspend fun start(user: UserContext?, waitSeconds: Long): Either<AppError, ShellResult> = withContext(Dispatchers.IO) {
        Either.catch {
            cancel()
            output.setLength(0)
            // `exec` makes the CLI replace the shell, so killing the process kills the CLI too.
            // A user's login runs in its home: an isolated uid may not be able to read the server's cwd.
            val started = launcher.start(user, "exec $command", workingDir = user?.home ?: ".", mergeStderr = true)
            process = started
            thread(isDaemon = true) {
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
                newLine()
                flush()
            }
            pending.waitFor(waitSeconds, TimeUnit.SECONDS)
            if (pending.isAlive) {
                cancel()
                raise("Login did not finish after the code was sent.\n${output.toString().takeLast(400)}")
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
        if (exitCode != null && exitCode != 0) raise("Login failed (exit $exitCode).\n${output.toString().takeLast(400)}")
        return ShellResult(output = output.toString().trim(), error = "", exitCode = exitCode, isTimeout = exitCode == null)
    }

    private fun Process.exitValueOrNull(): Int? = if (isAlive) null else exitValue()

    private fun raise(message: String): Nothing = throw IllegalStateException(message)
}
