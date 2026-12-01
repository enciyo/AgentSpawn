package org.enciyo.agentspawn.features.shell

import arrow.core.Either
import org.enciyo.agentspawn.*
import org.enciyo.agentspawn.api.ShellResult
import org.enciyo.agentspawn.cli.Command
import org.enciyo.agentspawn.cli.ProcessLauncher
import org.enciyo.agentspawn.cli.ShellRunner
import org.enciyo.agentspawn.features.auth.currentUserOrNull


/** Runs commands as the user of the current request, or as the server user outside a request. */
class ShellService(private val launcher: ProcessLauncher) : ShellRunner {
    override suspend fun runSync(
        vararg args: Command,
        timeoutSeconds: Long,
        workingDir: String,
        interruptible: Boolean,
        env: Map<String, String>,
        stdin: String?,
    ): Either<AppError, ShellResult> {
        val command = args.joinToString(" ") { it.str }
        return command.exec(
            launcher = launcher,
            user = currentUserOrNull(),
            timeout = timeoutSeconds,
            workingDir = workingDir.orDefaultDir(),
            interruptible = interruptible,
            env = env,
            stdin = stdin,
        ).toEither()
    }

    override suspend fun runSyncCommand(
        command: String,
        timeoutSeconds: Long,
        workingDir: String
    ) =
        command.exec(
            launcher = launcher,
            user = currentUserOrNull(),
            timeout = timeoutSeconds,
            workingDir = workingDir.orDefaultDir(),
        ).toEither()

    /**
     * A blank working dir means the user's home, or the server's own dir outside a request.
     * Example: `POST /shell/create` sends none; an empty dir would make every run fail to start.
     */
    private suspend fun String.orDefaultDir(): String = ifBlank { currentUserOrNull()?.home ?: "." }
}
