package org.enciyo.agentspawn.ui.features.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.enciyo.agentspawn.api.CreateUserRequest
import org.enciyo.agentspawn.api.UserDto
import org.enciyo.agentspawn.data.Client
import org.enciyo.agentspawn.data.SessionStore

data class UsersUiState(
    val currentUser: UserDto? = null,
    val users: List<UserDto> = emptyList(),
    val newUsername: String = "",
    val newPassword: String = "",
    val newIsAdmin: Boolean = false,
    val isCreating: Boolean = false,
    /** User waiting for the delete confirmation dialog. */
    val pendingDelete: UserDto? = null,
    val deletingUserId: Int? = null,
    val errorMessage: String? = null,
    /** Short success message shown as a toast, then cleared with [UsersViewModel.onNoticeShown]. */
    val notice: String? = null,
) {
    val isAdmin: Boolean get() = currentUser?.isAdmin == true
    val canCreate: Boolean get() = newUsername.isNotBlank() && newPassword.isNotEmpty() && !isCreating
}

/** Signed-in user, logout and (for admins) user management in Settings. */
class UsersViewModel(
    private val client: Client,
    private val sessionStore: SessionStore,
) : ViewModel() {

    private val _state = MutableStateFlow(UsersUiState())
    val state: StateFlow<UsersUiState> = _state.asStateFlow()

    init {
        loadCurrentUser()
    }

    private fun loadCurrentUser() {
        viewModelScope.launch {
            client.me().fold(
                ifLeft = ::showError,
                ifRight = { user ->
                    _state.update { it.copy(currentUser = user) }
                    // The users list is admin-only; others get a 404 from the server
                    if (user.isAdmin) loadUsers()
                },
            )
        }
    }

    private suspend fun loadUsers() {
        client.users().fold(
            ifLeft = ::showError,
            ifRight = { users -> _state.update { it.copy(users = users) } },
        )
    }

    fun onNewUsernameChange(value: String) {
        _state.update { it.copy(newUsername = value, errorMessage = null) }
    }

    fun onNewPasswordChange(value: String) {
        _state.update { it.copy(newPassword = value, errorMessage = null) }
    }

    fun onNewIsAdminChange(value: Boolean) {
        _state.update { it.copy(newIsAdmin = value) }
    }

    fun onCreateUser() {
        val current = state.value
        if (!current.canCreate) return
        _state.update { it.copy(isCreating = true, errorMessage = null) }
        val request = CreateUserRequest(
            username = current.newUsername.trim(),
            password = current.newPassword,
            isAdmin = current.newIsAdmin,
        )
        viewModelScope.launch {
            client.createUser(request).fold(
                ifLeft = { e -> _state.update { it.copy(isCreating = false, errorMessage = e.message) } },
                ifRight = { user ->
                    _state.update {
                        it.copy(
                            users = it.users + user,
                            newUsername = "",
                            newPassword = "",
                            newIsAdmin = false,
                            isCreating = false,
                            notice = "Added ${user.username}",
                        )
                    }
                },
            )
        }
    }

    fun onDeleteRequest(user: UserDto) {
        _state.update { it.copy(pendingDelete = user, errorMessage = null) }
    }

    fun onDeleteDismiss() {
        _state.update { it.copy(pendingDelete = null) }
    }

    fun onDeleteConfirm() {
        val user = state.value.pendingDelete ?: return
        _state.update { it.copy(pendingDelete = null, deletingUserId = user.id) }
        viewModelScope.launch {
            client.deleteUser(user.id).fold(
                ifLeft = { e -> _state.update { it.copy(deletingUserId = null, errorMessage = e.message) } },
                ifRight = {
                    _state.update {
                        it.copy(
                            users = it.users.filterNot { existing -> existing.id == user.id },
                            deletingUserId = null,
                            notice = "Deleted ${user.username}",
                        )
                    }
                },
            )
        }
    }

    fun onNoticeShown() {
        _state.update { it.copy(notice = null) }
    }

    fun onLogout() {
        viewModelScope.launch {
            // The token is dropped even if the server call fails, e.g. when the session already expired
            client.logout()
            sessionStore.clear()
        }
    }

    private fun showError(e: Throwable) {
        _state.update { it.copy(errorMessage = e.message) }
    }
}
