package org.enciyo.agentspawn.features.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.enciyo.agentspawn.api.AgentDto
import org.enciyo.agentspawn.api.AgentStatus
import org.enciyo.agentspawn.cli.FileCli
import org.enciyo.agentspawn.cli.Folders
import org.enciyo.agentspawn.features.auth.UserContextFactory
import org.enciyo.agentspawn.features.auth.UserRepository
import org.enciyo.agentspawn.features.github.GithubService
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/**
 * Removes a chat's worktree once its PR is older than [retention]. The chat itself stays;
 * a follow-up prompt recreates the worktree from the pushed branch.
 * Each chat is handled as its owner: the worktree is in the owner's home and only their account may touch it.
 */
class WorktreeCleanup(
    private val scope: CoroutineScope,
    private val agentRepository: AgentRepository,
    private val githubService: GithubService,
    private val fileCli: FileCli,
    private val users: UserRepository,
    private val contexts: UserContextFactory,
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
        agentRepository.prOpenedBefore(cutoff).forEach { agent ->
            // Gone owner: deleting the user normally removes their chats too (cascade)
            val owner = users.byId(agent.userId) ?: return@forEach
            withContext(contexts.of(owner)) {
                if (agent.isRemovable()) remove(agent)
            }
        }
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
