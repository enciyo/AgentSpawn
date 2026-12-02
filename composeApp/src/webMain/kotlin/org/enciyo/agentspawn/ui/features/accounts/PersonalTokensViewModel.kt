package org.enciyo.agentspawn.ui.features.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.enciyo.agentspawn.api.CreatePersonalTokenRequest
import org.enciyo.agentspawn.api.PersonalTokenDto
import org.enciyo.agentspawn.data.Client

data class PersonalTokensUiState(
    val tokens: List<PersonalTokenDto> = emptyList(),
    val newName: String = "",
    val isCreating: Boolean = false,
    /** Raw token of the one just created; the server never shows it again, so it is kept only until dismissed. */
    val createdToken: String? = null,
    val errorMessage: String? = null,
) {
    val canCreate: Boolean get() = newName.isNotBlank() && !isCreating
}

/** Lists, creates and revokes the signed-in user's personal API tokens in Settings. */
class PersonalTokensViewModel(private val client: Client) : ViewModel() {

    private val _state = MutableStateFlow(PersonalTokensUiState())
    val state: StateFlow<PersonalTokensUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            client.personalTokens().fold(
                ifLeft = ::showError,
                ifRight = { tokens -> _state.update { it.copy(tokens = tokens) } },
            )
        }
    }

    fun onNameChange(value: String) {
        _state.update { it.copy(newName = value, errorMessage = null) }
    }

    fun onCreate() {
        val current = state.value
        if (!current.canCreate) return
        _state.update { it.copy(isCreating = true, errorMessage = null) }
        viewModelScope.launch {
            client.createPersonalToken(CreatePersonalTokenRequest(current.newName.trim())).fold(
                ifLeft = { e -> _state.update { it.copy(isCreating = false, errorMessage = e.message) } },
                ifRight = { created ->
                    _state.update {
                        it.copy(
                            tokens = it.tokens + created.info,
                            newName = "",
                            isCreating = false,
                            createdToken = created.token,
                        )
                    }
                },
            )
        }
    }

    fun onCreatedTokenDismiss() {
        _state.update { it.copy(createdToken = null) }
    }

    fun onRevoke(token: PersonalTokenDto) {
        viewModelScope.launch {
            client.revokePersonalToken(token.id).fold(
                ifLeft = ::showError,
                ifRight = {
                    _state.update { it.copy(tokens = it.tokens.filterNot { existing -> existing.id == token.id }) }
                },
            )
        }
    }

    private fun showError(e: Throwable) {
        _state.update { it.copy(errorMessage = e.message) }
    }
}
