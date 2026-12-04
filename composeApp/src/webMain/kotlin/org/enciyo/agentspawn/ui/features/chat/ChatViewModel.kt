package org.enciyo.agentspawn.ui.features.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import arrow.core.Either
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.enciyo.agentspawn.api.*
import org.enciyo.agentspawn.data.AgentContentCache
import org.enciyo.agentspawn.data.Client
import org.enciyo.agentspawn.data.ListCache

class ChatViewModel(
    private val client: Client,
    private val listCache: ListCache,
    private val agentCache: AgentContentCache,
) : ViewModel() {

    private val _state = MutableStateFlow(ChatUiState())
    val state = _state.asStateFlow()

    private val _event = MutableSharedFlow<ChatEvent>()
    val event = _event.asSharedFlow()

    private val jobs = mutableMapOf<String, Job>()

    private val repoSearchFlow = MutableStateFlow("")
    private val branchSearchFlow = MutableStateFlow("")

    private val selectedAgentProvider: AgentProvider
        get() = state.value.drawer.selectedProvider.agentProvider ?: AgentProvider.Cursor

    init {
        loadInitialData()
        observeSearchQueries()
    }

    private fun loadInitialData() {
        loadModels(selectedAgentProvider)
        loadRepositories()
    }

    @OptIn(FlowPreview::class)
    private fun observeSearchQueries() {
        viewModelScope.launch {
            repoSearchFlow
                .debounce(SEARCH_DEBOUNCE_MS)
                .drop(1)
                .collectLatest { query -> loadRepositories(query, autoSelect = false) }
        }
        viewModelScope.launch {
            branchSearchFlow
                .debounce(SEARCH_DEBOUNCE_MS)
                .drop(1)
                .collectLatest { query -> loadBranches(query, autoSelect = false) }
        }
    }

    // endregion

    // region Data Loading

    /**
     * [preferred] is a chat's last model (stored lowercase). Without it the open chat's last model wins,
     * then the current pick: the startup request can land after a chat was opened and must not reset its model.
     */
    private fun loadModels(provider: AgentProvider, preferred: String = "") {
        // Only the latest provider's load may apply: an earlier one landing late would show its models
        relaunch(KEY_MODELS) {
            loadCached(
                key = ListCache.modelsKey(provider.name),
                fetch = { client.agentModels(provider) },
            ) { models ->
                val openChat = state.value.drawer.agents.find { it.id == state.value.drawer.selectedAgentId }
                updateInput {
                    copy(
                        models = models,
                        selectedModel = models.matching(preferred.ifBlank { openChat?.lastModel ?: selectedModel }),
                    )
                }
            }
        }
    }

    private fun loadRepositories(repo: String = "", autoSelect: Boolean = true) {
        relaunch(KEY_REPOS) {
            loadCached(
                key = ListCache.reposKey(repo),
                setLoading = { updateInput { copy(isRepoLoading = it) } },
                fetch = { client.searchRepo(repo) },
            ) { repos ->
                // An open chat owns its repo/branch; a repo that is still listed stays selected,
                // so the fresh copy of a cached list doesn't reset the user's pick
                val select = autoSelect && !isChatOpen() && state.value.input.selectedRepository !in repos
                updateInput {
                    copy(
                        isRepoLoading = false,
                        repositories = repos,
                        selectedRepository = if (select) repos.firstOrNull().orEmpty() else selectedRepository,
                        branches = if (select) emptyList() else branches,
                        searchBranch = if (select) "" else searchBranch,
                        selectedBranch = if (select) "" else selectedBranch,
                        targetBranch = if (select) "" else targetBranch
                    )
                }
                if (select) loadBranches()
            }
        }
    }

    private fun loadBranches(branch: String = "", autoSelect: Boolean = true) {
        relaunch(KEY_BRANCHES) {
            val repo = state.value.input.selectedRepository
            loadCached(
                key = ListCache.branchesKey(repo, branch),
                setLoading = { updateInput { copy(isBranchLoading = it) } },
                fetch = { client.searchBranch(branch, repo) },
            ) { list ->
                val auto = autoSelect && !isChatOpen()
                val select = auto && state.value.input.selectedBranch !in list
                updateInput {
                    copy(
                        isBranchLoading = false,
                        branches = list,
                        selectedBranch = if (select) list.firstOrNull().orEmpty() else selectedBranch,
                        // Repo+branch seçilince targetBranch boşsa auto-generate et
                        targetBranch = if (auto && targetBranch.isBlank() && list.isNotEmpty())
                            generateBranchName(text)
                        else targetBranch,
                    )
                }
            }
        }
    }

    /**
     * Stale-while-revalidate: shows the cached list at once (no loading state), then replaces it with the fresh one.
     * The loading flag only turns on when nothing is cached; a failed refresh keeps the cached list and stays silent.
     */
    private suspend fun loadCached(
        key: String,
        setLoading: (Boolean) -> Unit = {},
        fetch: suspend () -> Either<Throwable, List<String>>,
        apply: (List<String>) -> Unit,
    ) {
        val cached = listCache.get(key)
        if (cached != null) apply(cached) else setLoading(true)
        fetch()
            .onRight {
                listCache.put(key, it)
                if (it != cached) apply(it) else setLoading(false)
            }
            .onLeft {
                setLoading(false)
                if (cached == null) emitError(it)
            }
    }

    /** Observes the agent lifecycle events via SSE while the tab is visible; stream is cancelled while hidden. */
    fun onVisibilityChanged(isVisible: Boolean) {
        if (isVisible) observeLifecycle() else cancel(KEY_LIFECYCLE)
    }

    private fun observeLifecycle() {
        relaunch(KEY_LIFECYCLE) {
            updateDrawer { copy(isLoading = providerGroups.isEmpty() && agents.isEmpty()) }
            while (isActive) {
                // Events sent while disconnected are lost, so every (re)connect starts from a fresh list.
                // Login state stays cached (loggedInIds), so this doesn't re-run the CLI status checks.
                refreshProviderGroups()
                try {
                    client.streamLifecycleEvents()
                        .collect { event -> handleLifecycleEvent(event) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Reconnect below
                }
                // Also wait when the server closed the stream normally, so a closing server isn't hammered
                delay(RECONNECT_DELAY_MS)
            }
        }
    }

    private fun handleLifecycleEvent(event: AgentLifecycleEvent) {
        when (event) {
            is AgentLifecycleEvent.AgentCreated -> {
                val agent = event.agent
                val providerId = ProviderCatalog.byId(agent.provider)?.id
                    ?: agent.provider.ifBlank { AgentProvider.Cursor.name }
                updateDrawer {
                    val updated = providerGroups.map { group ->
                        if (!group.provider.id.equals(providerId, ignoreCase = true)) group
                        else group.copy(
                            isLoggedIn = true,
                            agents = listOf(agent) + group.agents.filterNot { it.id == agent.id },
                        )
                    }.let { groups ->
                        if (groups.any { it.provider.id.equals(providerId, ignoreCase = true) }) groups
                        else groups + ProviderGroup(
                            provider = ProviderCatalog.byId(providerId) ?: ProviderInfo(providerId, providerId, null),
                            isLoggedIn = true,
                            agents = listOf(agent),
                        )
                    }
                    copy(providerGroups = updated)
                }
            }
            is AgentLifecycleEvent.AgentDeleted -> removeAgentFromDrawer(event.id)
            is AgentLifecycleEvent.AgentStatusChanged -> {
                updateDrawer {
                    val updated = providerGroups.map { group ->
                        group.copy(
                            agents = group.agents.map { agent ->
                                if (agent.id == event.id) agent.copy(status = event.status) else agent
                            }
                        )
                    }
                    copy(providerGroups = updated)
                }
                if (state.value.drawer.selectedAgentId == event.id) {
                    updateMessage {
                        // A status change must not swap the chat for a loading state
                        copy(status = event.status)
                    }
                    if (event.status == AgentStatus.AWAITING_APPROVAL) {
                        loadDiff(event.id)
                    }
                }
            }
            is AgentLifecycleEvent.ProviderAuthChanged -> {
                loggedInIds = if (event.isLoggedIn) {
                    (loggedInIds ?: emptySet()) + event.provider
                } else {
                    (loggedInIds ?: emptySet()) - event.provider
                }
                updateDrawer {
                    val updated = providerGroups.map { group ->
                        if (group.provider.id.equals(event.provider, ignoreCase = true) ||
                            group.provider.agentProvider?.name.equals(event.provider, ignoreCase = true)
                        ) {
                            group.copy(isLoggedIn = event.isLoggedIn)
                        } else {
                            group
                        }
                    }
                    copy(providerGroups = updated)
                }
            }
        }
    }

    /**
     * Login status is checked once per session since each check starts a CLI process;
     * later rounds only fetch the agent list (from the DB).
     */
    private var loggedInIds: Set<String>? = null

    /**
     * Groups chats by provider using a single list.
     * Catalog providers that aren't wired up yet also come through as sections.
     */
    private suspend fun refreshProviderGroups() {
        val ids = loggedInIds ?: fetchLoggedInProviders().also { loggedInIds = it }
        listAgentsInto(ids)
    }

    private suspend fun fetchLoggedInProviders(): Set<String> {
        val wiredProviders = ProviderCatalog.all.mapNotNull { it.agentProvider }
        return coroutineScope {
            wiredProviders
                .map { provider ->
                    async {
                        val loggedIn = client.statusAgent(provider)
                            .getOrNull()
                            ?.output
                            .orEmpty()
                            .isNotBlank()
                        provider.name to loggedIn
                    }
                }
                .awaitAll()
                .filter { it.second }
                .map { it.first }
                .toSet()
        }
    }

    private suspend fun listAgentsInto(loggedInIds: Set<String>) {
        client.listAgents(selectedAgentProvider)
            .onRight { chats ->
                val groups = ProviderCatalog.all.map { info ->
                    val agentsForProvider = chats.filter {
                        it.provider.equals(info.id, ignoreCase = true)
                    }
                    val isLoggedIn = info.agentProvider?.name in loggedInIds ||
                        agentsForProvider.isNotEmpty()
                    ProviderGroup(
                        provider = info,
                        isLoggedIn = isLoggedIn && info.isWired,
                        agents = agentsForProvider,
                    )
                }
                val selectedStillValid = groups.any {
                    it.provider.id == state.value.drawer.selectedProviderId && it.isLoggedIn
                }
                updateDrawer {
                    copy(
                        providerGroups = groups,
                        isLoading = false,
                        errorMessage = null,
                        selectedProviderId = if (selectedStillValid) {
                            selectedProviderId
                        } else {
                            groups.firstOrNull { it.isLoggedIn }?.provider?.id
                                ?: AgentProvider.Cursor.name
                        },
                    )
                }
                openPendingChat(chats)
            }
            .onLeft {
                updateDrawer {
                    copy(
                        isLoading = false,
                        errorMessage = if (agents.isEmpty()) it.message else null,
                    )
                }
            }
    }

    /** Chat id from the URL (`#chat/<id>`); opened once the agent list has loaded. */
    private var pendingChatId: String? = null

    fun openChatFromUrl(chatId: String?) {
        if (chatId.isNullOrBlank() || chatId == state.value.drawer.selectedAgentId) return
        pendingChatId = chatId
        // The list may already be loaded (e.g. the chat screen was reused)
        openPendingChat(state.value.drawer.agents)
    }

    private fun openPendingChat(chats: List<AgentDto>) {
        val id = pendingChatId ?: return
        // Before the first load there is nothing to match yet; the load calls this again
        if (state.value.drawer.isLoading && chats.isEmpty()) return
        pendingChatId = null
        val agent = chats.find { it.id == id }
        if (agent != null) {
            onAgent(agent)
        } else {
            viewModelScope.launch { _event.emit(ChatEvent.ShowError("Chat not found: $id")) }
        }
    }

    /** Fetches history once; connects to the live stream if the agent is still running. */
    private fun loadAgent(id: String) {
        relaunch(KEY_AGENT) {
            val content = fetchAgent(id) ?: return@relaunch
            if (content.status.isActive) streamAgent(id)
            else if (content.status == AgentStatus.AWAITING_APPROVAL) loadDiff(id)
        }
    }

    /** Streams the run live after create/resume. */
    private fun startStream(id: String) {
        relaunch(KEY_AGENT) {
            streamAgent(id)
        }
    }

    /**
     * The run stream starts by replaying the full history via `session/load`. The replay is collected silently;
     * from [AgentStreamEvent.TurnStarted] on, the screen updates live, so existing messages aren't cleared and refilled.
     */
    private suspend fun streamAgent(id: String) {
        var transcript = ChatTranscript()
        var isLive = false
        client.streamAgent(id)
            .catch { emitError(it) }
            .collect { event ->
                when (event) {
                    is AgentStreamEvent.Update -> transcript = transcript.reduce(event.update)
                    is AgentStreamEvent.TurnStarted -> isLive = true
                    is AgentStreamEvent.Usage -> applyUsage(id, event.total)
                    is AgentStreamEvent.Error -> _event.emit(ChatEvent.ShowError(event.message))
                    is AgentStreamEvent.TurnEnded,
                    is AgentStreamEvent.Done -> Unit
                }
                if (!isLive) return@collect
                updateMessage {
                    copy(
                        messages = transcript.messages.reversed(),
                        status = (event as? AgentStreamEvent.Done)?.status ?: AgentStatus.RUNNING,
                        isLoading = false,
                    )
                }
            }
        // Run finished (or connection dropped): sync with the authoritative history and status
        fetchAgent(id)
    }

    /** [total] is absolute, so applying the same event twice (e.g. a stream replay) is harmless. */
    private fun applyUsage(id: String, total: AgentUsage) {
        updateDrawer {
            copy(providerGroups = providerGroups.map { group ->
                group.copy(agents = group.agents.map { if (it.id == id) it.copy(usage = total) else it })
            })
        }
        if (state.value.drawer.selectedAgentId == id) updateMessage { copy(usage = total) }
    }

    private suspend fun fetchAgent(id: String): AgentContentDto? =
        client.getAgent(id)
            .onRight {
                // A running chat comes without history (the stream carries it), so only a finished one is kept
                if (!it.status.isActive) agentCache.put(id, it)
                applyContent(it)
            }
            .onLeft {
                // A cached chat stays on screen, but the loading state ends and the failure is shown.
                // The status stays the chat's own: a failed fetch says nothing about the run.
                updateMessage { copy(errorMessage = it.message, isLoading = false) }
                emitError(it)
            }
            .getOrNull()

    private fun applyContent(content: AgentContentDto) {
        // A running agent's history comes from the stream; show loading until then
        if (content.status.isActive) {
            updateMessage { copy(status = content.status, isLoading = messages.isEmpty()) }
        } else {
            updateMessage {
                copy(messages = content.updates.toTranscript().messages.reversed(), status = content.status, isLoading = false)
            }
        }
        updateInput {
            val updated = copy(
                selectedRepository = content.repository,
                selectedBranch = content.branch,
                isScratch = content.repository.isBlank(),
                isEnabled = content.status.isActive.not()
            )
            if (isPending && content.status.isActive.not()) {
                updated.copy(isEnabled = true, text = "", isPending = false)
            } else {
                updated
            }
        }
    }

    fun onDeleteAgent(agent: AgentDto) {
        viewModelScope.launch {
            client.deleteAgent(agent.id)
                .onRight { removeAgentFromDrawer(agent.id) }
                .onLeft { emitError(it) }
        }
    }

    /** Drops the chat from the sidebar; if it was open, falls back to a new chat. */
    private fun removeAgentFromDrawer(id: String) {
        agentCache.remove(id)
        updateDrawer {
            copy(providerGroups = providerGroups.map { group -> group.copy(agents = group.agents.filterNot { it.id == id }) })
        }
        if (state.value.drawer.selectedAgentId == id) onNewAgent()
    }

    fun onAgent(agent: AgentDto) {
        // Already open: only bring the chat pane back (e.g. from Processes/Settings), don't reload it
        if (agent.id == state.value.drawer.selectedAgentId) {
            leaveSettingsIfOpen()
            _state.update { it.copy(mainPane = MainPane.Chat) }
            return
        }
        val previousProviderId = state.value.drawer.selectedProviderId
        leaveSettingsIfOpen()
        val providerId = ProviderCatalog.byId(agent.provider)?.id
            ?: agent.provider.ifBlank { AgentProvider.Cursor.name }
        _state.update {
            it.copy(
                drawer = it.drawer.copy(
                    selectedAgentId = agent.id,
                    selectedProviderId = providerId,
                ),
                input = it.input.copy(text = "", selectedModel = it.input.models.matching(agent.lastModel)),
                message = it.message.copy(status = agent.status, isLoading = true, messages = emptyList(), usage = agent.usage),
                mainPane = MainPane.Chat,
            )
        }
        if (providerId != previousProviderId) {
            ProviderCatalog.byId(providerId)?.agentProvider?.let { loadModels(it, preferred = agent.lastModel) }
        }
        cancel(KEY_REPOS)
        cancel(KEY_BRANCHES)
        // Show the last known history at once; loadAgent() refreshes it. A chat running now would be shown finished.
        agentCache.get(agent.id)?.takeIf { !agent.status.isActive }?.let(::applyContent)
        loadAgent(agent.id)
    }

    fun onSelectProvider(providerId: String) {
        val info = ProviderCatalog.byId(providerId) ?: return
        if (!info.isWired) {
            viewModelScope.launch {
                _event.emit(ChatEvent.ShowError("${info.displayName} is not connected yet."))
            }
            return
        }
        val group = state.value.drawer.providerGroups.find { it.provider.id == providerId }
        if (group != null && !group.isLoggedIn) {
            viewModelScope.launch {
                _event.emit(ChatEvent.ShowError("${info.displayName}: not logged in."))
            }
            return
        }
        val previous = state.value.drawer.selectedProviderId
        updateDrawer {
            copy(
                selectedProviderId = providerId,
                selectedAgentId = null,
            )
        }
        leaveSettingsIfOpen()
        _state.update { it.copy(mainPane = MainPane.Chat) }
        updateMessage { copy(messages = emptyList(), status = AgentStatus.COMPLETED, isLoading = false) }
        cancel(KEY_AGENT)
        if (providerId != previous) {
            updateInput {
                copy(
                    text = "",
                    isEnabled = true,
                    isPending = false,
                    models = emptyList(),
                    selectedModel = "",
                    searchModel = "",
                )
            }
            info.agentProvider?.let { loadModels(it) }
        } else {
            updateInput { copy(text = "", isEnabled = true, isPending = false) }
        }
    }

    fun onSelectProviderByDisplayName(displayName: String) {
        if (state.value.isChatStarted || isStatusLoading()) return
        val info = ProviderCatalog.all.find { it.displayName == displayName } ?: return
        onSelectProvider(info.id)
    }

    fun onHome() {
        viewModelScope.launch {
            _event.emit(ChatEvent.NavigateToHome)
        }
    }

    fun onProcesses() {
        leaveSettingsIfOpen()
        _state.update { it.copy(mainPane = MainPane.Processes) }
    }

    fun onCustomize() {
        leaveSettingsIfOpen()
        _state.update { it.copy(mainPane = MainPane.Customize) }
    }

    fun onSettings() {
        _state.update { it.copy(mainPane = MainPane.Settings) }
    }

    /**
     * Logins may change inside Settings, so the cached login set is dropped
     * and provider groups are re-fetched when the user leaves that pane.
     * The GitHub account may also change there, so repositories are reloaded.
     */
    private fun leaveSettingsIfOpen() {
        if (state.value.mainPane != MainPane.Settings) return
        loggedInIds = null
        relaunch(KEY_PROVIDER_GROUPS) { refreshProviderGroups() }
        // Refresh the list only; an open chat keeps its own repo/branch
        loadRepositories(autoSelect = !isChatOpen())
    }

    fun onGrouped(isGrouped: Boolean) {
        updateDrawer { copy(isGrouped = isGrouped) }
    }

    fun onOrder(order: ChatOrder) {
        updateDrawer { copy(order = order) }
    }

    fun onStatusFilter(filter: ChatStatusFilter) {
        updateDrawer { copy(statusFilter = filter) }
    }

    fun onNewAgent() {
        cancel(KEY_AGENT)
        leaveSettingsIfOpen()
        val drawer = state.value.drawer
        val input = state.value.input
        _state.update {
            it.copy(
                drawer = drawer.copy(selectedAgentId = null),
                message = MessageState(),
                input = InputState(
                    models = input.models,
                    selectedModel = input.selectedModel,
                    // Keep the list visible; loadRepositories() below refreshes it quietly
                    repositories = input.repositories,
                    isRepoLoading = false,
                ),
                mainPane = MainPane.Chat,
            )
        }
        loadRepositories()
    }

    fun onInputChange(text: String) {
        updateInput {
            // Kullanıcı targetBranch'ı elle düzenlemediyse (auto-generated prefix) → güncelle
            val autoGenerated = targetBranch.isBlank() ||
                targetBranch.startsWith("feature/") && targetBranch.contains("-ai-")
            if (autoGenerated && branches.isNotEmpty()) {
                copy(text = text, targetBranch = ChatViewModel.generateBranchName(text))
            } else {
                copy(text = text)
            }
        }
    }

    fun onSendMessage() {
        if (state.value.drawer.selectedAgentId != null) resume() else create()
    }

    fun onSelectModel(model: String) {
        if (isStatusLoading()) return
        updateInput { copy(selectedModel = model) }
    }

    fun onSearchModel(model: String) {
        if (isStatusLoading()) return
        updateInput { copy(searchModel = model) }
    }

    fun onSearchBranch(branch: String) {
        updateInput { copy(searchBranch = branch) }
        branchSearchFlow.value = branch
    }

    fun onSearchRepo(repo: String) {
        updateInput { copy(searchRepo = repo) }
        repoSearchFlow.value = repo
    }

    fun onSelectRepo(repo: String) {
        if (state.value.isChatStarted || isStatusLoading()) return
        updateInput { copy(selectedRepository = repo, isScratch = false) }
        loadBranches()
    }

    fun onToggleScratch() {
        if (state.value.isChatStarted || isStatusLoading()) return
        val input = state.value.input
        updateInput { copy(isScratch = !isScratch) }
        // Leaving scratch with nothing selected: fetch repositories to pick from
        if (input.isScratch && input.selectedRepository.isBlank()) loadRepositories()
    }

    fun onExpandRepo() {
        if (state.value.isChatStarted || isStatusLoading()) return
        if (state.value.input.repositories.isEmpty() && !state.value.input.isRepoLoading) {
            loadRepositories(autoSelect = false)
        }
    }

    fun onSelectBranch(branch: String) {
        if (state.value.isChatStarted || isStatusLoading()) return
        updateInput { copy(selectedBranch = branch) }
    }

    fun onExpandBranch() {
        if (state.value.isChatStarted || isStatusLoading()) return
        val input = state.value.input
        if (input.selectedRepository.isBlank()) return
        if (input.branches.isEmpty() && !input.isBranchLoading) {
            loadBranches(autoSelect = false)
        }
    }

    fun onChangeTargetBranch(targetBranch: String) {
        if (state.value.isChatStarted || isStatusLoading()) return
        updateInput { copy(targetBranch = targetBranch) }
    }

    private fun isChatOpen(): Boolean = state.value.drawer.selectedAgentId != null

    private fun isStatusLoading(): Boolean {
        val current = state.value
        return current.message.isLoading ||
            current.message.status.isActive ||
            current.input.isPending ||
            !current.input.isEnabled
    }

    // endregion

    // region Agent Operations

    fun onCancelAgent() {
        val agentId = state.value.drawer.selectedAgentId.orEmpty()
        if (agentId.isBlank()) return
        viewModelScope.launch {
            client.cancelAgent(agentId)
                .onLeft { emitError(it) }
        }
    }

    fun onToggleAutoCommit() {
        updateInput { copy(autoCommit = !autoCommit) }
    }

    fun onToggleDiffExpanded() {
        updateMessage { copy(isDiffExpanded = !isDiffExpanded) }
    }

    fun loadDiff(id: String = state.value.drawer.selectedAgentId.orEmpty()) {
        if (id.isBlank()) return
        viewModelScope.launch {
            updateMessage { copy(isDiffLoading = true) }
            client.getAgentDiff(id)
                .onRight { diffDto ->
                    updateMessage { copy(diff = diffDto.diff, isDiffLoading = false) }
                }
                .onLeft {
                    updateMessage { copy(isDiffLoading = false) }
                    emitError(it)
                }
        }
    }

    fun onApproveAgent() {
        val id = state.value.drawer.selectedAgentId.orEmpty()
        if (id.isBlank()) return
        viewModelScope.launch {
            updateMessage { copy(isApproving = true) }
            client.approveAgent(id)
                .onRight {
                    updateMessage { copy(isApproving = false, status = AgentStatus.RUNNING) }
                }
                .onLeft {
                    updateMessage { copy(isApproving = false) }
                    emitError(it)
                }
        }
    }

    private fun resume() {
        viewModelScope.launch {
            val input = state.value.input
            val isActive = state.value.message.status.isActive
            val agentId = state.value.drawer.selectedAgentId.orEmpty()

            validate(
                listOf(
                    isActive.not() to "Agent is running",
                    input.text.isNotEmpty() to "Please enter prompt",
                    agentId.isNotEmpty() to "Please select an agent",
                )
            ) ?: return@launch

            val req = ResumeAgentRequest(
                prompt = input.text,
                id = agentId,
                model = input.selectedModel.lowercase(),
                autoCommit = input.autoCommit,
            )
            postPendingMessage()
            client.resumeAgent(req).handleAgentResult()
        }
    }

    private fun create() {
        viewModelScope.launch {
            val input = state.value.input

            validate(
                listOf(
                    input.text.isNotEmpty() to "Please enter prompt",
                    (input.isScratch || input.selectedRepository.isNotEmpty()) to "Please select repository",
                    (input.isScratch || input.selectedBranch.isNotEmpty()) to "Please enter ref",
                )
            ) ?: return@launch

            val provider = state.value.drawer.selectedProvider
            val apiProvider = provider.agentProvider
            if (apiProvider == null) {
                _event.emit(ChatEvent.ShowError("${provider.displayName} is not connected yet."))
                return@launch
            }

            // targetBranch boşsa kullanıcı hiç dokunmamış → auto-generate
            val branchName = input.targetBranch.ifBlank { generateBranchName(input.text) }

            // Scratch sends no repository; the server then skips clone, checkout and PR
            val req = CreateAgentRequest(
                prompt = input.text,
                repository = if (input.isScratch) "" else input.selectedRepository,
                ref = if (input.isScratch) "" else input.selectedBranch,
                branchName = if (input.isScratch) "" else branchName,
                provider = apiProvider.name,
                model = input.selectedModel.lowercase(),
                autoCommit = input.autoCommit,
            )
            postPendingMessage()
            client.createAgent(req).handleAgentResult()
        }
    }

    /** Shows the sent prompt in the chat right away; the stream replaces it with the real transcript once live. */
    private fun postPendingMessage() {
        val prompt = state.value.input.text
        updateMessage {
            // messages are newest-first
            copy(
                status = AgentStatus.PENDING,
                messages = listOf(AgentMessageDto(Role.USER, listOf(ContentPart.UserQuery(prompt)))) + messages,
            )
        }
        updateInput { copy(text = "", isEnabled = false, isPending = true) }
    }

    private suspend fun Either<Throwable, AgentDto>.handleAgentResult() {
        onRight { agent ->
            val providerId = ProviderCatalog.byId(agent.provider)?.id
                ?: agent.provider.ifBlank { AgentProvider.Cursor.name }
            updateDrawer {
                val updatedGroups = providerGroups.map { group ->
                    if (!group.provider.id.equals(providerId, ignoreCase = true)) group
                    else group.copy(
                        isLoggedIn = true,
                        agents = listOf(agent) + group.agents.filterNot { it.id == agent.id },
                    )
                }.let { groups ->
                    if (groups.any { it.provider.id.equals(providerId, ignoreCase = true) }) groups
                    else groups + ProviderGroup(
                        provider = ProviderCatalog.byId(providerId)
                            ?: ProviderInfo(providerId, providerId, null),
                        isLoggedIn = true,
                        agents = listOf(agent),
                    )
                }
                copy(
                    selectedAgentId = agent.id,
                    selectedProviderId = providerId,
                    providerGroups = updatedGroups,
                )
            }
            startStream(agent.id)
        }
        onLeft {
            // postPendingMessage() kilitlemişti (PENDING + input disabled); hata olursa serbest bırak,
            // yoksa repo/branch alanları kalıcı olarak kapalı kalır.
            // Take the optimistic prompt back out of the chat and return it to the input
            val pending = (state.value.message.messages.firstOrNull()?.parts?.singleOrNull() as? ContentPart.UserQuery)?.query
            updateMessage {
                copy(
                    status = AgentStatus.COMPLETED,
                    isLoading = false,
                    messages = if (pending != null) messages.drop(1) else messages,
                )
            }
            updateInput { copy(text = pending ?: text, isEnabled = true, isPending = false) }
            emitError(it)
        }
    }

    // endregion

    // region Helpers

    private suspend fun validate(rules: List<Pair<Boolean, String>>): Unit? {
        val failed = rules.firstOrNull { !it.first }
        if (failed != null) {
            _event.emit(ChatEvent.ShowError(failed.second))
            return null
        }
        return Unit
    }

    private suspend fun emitError(throwable: Throwable) {
        _event.emit(ChatEvent.ShowError(throwable.message.orEmpty()))
    }

    private fun relaunch(key: String, block: suspend CoroutineScope.() -> Unit) {
        jobs[key]?.cancel()
        jobs[key] = viewModelScope.launch(block = block)
    }

    private fun cancel(key: String) {
        jobs[key]?.cancel()
        jobs.remove(key)
    }

    private inline fun updateDrawer(block: DrawerState.() -> DrawerState) {
        _state.update { it.copy(drawer = it.drawer.block()) }
    }

    private inline fun updateMessage(block: MessageState.() -> MessageState) {
        _state.update { it.copy(message = it.message.block()) }
    }

    private inline fun updateInput(block: InputState.() -> InputState) {
        _state.update { it.copy(input = it.input.block()) }
    }

    // endregion

    companion object {
        private const val KEY_MODELS = "models"
        private const val KEY_REPOS = "repos"
        private const val KEY_BRANCHES = "branches"
        private const val KEY_LIFECYCLE = "lifecycle"
        private const val KEY_AGENT = "agent"
        private const val KEY_PROVIDER_GROUPS = "provider_groups"
        private const val RECONNECT_DELAY_MS = 5_000L
        private const val SEARCH_DEBOUNCE_MS = 400L

        /**
         * Prompttan okunabilir bir branch adı üretir.
         * Pattern: feature/{slug}-ai-{NNN}
         * Örnek: feature/add-login-ai-042
         */
        fun generateBranchName(prompt: String): String {
            val slug = prompt
                .lowercase()
                .replace(Regex("[^a-z0-9\\s-]"), "")   // özel karakterleri temizle
                .trim()
                .split(Regex("\\s+"))
                .filter { it.isNotBlank() }
                .take(3)                                 // ilk 3 kelime
                .joinToString("-")
                .take(30)                               // max 30 karakter
                .trimEnd('-')
                .ifBlank { "task" }
            val counter = (kotlin.time.Clock.System.now().toEpochMilliseconds() % 1000).toString().padStart(3, '0')
            return "feature/$slug-ai-$counter"
        }
    }
}

/** Requests send the model lowercased, so a chat's stored model is matched back case-insensitively. */
private fun List<String>.matching(model: String): String =
    firstOrNull { it.equals(model, ignoreCase = true) } ?: firstOrNull().orEmpty()
