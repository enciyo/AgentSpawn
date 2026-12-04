package org.enciyo.agentspawn.ui.features.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import arrow.core.Either
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.enciyo.agentspawn.api.AgentProvider
import org.enciyo.agentspawn.data.Client
import kotlin.time.Duration.Companion.milliseconds

data class AccountsUiState(
    val providerStates: Map<AgentProvider, ProviderState> = AgentProvider.entries.associateWith { ProviderState() },
    val errorMessage: String? = null,
    val githubState: GithubState = GithubState(),
) {
    val isLoading: Boolean get() = providerStates.values.any { it.isLoading }
    val isLoggedIn: Boolean get() = providerStates.values.any { it.isLoggedIn }
    val isGithubConnected: Boolean get() = githubState.connected

    fun provider(provider: AgentProvider): ProviderState = providerStates[provider] ?: ProviderState()
}

data class ProviderState(
    val isLoading: Boolean = true,
    val loggedMail: String? = null,
    /** Set while a CLI login waits for browser auth (e.g. Docker, where the CLI can't open a browser). */
    val loginUrl: String? = null,
    /** True when the login page shows a code that must be pasted back (Claude without a local browser). */
    val acceptsLoginCode: Boolean = false,
) {
    val isLoggedIn: Boolean get() = !loggedMail.isNullOrEmpty()
}

data class GithubState(
    val apiKey: String = "",
    val code: String = "",
    val redirect: String = "",
    val isLoading: Boolean = false,
    val connected: Boolean = false,
)

private val LOGIN_URL_REGEX = Regex("""https://\S+""")
private val PROVIDERS_WITH_LOGIN_CODE = setOf(AgentProvider.Claude)

sealed interface AccountsEvent {
    data class OpenLoginUrl(val url: String) : AccountsEvent
    data object NavigateToChat : AccountsEvent
}

class AccountsViewModel(
    private val client: Client,
) : ViewModel() {

    private val _state = MutableStateFlow(AccountsUiState())
    val state: StateFlow<AccountsUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<AccountsEvent>()
    val events: SharedFlow<AccountsEvent> = _events.asSharedFlow()

    private var githubPollJob: Job? = null
    private val agentPollJobs = mutableMapOf<AgentProvider, Job>()

    init {
        AgentProvider.entries.forEach(::fetchStatus)
        fetchGithubToken()
    }

    fun onProviderToggle(provider: AgentProvider) {
        val providerState = state.value.provider(provider)
        // Opened from the click so the browser doesn't block it as a popup
        val loginUrl = providerState.loginUrl
        when {
            loginUrl != null -> viewModelScope.launch { _events.emit(AccountsEvent.OpenLoginUrl(loginUrl)) }
            providerState.isLoggedIn -> logoutAgent(provider)
            else -> loginAgent(provider)
        }
    }

    private fun fetchStatus(provider: AgentProvider) {
        execute(
            call = { client.statusAgent(provider) },
            onSuccess = { result ->
                updateProvider(provider) { copy(loggedMail = result.output, isLoading = false, loginUrl = null, acceptsLoginCode = false) }
            },
            // Not being logged in isn't an error; it's just shown as not connected
            onError = { updateProvider(provider) { copy(loggedMail = null, isLoading = false, loginUrl = null, acceptsLoginCode = false) } },
        )
    }

    private fun loginAgent(provider: AgentProvider) {
        updateProvider(provider) { copy(isLoading = true) }
        _state.update { it.copy(errorMessage = null) }
        execute(
            call = { client.loginAgent(provider) },
            onSuccess = { result ->
                // If the CLI printed a login URL, the user must open it; the poll below catches the finished login
                val loginUrl = LOGIN_URL_REGEX.find(result.output)?.value
                if (loginUrl != null) {
                    updateProvider(provider) {
                        copy(
                            loginUrl = loginUrl,
                            acceptsLoginCode = provider in PROVIDERS_WITH_LOGIN_CODE,
                            isLoading = false,
                        )
                    }
                }
                agentPollJobs[provider]?.cancel()
                pollUntil(timeoutMessage = "${provider.name} login timed out.") {
                    client.statusAgent(provider).getOrNull()?.output.orEmpty().isNotEmpty()
                }
                    .also { agentPollJobs[provider] = it }
                    .invokeOnCompletion { fetchStatus(provider) }
            },
            onError = { e ->
                updateProvider(provider) { copy(isLoading = false) }
                _state.update { it.copy(errorMessage = e.message) }
            },
        )
    }

    fun onSubmitLoginCode(provider: AgentProvider, code: String) {
        if (code.isBlank()) return
        updateProvider(provider) { copy(isLoading = true) }
        _state.update { it.copy(errorMessage = null) }
        execute(
            call = { client.submitLoginCode(provider, code) },
            onSuccess = {
                agentPollJobs.remove(provider)?.cancel()
                fetchStatus(provider)
            },
            onError = { e ->
                updateProvider(provider) { copy(isLoading = false) }
                _state.update { it.copy(errorMessage = e.message) }
            },
        )
    }

    private fun logoutAgent(provider: AgentProvider) {
        execute(
            call = { client.logoutAgent(provider) },
            onSuccess = {
                updateProvider(provider) { copy(loggedMail = null) }
                _state.update { it.copy(errorMessage = null) }
            },
        )
    }

    private fun updateProvider(provider: AgentProvider, block: ProviderState.() -> ProviderState) {
        _state.update { it.copy(providerStates = it.providerStates + (provider to it.provider(provider).block())) }
    }

    fun onConnectGithub() {
        updateGithub { copy(isLoading = true) }
        if (state.value.isGithubConnected) logoutGithub() else loginGithub()
    }

    fun onOpenGithubLoginPage(isOpen: Boolean) {
        val redirect = state.value.githubState.redirect
        if (isOpen) {
            viewModelScope.launch { _events.emit(AccountsEvent.OpenLoginUrl(redirect)) }
        }
    }

    /** A stored token alone isn't enough: it counts as connected only while GitHub still accepts it. */
    private fun fetchGithubToken() {
        updateGithub { copy(isLoading = true) }
        execute(
            call = { client.tokenGithub() },
            onSuccess = { apiKey -> fetchGithubStatus(apiKey) },
            onError = { e ->
                updateGithub { copy(isLoading = false) }
                val msg = e.message.orEmpty()
                if (!msg.contains("HTTP 404")) {
                    _state.update { it.copy(errorMessage = msg) }
                }
            },
        )
    }

    private fun fetchGithubStatus(apiKey: String) {
        execute(
            call = { client.statusGithub() },
            onSuccess = { accounts ->
                updateGithub { copy(isLoading = false, apiKey = apiKey, connected = accounts.isNotEmpty()) }
            },
            onError = { e ->
                updateGithub { copy(isLoading = false, apiKey = apiKey, connected = false) }
                _state.update { it.copy(errorMessage = e.message) }
            },
        )
    }

    private fun loginGithub() {
        execute(
            call = { client.loginGithub() },
            onSuccess = { result ->
                updateGithub { copy(code = result.code, redirect = result.openUrl, isLoading = true) }
                // Polls status, not token: a revoked token still in the store would end the poll at once
                pollUntil(timeoutMessage = "GitHub login timed out.") {
                    client.statusGithub().getOrNull().orEmpty().isNotEmpty()
                }
                    .also { githubPollJob?.cancel(); githubPollJob = it }
                    .invokeOnCompletion { cause ->
                        if (cause == null) fetchGithubToken()
                    }
            },
            onError = { e ->
                updateGithub { copy(isLoading = false) }
                _state.update { it.copy(errorMessage = e.message) }
            },
        )
    }

    private fun logoutGithub() {
        execute(
            call = { client.logoutGithub() },
            onSuccess = {
                _state.update { it.copy(githubState = GithubState(), errorMessage = null) }
            },
            onError = { e ->
                updateGithub { copy(isLoading = false) }
                _state.update { it.copy(errorMessage = e.message) }
            },
        )
    }

    private fun updateGithub(block: GithubState.() -> GithubState) {
        _state.update { it.copy(githubState = it.githubState.block()) }
    }

    private fun <T> execute(
        call: suspend () -> Either<Throwable, T>,
        onSuccess: (T) -> Unit,
        onError: (Throwable) -> Unit = { e -> _state.update { it.copy(errorMessage = e.message) } },
    ) {
        viewModelScope.launch { call().fold(onError, onSuccess) }
    }

    // Each poll starts a CLI process (status); 2 s × 45 = 90 s wait
    private fun pollUntil(
        intervalMs: Long = 2000,
        maxAttempts: Int = 45,
        timeoutMessage: String,
        condition: suspend () -> Boolean,
    ): Job {
        return viewModelScope.launch {
            repeat(maxAttempts) {
                if (!isActive) return@launch
                if (condition()) return@launch
                delay(intervalMs.milliseconds)
            }
            updateGithub { copy(isLoading = false) }
            _state.update { it.copy(errorMessage = timeoutMessage) }
        }
    }
}
