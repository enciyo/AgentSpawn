package org.enciyo.agentspawn.features.process

import arrow.core.Either
import arrow.core.raise.either
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.api.ProcessDto
import org.enciyo.agentspawn.features.auth.UserContext
import java.io.File
import kotlin.jvm.optionals.getOrNull

/**
 * Lists and stops the processes running under the server: agent (ACP) sessions, shell commands
 * left running in the background, login flows, and anything those started (e.g. a dev server an agent ran).
 *
 * A user sees only the processes of their Linux account; an admin sees all of them.
 * [linuxUserOf] names the account a process runs as (replaceable in tests, where every process is the same user).
 */
class ProcessService(
    private val isolationEnabled: Boolean,
    private val linuxUserOf: (ProcessHandle) -> String? = { it.info().user().getOrNull() },
) {

    fun list(user: UserContext): List<ProcessDto> =
        visibleTo(user)
            .map { it.toDto() }
            .sortedBy { it.pid }

    /** Only processes [user] can see can be stopped, never arbitrary PIDs on the machine. */
    fun kill(user: UserContext, pid: Long): Either<AppError, Unit> = either {
        val process = visibleTo(user).find { it.pid() == pid }
            ?: raise(AppError.NotFound("Process not found: $pid"))
        // Children first, so a killed shell doesn't leave its commands orphaned
        process.descendants().forEach { it.destroy() }
        process.destroy()
    }

    /**
     * With isolation off (development) every child runs as the server user, so nothing tells users apart
     * and all managed processes are shown.
     */
    private fun visibleTo(user: UserContext): List<ProcessHandle> {
        val all = managed()
        if (user.isAdmin || !isolationEnabled) return all
        return all.filter { linuxUserOf(it) == user.linuxUser }
    }

    /**
     * The server's descendants, plus — in Docker with `init: true` — the processes the init reaper adopted:
     * a command an agent detached (e.g. `nohup npm run dev &`) outlives its shell and is re-parented to PID 1.
     * Zombies (finished, not yet reaped) are left out: they use nothing and can't be stopped.
     */
    private fun managed(): List<ProcessHandle> {
        val self = ProcessHandle.current()
        val roots = listOfNotNull(self, initReaper(self))
        return roots.flatMap { it.descendants().toList() }
            .distinctBy { it.pid() }
            .filter { it.pid() != self.pid() && it.isAlive && !it.isZombie() }
    }

    /** PID 1 when it is Docker's init (tini), not the server itself; null outside such a container. */
    private fun initReaper(self: ProcessHandle): ProcessHandle? {
        if (self.pid() == 1L) return null
        val init = ProcessHandle.of(1).getOrNull() ?: return null
        val command = init.info().command().getOrNull().orEmpty()
        return init.takeIf { command.endsWith("docker-init") || command.endsWith("tini") }
    }

    /** Linux only: state `Z` in /proc/<pid>/stat. Elsewhere nothing is treated as a zombie. */
    private fun ProcessHandle.isZombie(): Boolean = runCatching {
        // Format: "pid (name) S ..." — the name may contain spaces, so read the field after the last ')'
        File("/proc/${pid()}/stat").readText().substringAfterLast(')').trim().startsWith("Z")
    }.getOrDefault(false)

    private fun ProcessHandle.toDto(): ProcessDto {
        val info = info()
        return ProcessDto(
            pid = pid(),
            parentPid = parent().getOrNull()?.pid(),
            command = info.commandLine().getOrNull() ?: info.command().getOrNull() ?: "?",
            startedAt = info.startInstant().getOrNull()?.toEpochMilli(),
            cpuMillis = info.totalCpuDuration().getOrNull()?.toMillis(),
        )
    }
}
