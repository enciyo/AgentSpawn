package org.enciyo.agentspawn.ui.features.splash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.enciyo.agentspawn.data.Client
import org.enciyo.agentspawn.data.SessionStore

enum class SessionCheck { Checking, SignedIn, SignedOut }

/** Confirms the stored token with `GET /auth/me` before any other request runs. */
class StartupViewModel(
    client: Client,
    sessionStore: SessionStore,
) : ViewModel() {

    private val _session = MutableStateFlow(SessionCheck.Checking)
    val session: StateFlow<SessionCheck> = _session.asStateFlow()

    init {
        if (sessionStore.token.value == null) {
            _session.value = SessionCheck.SignedOut
        } else {
            viewModelScope.launch {
                // Any failure (expired token, server down) asks the user to sign in again
                _session.value = client.me().fold(
                    ifLeft = { SessionCheck.SignedOut },
                    ifRight = { SessionCheck.SignedIn },
                )
            }
        }
    }
}
