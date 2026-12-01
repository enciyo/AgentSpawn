package org.enciyo.agentspawn.features.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.enciyo.agentspawn.api.AgentDto
import org.enciyo.agentspawn.api.AgentStatus
import org.enciyo.agentspawn.cli.FileCli
import org.enciyo.agentspawn.cli.Folders
import org.enciyo.agentspawn.features.github.GithubService
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/**
 * Removes a chat's worktree once its PR is older than [retention]. The chat itself stays;
 * a follow-up prompt recreates the worktree from the pushed branch.
 */
class WorktreeCleanup(
    private val scope: CoroutineScope,
    private val agentRepository: AgentRepository,
    private val githubService: GithubService,
    private val fileCli: FileCli,
    private val retention: Duration = 7.days,
    private val interval: Duration = 1.hours,
) {

    fun start() {
        scope.launch {
            while (isActive) {
                runCatching { cleanUp() }
                    .onFailure { println("[WorktreeCleanup] run failed: ${it.message}") }
                delay(interval)
            }
        }
    }

    suspend fun cleanUp() {
        val cutoff = System.currentTimeMillis() - retention.inWholeMilliseconds
        agentRepository.prOpenedBefore(cutoff)
            .filter { it.isRemovable() }
            .forEach { remove(it) }
    }

    private suspend fun AgentDto.isRemovable(): Boolean {
        if (isScratch || status.isActive || status == AgentStatus.AWAITING_APPROVAL) return false
        // The id becomes part of an `rm -rf` path, so only a plain chat id is accepted
        if (!id.matches(CHAT_ID_PATTERN)) return false
        if (!File(Folders.getProjectDir(id)).exists()) return false
        // Never drop work that wasn't pushed
        return githubService.hasChangelist(id).getOrNull() == false
    }

    private suspend fun remove(agent: AgentDto) {
        fileCli.delete(Folders.getProjectFolder(agent.id))
            .onLeft { println("[WorktreeCleanup] worktree not removed for ${agent.id}: ${it.message}") }
            .onRight { println("[WorktreeCleanup] removed worktree of ${agent.id}") }
        githubService.pruneWorktrees(agent.repository)
            .onLeft { println("[WorktreeCleanup] worktree not pruned for ${agent.id}: ${it.message}") }
    }

    private companion object {
        val CHAT_ID_PATTERN = Regex("[A-Za-z0-9-]+")
    }
}
