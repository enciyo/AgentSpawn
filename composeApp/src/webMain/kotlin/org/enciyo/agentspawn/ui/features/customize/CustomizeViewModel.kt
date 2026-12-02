package org.enciyo.agentspawn.ui.features.customize

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.enciyo.agentspawn.api.McpConfigDto
import org.enciyo.agentspawn.api.McpConnectionState
import org.enciyo.agentspawn.api.McpServerConfig
import org.enciyo.agentspawn.api.McpStatusDto
import org.enciyo.agentspawn.api.UpsertMcpServerRequest
import org.enciyo.agentspawn.data.Client

data class HeaderRow(val key: String = "", val value: String = "")

/** The "New MCP Server" dialog: a remote server (URL + headers) or a local one (command + args). */
data class McpServerForm(
    val name: String = "",
    val isUrl: Boolean = true,
    val url: String = "",
    val command: String = "",
    val args: String = "",
    val headers: List<HeaderRow> = listOf(HeaderRow()),
    // Not editable in the dialog, but kept so saving an edited server does not wipe it
    val env: Map<String, String> = emptyMap(),
    val isEditing: Boolean = false,
) {
    val canSubmit: Boolean
        get() = name.isNotBlank() && if (isUrl) url.isNotBlank() else command.isNotBlank()

    fun toRequest() = UpsertMcpServerRequest(
        name = name.trim(),
        url = url.trim().takeIf { isUrl },
        headers = if (isUrl) {
            headers.filter { it.key.isNotBlank() }.associate { it.key.trim() to it.value.trim() }
        } else {
            emptyMap()
        },
        command = command.trim().takeIf { !isUrl },
        args = if (isUrl) emptyList() else args.split(' ').filter { it.isNotBlank() },
        env = if (isUrl) emptyMap() else env,
    )

    companion object {
        fun from(name: String, server: McpServerConfig) = McpServerForm(
            name = name,
            isUrl = server.url != null,
            url = server.url.orEmpty(),
            command = server.command.orEmpty(),
            args = server.args.joinToString(" "),
            headers = server.headers.map { (key, value) -> HeaderRow(key, value) }.ifEmpty { listOf(HeaderRow()) },
            env = server.env,
            isEditing = true,
        )
    }
}

/** Live state of one MCP server row: still checking, or the last answer. */
data class McpServerStatus(
    val isChecking: Boolean = true,
    val result: McpStatusDto? = null,
)

data class CustomizeUiState(
    val selectedTabIndex: Int = 0,
    val servers: Map<String, McpServerConfig> = emptyMap(),
    val statuses: Map<String, McpServerStatus> = emptyMap(),
    val expandedServers: Set<String> = emptySet(),
    val serverForm: McpServerForm? = null,
    val showJsonEditor: Boolean = false,
    val mcpJson: String = "",
    val savedMcpJson: String = "",
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val isMcpJsonValid: Boolean = true,
    val errorMessage: String? = null,
) {
    val isDirty: Boolean get() = mcpJson != savedMcpJson
    val canSave: Boolean get() = isDirty && isMcpJsonValid && !isSaving && !isLoading
}

class CustomizeViewModel(
    private val client: Client,
) : ViewModel() {

    private val prettyJson = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    private val _state = MutableStateFlow(CustomizeUiState())
    val state: StateFlow<CustomizeUiState> = _state.asStateFlow()

    init {
        loadMcp()
    }

    fun onTabSelected(index: Int) {
        _state.update { it.copy(selectedTabIndex = index) }
    }

    fun onMcpJsonChange(value: String) {
        val validationError = mcpJsonValidationError(value)
        _state.update {
            it.copy(
                mcpJson = value,
                isMcpJsonValid = validationError == null,
                errorMessage = validationError,
            )
        }
    }

    fun onJsonEditorToggle() {
        _state.update { it.copy(showJsonEditor = !it.showJsonEditor, errorMessage = null) }
    }

    fun onServerExpandToggle(name: String) {
        _state.update {
            it.copy(expandedServers = if (name in it.expandedServers) it.expandedServers - name else it.expandedServers + name)
        }
    }

    /** Connects to the server again and lists its tools; also what "Reload" does. */
    fun checkServer(name: String) {
        viewModelScope.launch {
            _state.update { it.copy(statuses = it.statuses + (name to McpServerStatus(isChecking = true))) }
            val result = client.mcpStatus(name).fold(
                ifLeft = { e ->
                    McpStatusDto(state = McpConnectionState.FAILED, error = e.message ?: "Check failed")
                },
                ifRight = { it },
            )
            _state.update { it.copy(statuses = it.statuses + (name to McpServerStatus(false, result))) }
        }
    }

    fun onAddServerClick() {
        _state.update { it.copy(serverForm = McpServerForm(), errorMessage = null) }
    }

    fun onEditServerClick(name: String) {
        val server = _state.value.servers[name] ?: return
        _state.update { it.copy(serverForm = McpServerForm.from(name, server), errorMessage = null) }
    }

    fun onServerFormChange(form: McpServerForm) {
        _state.update { it.copy(serverForm = form) }
    }

    fun onServerFormDismiss() {
        _state.update { it.copy(serverForm = null, errorMessage = null) }
    }

    fun loadMcp() {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            client.getMcp().fold(
                ifLeft = { e -> showError(e.message ?: "Failed to load MCP config") },
                ifRight = { config -> applyConfig(config) },
            )
        }
    }

    fun saveMcp() {
        viewModelScope.launch {
            if (!_state.value.canSave) return@launch
            val raw = _state.value.mcpJson
            val parsed = runCatching { prettyJson.decodeFromString<McpConfigDto>(raw) }
                .getOrElse { e ->
                    _state.update {
                        it.copy(
                            isMcpJsonValid = false,
                            errorMessage = "Invalid JSON: ${e.message}",
                        )
                    }
                    return@launch
                }

            _state.update { it.copy(isSaving = true, errorMessage = null) }
            client.putMcp(parsed).fold(
                ifLeft = { e -> showError(e.message ?: "Failed to save MCP config") },
                ifRight = { config -> applyConfig(config) },
            )
        }
    }

    fun submitServerForm() {
        val form = _state.value.serverForm?.takeIf { it.canSubmit } ?: return
        viewModelScope.launch {
            _state.update { it.copy(isSaving = true, errorMessage = null) }
            client.upsertMcpServer(form.toRequest()).fold(
                ifLeft = { e -> showError(e.message ?: "Failed to add MCP server") },
                ifRight = { config ->
                    applyConfig(config)
                    _state.update { it.copy(serverForm = null) }
                },
            )
        }
    }

    fun deleteServer(name: String) {
        viewModelScope.launch {
            _state.update { it.copy(isSaving = true, errorMessage = null) }
            client.deleteMcpServer(name).fold(
                ifLeft = { e -> showError(e.message ?: "Failed to delete MCP server") },
                ifRight = { config -> applyConfig(config) },
            )
        }
    }

    private fun applyConfig(config: McpConfigDto) {
        val text = prettyJson.encodeToString(config)
        _state.update {
            it.copy(
                isLoading = false,
                isSaving = false,
                servers = config.mcpServers,
                mcpJson = text,
                savedMcpJson = text,
                isMcpJsonValid = true,
                errorMessage = null,
            )
        }
        // A server that was removed or changed must not keep showing an old answer
        _state.update { it.copy(statuses = it.statuses.filterKeys { name -> name in config.mcpServers }) }
        config.mcpServers.keys.forEach(::checkServer)
    }

    private fun showError(message: String) {
        _state.update { it.copy(isLoading = false, isSaving = false, errorMessage = message) }
    }

    private fun mcpJsonValidationError(raw: String): String? {
        if (raw.isBlank()) return "JSON cannot be blank"
        return runCatching { prettyJson.decodeFromString<McpConfigDto>(raw) }
            .exceptionOrNull()
            ?.let { "Invalid JSON: ${it.message}" }
    }
}
