package org.enciyo.agentspawn.ui.features.processes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.enciyo.agentspawn.api.ProcessDto
import org.enciyo.agentspawn.api.SystemStatsDto
import org.enciyo.agentspawn.data.Client

/** A process placed in the parent → child tree; [depth] is its indent level. */
data class ProcessRow(val process: ProcessDto, val depth: Int)

data class ProcessesUiState(
    val rows: List<ProcessRow> = emptyList(),
    val stats: SystemStatsDto? = null,
    val isLoading: Boolean = true,
    /** PID waiting for a second click before it is stopped. */
    val confirmingPid: Long? = null,
    val errorMessage: String? = null,
)

class ProcessesViewModel(
    private val client: Client,
) : ViewModel() {

    private val _state = MutableStateFlow(ProcessesUiState())
    val state: StateFlow<ProcessesUiState> = _state.asStateFlow()

    /** Called on a timer while the pane is open. */
    suspend fun refresh() {
        // Machine usage is optional: a failure keeps the last numbers and doesn't hide the process list
        client.systemStats().onRight { stats -> _state.update { it.copy(stats = stats) } }
        client.processes()
            .onRight { processes ->
                _state.update { it.copy(rows = processes.toTree(), isLoading = false, errorMessage = null) }
            }
            .onLeft { error ->
                _state.update { it.copy(isLoading = false, errorMessage = error.message) }
            }
    }

    /** First click arms the row, second click stops the process (and its children). */
    fun onStop(pid: Long) {
        if (_state.value.confirmingPid != pid) {
            _state.update { it.copy(confirmingPid = pid) }
            return
        }
        _state.update { it.copy(confirmingPid = null) }
        viewModelScope.launch {
            client.killProcess(pid)
                .onLeft { error -> _state.update { it.copy(errorMessage = error.message) } }
            refresh()
        }
    }
}

/** Orders processes depth-first so each child sits under its parent. */
private fun List<ProcessDto>.toTree(): List<ProcessRow> {
    val pids = map { it.pid }.toSet()
    val children = groupBy { it.parentPid }
    val rows = mutableListOf<ProcessRow>()
    fun visit(process: ProcessDto, depth: Int) {
        rows += ProcessRow(process, depth)
        children[process.pid].orEmpty().forEach { visit(it, depth + 1) }
    }
    // Roots are the server's direct children (their parent isn't in the list)
    filter { it.parentPid !in pids }.forEach { visit(it, 0) }
    return rows
}
