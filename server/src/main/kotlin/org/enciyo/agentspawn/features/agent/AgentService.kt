package org.enciyo.agentspawn.features.agent

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.time.TimeMark
import arrow.core.Either
import arrow.core.getOrElse
import arrow.core.raise.either
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.TtlCache
import org.enciyo.agentspawn.api.AgentContentDto
import org.enciyo.agentspawn.api.AgentDiffDto
import org.enciyo.agentspawn.api.AgentDto
import org.enciyo.agentspawn.api.AgentLifecycleEvent
import org.enciyo.agentspawn.api.AgentProvider
import org.enciyo.agentspawn.api.AgentStatus
import org.enciyo.agentspawn.api.AgentStreamEvent
import org.enciyo.agentspawn.api.ApproveAgentRequest
import org.enciyo.agentspawn.api.CreateAgentRequest
import org.enciyo.agentspawn.api.ResumeAgentRequest
import org.enciyo.agentspawn.api.ShellResult
import org.enciyo.agentspawn.api.acp.SessionUpdate
import org.enciyo.agentspawn.cli.FileCli
import org.enciyo.agentspawn.cli.Folders
import org.enciyo.agentspawn.cli.Prompt
import org.enciyo.agentspawn.cli.agent.AgentCli
import org.enciyo.agentspawn.cli.agent.AgentProviderFactory
import org.enciyo.agentspawn.cli.agent.provide
import org.enciyo.agentspawn.features.agent.model.Agent
import org.enciyo.agentspawn.features.auth.UserContext
import org.enciyo.agentspawn.features.auth.currentUser
import org.enciyo.agentspawn.features.github.GithubService
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes


class AgentService(
    providerFactory: AgentProviderFactory,
    scope: CoroutineScope,
    private val agentRepository: AgentRepository,
    private val githubService: GithubService,
    private val streamHub: AgentStreamHub,
    private val fileCli: FileCli,
) : AgentProviderFactory by providerFactory, CoroutineScope by scope {

    // Each one starts a CLI/ACP process; cached for a while since the frontend asks often.
    // Every user has its own CLI accounts and files, so all caches are keyed "<userId>:<key>" (see userKey).
    private val statusCache = TtlCache<String, ShellResult>(10.minutes)

    // "Not logged in" is cached separately and shorter: each status check starts a CLI process
    private val notLoggedInUntil = ConcurrentHashMap<String, TimeMark>()

    // After a login starts, the UI polls status every 2 s; those polls must reach the CLI
    private val loginPollingUntil = ConcurrentHashMap<String, TimeMark>()
    private val modelsCache = TtlCache<String, List<String>>(30.minutes)
    private val historyCache = TtlCache<String, List<SessionUpdate>>(1.hours)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    /**
     * Deletes the Cursor sessions and their chats. Chats are never removed just because their session
     * files are missing: a container rebuild used to wipe those files and silently delete every chat on startup.
     */
    suspend fun clear() {
        val user = currentUser()
        launch(user) {
            AgentProvider.Cursor.name.provide().clear()
            val cursorChats = agentRepository.allAgents(user.userId)
                .filter { it.provider == AgentProvider.Cursor.name && !it.status.isActive }
            if (cursorChats.isNotEmpty()) agentRepository.removeAgens(cursorChats.map { it.id }, user.userId)
        }
    }

    suspend fun chats() = either {
        val userId = currentUser().userId
        runCatching {
            agentRepository.allAgents(userId)
        }.getOrElse {
            raise(AppError.Internal(""))
        }
    }

    /** Chat [id] of the current user. Another user's chat is [AppError.NotFound] too, so its existence is not revealed. */
    suspend fun ownAgent(id: String): Either<AppError, AgentDto> = either {
        agentRepository.agentById(id, currentUser().userId) ?: raise(AppError.NotFound("Agent not found: $id"))
    }

    /**
     * Returns empty history while the agent is running; the run's stream already carries it via the `session/load` replay.
     * Fails with [AppError.Internal] when the history of a finished chat cannot be read (e.g. its workspace is gone).
     */
    suspend fun agentById(id: String): Either<AppError, AgentContentDto> = either {
        val agent = ownAgent(id).bind()
        val updates = when {
            agent.status.isActive -> emptyList()
            else -> streamHub.lastRun(id)
                // No workspace, no history to load: WorktreeCleanup removed it, or provisioning failed before it existed
                ?: if (!File(projectDir(id)).exists()) emptyList()
                else historyCache.getOrLoad(userKey(id)) { acp { agent.provider.provide().acp.history(projectDir(id), agent.sessionKey) } }
                    .onLeft { println("[ACP] history unavailable for $id: ${it.message}") }
                    // An empty list here would look like an empty chat and overwrite the client's cached history
                    .mapLeft { AppError.Internal("Chat history could not be loaded") }
                    .bind()
        }
        AgentContentDto(
            chatId = agent.id,
            updates = updates,
            status = agent.status,
            repository = agent.repository,
            branch = agent.branchName
        )
    }

    suspend fun create(request: CreateAgentRequest): Either<AppError, AgentDto> = either {
        val user = currentUser()
        val agent = Agent(
            // Scratch chats have no branch; name them after the prompt (column is varchar(50))
            name = request.branchName.ifBlank { request.prompt.trim().take(50) },
            chatId = UUID.randomUUID().toString(),
            text = request.prompt.trim(),
            repository = request.repository,
            ref = request.ref,
            branchName = request.branchName,
            provider = request.provider,
            status = AgentStatus.PENDING,
            lastModel = request.model,
            userId = user.userId,
        )
        val saved = agentRepository.addAgent(agent)
        streamHub.emitLifecycle(user.userId, AgentLifecycleEvent.AgentCreated(saved))
        launchRun(saved.id, user) {
            provision(saved.id, request)
        }
        saved
    }

    private suspend fun provision(chatId: String, request: CreateAgentRequest) = either {
        val isScratch = request.repository.isBlank()
        if (isScratch) githubService.initScratch(id = chatId).bind()
        else githubService.createWorktree(id = chatId, repoUrl = request.repository).bind()
        val provider = request.provider.provide()
        val hasChanges = executeAgentCoding(
            provider = provider,
            chatId = chatId,
            sessionId = null,
            prompt = request.prompt,
            branchName = request.branchName,
            ref = request.ref,
            model = request.model,
            isScratch = isScratch,
        ).bind()
        // Scratch work stays local: nothing to push or open a PR for
        if (!hasChanges || isScratch) return@either AgentStatus.COMPLETED
        if (!request.autoCommit) {
            return@either AgentStatus.AWAITING_APPROVAL
        }
        commitPushAndCreatePr(
            provider = provider,
            writtenBy = request.provider,
            model = request.model,
            chatId = chatId,
            repository = request.repository,
            branchName = request.branchName,
            ref = request.ref,
        ).bind()
        AgentStatus.COMPLETED
    }

    private suspend fun executeAgentCoding(
        provider: AgentCli,
        chatId: String,
        sessionId: String?,
        prompt: String,
        branchName: String,
        ref: String,
        model: String,
        isScratch: Boolean,
    ) = either {
        if (!isScratch) githubService.checkout(id = chatId, branch = branchName, ref = ref).bind()
        runAgent(provider, chatId, sessionId, prompt, model).bind()
        githubService.hasChangelist(chatId).bind()
    }

    private suspend fun commitPushAndCreatePr(
        provider: AgentCli,
        /** Provider and model named in the PR body's attribution note. */
        writtenBy: String,
        model: String,
        chatId: String,
        repository: String,
        branchName: String,
        ref: String,
        customCommitMessage: String? = null,
        customPrTitle: String? = null,
        customPrBody: String? = null,
    ) = either {
        val custom = ChangeTexts(
            commitMessage = customCommitMessage.orEmpty(),
            prTitle = customPrTitle.orEmpty(),
            prBody = customPrBody.orEmpty(),
        )
        // Generated before the push, while the changes are still uncommitted and visible to the agent
        val generated = if (custom.isComplete) custom else generateChangeTexts(provider, chatId).bind()
        val commitMessage = custom.commitMessage.ifBlank { generated.commitMessage }
        val prTitle = custom.prTitle.ifBlank { generated.prTitle }
        val prBody = withPrAttribution(custom.prBody.ifBlank { generated.prBody }, writtenBy, model)
        githubService.push(id = chatId, message = commitMessage, branch = branchName).bind()
        val pr = githubService.createPullRequest(
            repoUrl = repository,
            title = prTitle,
            body = prBody,
            head = branchName,
            base = ref,
        ).bind()
        // A follow-up push updates the open PR; gh then reports it already exists, which still counts
        if (pr.exitCode == 0 || pr.error.contains("already exists")) {
            agentRepository.updatePrOpenedAt(chatId, currentUser().userId, System.currentTimeMillis())
        }
        pr
    }

    /** One agent call for all three texts; falls back to one call per text when the answer isn't valid JSON. */
    private suspend fun generateChangeTexts(provider: AgentCli, chatId: String) = either {
        val answer = acp { provider.acp.ask(projectDir(chatId), Prompt.generateChangeTextsPrompt, ONE_OFF_MODEL) }.bind()
        ChangeTexts.parse(answer)?.takeIf { it.isComplete }?.let { return@either it }
        println("[Agent] change texts were not valid JSON for $chatId, asking one by one")
        suspend fun ask(prompt: String) = acp { provider.acp.ask(projectDir(chatId), prompt, ONE_OFF_MODEL) }.bind()
        ChangeTexts(
            commitMessage = ask(Prompt.generateCommitMessagePrompt),
            prTitle = ask(Prompt.generatePullRequestTitlePrompt),
            prBody = ask(Prompt.generatePullRequestBodyPrompt),
        )
    }

    suspend fun resume(request: ResumeAgentRequest) = either {
        val agent = ownAgent(request.id).bind()
        if (agent.status.isActive) raise(AppError.Conflict("Agent is already running: ${request.id}"))
        val provider = agent.provider.provide()
        val model = request.model.ifEmpty { agent.lastModel }
        // The chat reopens with the model it last ran on
        if (model != agent.lastModel) agentRepository.updateLastModel(agent.id, agent.userId, model)
        launchRun(agent.id, currentUser()) {
            // WorktreeCleanup removes the worktree 7 days after the PR; reopen it for the follow-up
            if (!agent.isScratch && !File(projectDir(agent.id)).exists()) {
                githubService.createWorktree(id = agent.id, repoUrl = agent.repository).bind()
            }
            val hasChanges = executeAgentCoding(
                provider = provider,
                chatId = agent.id,
                sessionId = agent.sessionKey,
                prompt = request.prompt,
                branchName = agent.branchName,
                ref = agent.ref,
                model = model,
                isScratch = agent.isScratch,
            ).bind()
            if (!hasChanges || agent.isScratch) return@launchRun Either.Right(AgentStatus.COMPLETED)
            if (!request.autoCommit) {
                return@launchRun Either.Right(AgentStatus.AWAITING_APPROVAL)
            }
            commitPushAndCreatePr(
                provider = provider,
                writtenBy = agent.provider,
                model = model,
                chatId = agent.id,
                repository = agent.repository,
                branchName = agent.branchName,
                ref = agent.ref,
            ).bind()
            Either.Right(AgentStatus.COMPLETED)
        }
        agent.copy(status = AgentStatus.RUNNING, lastModel = model)
    }

    suspend fun diff(chatId: String): Either<AppError, AgentDiffDto> = either {
        ownAgent(chatId).bind()
        // An empty diff means no changes; this skips a separate `git status` run
        val diffOutput = githubService.diff(chatId).bind()
        AgentDiffDto(
            id = chatId,
            diff = diffOutput,
            hasChanges = diffOutput.isNotBlank(),
        )
    }

    suspend fun approve(chatId: String, request: ApproveAgentRequest): Either<AppError, AgentDto> = either {
        val agent = ownAgent(chatId).bind()
        if (agent.isScratch) raise(AppError.Conflict("Scratch agent has no repository to push: $chatId"))
        if (agent.status != AgentStatus.AWAITING_APPROVAL) {
            raise(AppError.Conflict("Agent is not awaiting approval: $chatId (current status: ${agent.status})"))
        }
        val provider = agent.provider.provide()
        launchRun(agent.id, currentUser()) {
            commitPushAndCreatePr(
                provider = provider,
                // The model of the run that made the changes awaiting approval
                writtenBy = agent.provider,
                model = agent.lastModel,
                chatId = agent.id,
                repository = agent.repository,
                branchName = agent.branchName,
                ref = agent.ref,
                customCommitMessage = request.commitMessage,
                customPrTitle = request.prTitle,
                customPrBody = request.prBody,
            ).bind()
            Either.Right(AgentStatus.COMPLETED)
        }
        agent.copy(status = AgentStatus.RUNNING)
    }

    /** Emits the active run's events if there is one, otherwise only the latest status. */
    suspend fun stream(id: String): Either<AppError, Flow<AgentStreamEvent>> = either {
        // The hub is keyed by chat id only, so it is reached after the ownership check
        val agent = ownAgent(id).bind()
        streamHub.subscribe(id) ?: flowOf(AgentStreamEvent.Done(agent.status))
    }

    /** Removes the chat and its local workspace. A running chat must be stopped first. */
    suspend fun delete(id: String): Either<AppError, Unit> = either {
        val agent = ownAgent(id).bind()
        if (agent.status.isActive) raise(AppError.Conflict("Stop the agent before deleting it: $id"))
        agentRepository.removeAgens(listOf(agent.id), agent.userId)
        historyCache.invalidate(userKey(agent.id))
        // The id becomes part of an `rm -rf` path, so only a plain chat id is accepted
        if (agent.id.matches(CHAT_ID_PATTERN)) {
            fileCli.delete(Folders.getProjectFolder(agent.id))
                .onLeft { println("[Agent] workspace not removed for ${agent.id}: ${it.message}") }
        }
        if (!agent.isScratch) {
            githubService.pruneWorktrees(agent.repository)
                .onLeft { println("[Agent] worktree not pruned for ${agent.id}: ${it.message}") }
        }
        streamHub.emitLifecycle(agent.userId, AgentLifecycleEvent.AgentDeleted(agent.id))
    }

    suspend fun cancel(id: String): Either<AppError, Unit> = either {
        val agent = ownAgent(id).bind()
        if (!agent.status.isActive) return@either
        val job = activeJobs.remove(id)
        if (job != null && job.isActive) {
            job.cancel(CancellationException("Cancelled by user"))
        } else {
            agentRepository.updateStatus(id, agent.userId, AgentStatus.CANCELLED)
            streamHub.finish(id, AgentStatus.CANCELLED)
            streamHub.emitLifecycle(agent.userId, AgentLifecycleEvent.AgentStatusChanged(id, AgentStatus.CANCELLED))
        }
    }

    /**
     * Starts the run in the background for [user] and publishes its events to [streamHub].
     * The run carries [user] in its context, so its processes and paths are the user's although the request is gone.
     * The hub is opened before the request returns so the client can connect to the stream right after.
     */
    private fun launchRun(chatId: String, user: UserContext, block: suspend () -> Either<AppError, *>) {
        historyCache.invalidate(user.key(chatId))
        streamHub.start(chatId)
        val job = launch(user) {
            var status = AgentStatus.FAILED
            try {
                agentRepository.updateStatus(chatId, user.userId, AgentStatus.RUNNING)
                streamHub.emitLifecycle(user.userId, AgentLifecycleEvent.AgentStatusChanged(chatId, AgentStatus.RUNNING))
                block()
                    .onLeft { streamHub.emit(chatId, AgentStreamEvent.Error(it.message)) }
                    .onRight { result ->
                        status = if (result == AgentStatus.AWAITING_APPROVAL) AgentStatus.AWAITING_APPROVAL else AgentStatus.COMPLETED
                    }
            } catch (e: CancellationException) {
                status = AgentStatus.CANCELLED
                streamHub.emit(chatId, AgentStreamEvent.Error("Run was cancelled by user"))
                throw e
            } finally {
                activeJobs.remove(chatId)
                agentRepository.updateStatus(chatId, user.userId, status)
                streamHub.finish(chatId, status)
                streamHub.emitLifecycle(user.userId, AgentLifecycleEvent.AgentStatusChanged(chatId, status))
            }
        }
        activeJobs[chatId] = job
    }

    private suspend fun runAgent(
        provider: AgentCli,
        chatId: String,
        sessionId: String?,
        prompt: String,
        model: String,
    ): Either<AppError, Unit> = either {
        val userId = currentUser().userId
        var failure: String? = null
        provider.acp.prompt(
            cwd = projectDir(chatId),
            sessionId = sessionId,
            prompt = prompt,
            model = model,
            onSession = { if (it != sessionId) agentRepository.updateSessionId(chatId, userId, it) },
            onUsage = { turn ->
                // Bookkeeping only: a failed write (e.g. the chat was deleted meanwhile) must not fail a finished turn
                runCatching { agentRepository.addUsage(chatId, userId, turn) }
                    .onSuccess { streamHub.emit(chatId, AgentStreamEvent.Usage(it)) }
                    .onFailure { println("[Usage] not saved for $chatId: ${it.message}") }
            },
        )
            .catch { failure = it.message ?: "Agent failed" }
            .collect { event ->
                streamHub.emit(chatId, event)
                if (event is AgentStreamEvent.TurnEnded && event.stopReason == "refusal") failure = "Agent refused the prompt"
            }
        failure?.let { raise(AppError.Internal(it)) }
    }

    suspend fun logout(provider: String) = provider.provide().logout()
        .also { invalidateStatus(provider) }
        .onRight { emitToCurrentUser(AgentLifecycleEvent.ProviderAuthChanged(provider, false)) }

    /**
     * Logged in is cached for ten minutes, "not logged in" for [NOT_LOGGED_IN_TTL].
     * While a login is in progress every poll asks the CLI, so the finished login shows up at once.
     */
    suspend fun status(provider: String): Either<AppError, ShellResult> {
        val key = userKey(provider)
        val isLoginPolling = loginPollingUntil[key]?.hasNotPassedNow() == true
        if (!isLoginPolling && notLoggedInUntil[key]?.hasNotPassedNow() == true) {
            return Either.Left(AppError.Unauthorized("Not logged in"))
        }
        return statusCache.getOrLoad(key) {
            either {
                val status = provider.provide().status().bind()
                val delimiter = "Logged in as "
                if (!status.output.contains(delimiter)) {
                    if (!isLoginPolling) notLoggedInUntil[key] = TimeSource.Monotonic.markNow() + NOT_LOGGED_IN_TTL
                    raise(AppError.Unauthorized("Not logged in"))
                }
                loginPollingUntil.remove(key)
                status.copy(
                    output = status.output.substringAfter("Logged in as ").substringBefore("\n")
                )
            }
        }
    }

    private suspend fun invalidateStatus(provider: String) {
        val key = userKey(provider)
        statusCache.invalidate(key)
        notLoggedInUntil.remove(key)
    }

    // A login can return while it still waits for the browser (exitCode == null); only a finished one changes auth
    suspend fun login(provider: String) = provider.provide().login()
        .also {
            invalidateStatus(provider)
            loginPollingUntil[userKey(provider)] = TimeSource.Monotonic.markNow() + LOGIN_POLLING_WINDOW
        }
        .onRight { if (it.exitCode == 0) emitToCurrentUser(AgentLifecycleEvent.ProviderAuthChanged(provider, true)) }

    suspend fun submitLoginCode(provider: String, code: String) = provider.provide().submitLoginCode(code)
        .also { invalidateStatus(provider) }
        .onRight { emitToCurrentUser(AgentLifecycleEvent.ProviderAuthChanged(provider, true)) }

    /** Lifecycle events of the current user's chats and provider logins. */
    suspend fun lifecycleEvents(): Flow<AgentLifecycleEvent> = streamHub.subscribeLifecycle(currentUser().userId)

    // In Cursor every call leaves an empty session under ~/.cursor/acp-sessions; the cache limits that too
    suspend fun models(provider: String) =
        modelsCache.getOrLoad(userKey(provider)) { acp { provider.provide().acp.models(Folders.home()) } }

    private suspend fun projectDir(chatId: String) = Folders.getProjectDir(chatId)

    /** For events about the user rather than one chat, e.g. a provider login that changed. */
    private suspend fun emitToCurrentUser(event: AgentLifecycleEvent) = streamHub.emitLifecycle(currentUser().userId, event)

    /** Cache key of the current user. Example: user 3, "claude" → "3:claude". */
    private suspend fun userKey(key: String) = currentUser().key(key)

    private fun UserContext.key(key: String) = "$userId:$key"

    private suspend fun <T> acp(block: suspend () -> T): Either<AppError, T> =
        Either.catch { block() }.mapLeft { AppError.Internal(it.message ?: "ACP request failed") }

    private companion object {
        // One-off questions such as commit messages / PR text; if the agent can't match the model it uses its own default
        const val ONE_OFF_MODEL = "auto"
        val NOT_LOGGED_IN_TTL = 30.seconds
        // Longer than the UI's login poll (2 s × 45 = 90 s)
        val LOGIN_POLLING_WINDOW = 2.minutes
        val CHAT_ID_PATTERN = Regex("[A-Za-z0-9-]+")
    }
}

/** For pre-ACP agents the session id was the same as the chat id (`claude --session-id`, `agent --resume`). */
private val AgentDto.sessionKey: String
    get() = sessionId ?: id
