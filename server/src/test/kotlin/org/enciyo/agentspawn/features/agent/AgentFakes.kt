package org.enciyo.agentspawn.features.agent

import arrow.core.Either
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.api.ShellResult
import org.enciyo.agentspawn.cli.Command
import org.enciyo.agentspawn.cli.ShellRunner
import org.enciyo.agentspawn.cli.acp.AcpAgent
import org.enciyo.agentspawn.cli.agent.AgentCli
import org.enciyo.agentspawn.features.auth.UserContext
import org.enciyo.agentspawn.features.auth.currentUser
import org.enciyo.agentspawn.features.auth.currentUserOrNull

/** Records who ran each command; [output] decides what the command printed. Nothing is executed. */
internal class RecordingShell : ShellRunner {
    class Call(val userId: Int?, val command: String, val stdin: String? = null)

    val calls = mutableListOf<Call>()
    var output: suspend () -> String = { "" }

    /** Exit code of each command, e.g. `{ if (it.startsWith("test -s")) 1 else 0 }` for a missing file. */
    var exitCode: (command: String) -> Int = { 0 }

    fun commandsOf(user: UserContext) = calls.filter { it.userId == user.userId }.map { it.command }

    override suspend fun runSync(
        vararg args: Command,
        timeoutSeconds: Long,
        workingDir: String,
        interruptible: Boolean,
        env: Map<String, String>,
        stdin: String?,
    ) = record(args.joinToString(" ") { it.str }, stdin)

    override suspend fun runSyncCommand(command: String, timeoutSeconds: Long, workingDir: String) = record(command)

    private suspend fun record(command: String, stdin: String? = null): Either<AppError, ShellResult> {
        calls += Call(currentUserOrNull()?.userId, command, stdin)
        return Either.Right(ShellResult(output = output(), error = "", exitCode = exitCode(command.trim()), isTimeout = false))
    }
}

/** Provider whose account calls answer for the current user; [clearedBy] records who cleared sessions. */
internal class FakeAgentCli(override val acp: AcpAgent) : AgentCli {
    val clearedBy = mutableListOf<Int?>()

    override suspend fun login() = ok()
    override suspend fun logout() = ok()
    override suspend fun status() = ok("Logged in as ${currentUser().username}")
    override suspend fun listChats(): Either<AppError, List<String>> = Either.Right(emptyList())
    override suspend fun clear() {
        clearedBy += currentUserOrNull()?.userId
    }

    private fun ok(output: String = ""): Either<AppError, ShellResult> =
        Either.Right(ShellResult(output = output, error = "", exitCode = 0, isTimeout = false))
}
