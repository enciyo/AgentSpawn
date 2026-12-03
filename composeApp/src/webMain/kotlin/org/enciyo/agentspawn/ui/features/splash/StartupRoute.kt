package org.enciyo.agentspawn.ui.features.splash

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import org.enciyo.agentspawn.ui.features.accounts.AccountsViewModel
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun StartupRoute(
    onGetStarted: () -> Unit,
    onNavigateChat: () -> Unit,
    onNavigateLogin: () -> Unit,
    viewModel: StartupViewModel = koinViewModel(),
) {
    val session by viewModel.session.collectAsState()

    LaunchedEffect(session) {
        if (session == SessionCheck.SignedOut) onNavigateLogin()
    }

    // The account checks below call the API, so they only start once the session is confirmed
    if (session == SessionCheck.SignedIn) {
        AccountsStartup(onGetStarted = onGetStarted, onNavigateChat = onNavigateChat)
    } else {
        StartupProgress()
    }
}

@Composable
private fun AccountsStartup(
    onGetStarted: () -> Unit,
    onNavigateChat: () -> Unit,
    viewModel: AccountsViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsState()
    val isCheckingAuthentication = state.isLoading || state.githubState.isLoading
    // Don't wait for the slowest provider: one logged-in provider and GitHub are enough to open the chat.
    // Each status check starts a CLI process on the server (up to 10 s cold), so waiting for all is slow.
    val shouldOpenChat = state.isGithubConnected && state.isLoggedIn

    LaunchedEffect(shouldOpenChat) {
        if (shouldOpenChat) {
            onNavigateChat()
        }
    }

    if (isCheckingAuthentication || shouldOpenChat) {
        StartupProgress()
    } else {
        SplashRoute(onGetStarted = onGetStarted)
    }
}

@Composable
private fun StartupProgress() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator()
    }
}
