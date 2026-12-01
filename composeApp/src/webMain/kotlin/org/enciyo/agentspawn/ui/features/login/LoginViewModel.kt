package org.enciyo.agentspawn.ui.features.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.enciyo.agentspawn.api.LoginRequest
import org.enciyo.agentspawn.data.Client
import org.enciyo.agentspawn.data.SessionStore

data class LoginUiState(
    val username: String = "",
    val password: String = "",
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
) {
    val canSubmit: Boolean get() = username.isNotBlank() && password.isNotEmpty() && !isLoading
}

sealed interface LoginEvent {
    data object LoggedIn : LoginEvent
}

class LoginViewModel(
    private val client: Client,
    private val sessionStore: SessionStore,
) : ViewModel() {

    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<LoginEvent>()
    val events: SharedFlow<LoginEvent> = _events.asSharedFlow()

    fun onUsernameChange(value: String) {
        _state.update { it.copy(username = value, errorMessage = null) }
    }

    fun onPasswordChange(value: String) {
        _state.update { it.copy(password = value, errorMessage = null) }
    }

    fun onLogin() {
        val current = state.value
        if (!current.canSubmit) return
        _state.update { it.copy(isLoading = true, errorMessage = null) }
        viewModelScope.launch {
            client.login(LoginRequest(username = current.username.trim(), password = current.password)).fold(
                ifLeft = { e -> _state.update { it.copy(isLoading = false, errorMessage = e.message) } },
                ifRight = { response ->
                    sessionStore.save(response.token)
                    _events.emit(LoginEvent.LoggedIn)
                },
            )
        }
    }
}
