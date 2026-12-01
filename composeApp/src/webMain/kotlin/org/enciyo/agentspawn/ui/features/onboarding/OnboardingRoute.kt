package org.enciyo.agentspawn.ui.features.onboarding

import org.enciyo.agentspawn.ui.design.AppPrimaryButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.enciyo.agentspawn.ui.features.components.ToastBanner
import org.enciyo.agentspawn.ui.features.components.ToastType
import org.enciyo.agentspawn.ui.features.accounts.AccountProviderList
import org.enciyo.agentspawn.ui.features.accounts.AccountsEvent
import org.enciyo.agentspawn.api.AgentProvider
import org.enciyo.agentspawn.ui.features.accounts.AccountsUiState
import org.enciyo.agentspawn.ui.features.accounts.AccountsViewModel
import org.enciyo.agentspawn.ui.features.accounts.GithubConnectCard
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun OnboardingRoute(
    onNavigateChat: () -> Unit,
    viewModel: AccountsViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsState()
    val uriHandler = LocalUriHandler.current
    val clipboardManager = LocalClipboardManager.current
    var showCopiedBanner by remember { mutableStateOf(false) }
    var showingProviders by remember { mutableStateOf(false) }

    LaunchedEffect(showCopiedBanner) {
        if (showCopiedBanner) {
            delay(2200.milliseconds)
            showCopiedBanner = false
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is AccountsEvent.OpenLoginUrl -> uriHandler.openUri(event.url)
                is AccountsEvent.NavigateToChat -> onNavigateChat()
            }
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        if (showingProviders) {
            ProvidersOnboardingScreen(
                state = state,
                onConnect = viewModel::onProviderToggle,
                onSubmitLoginCode = viewModel::onSubmitLoginCode,
                onContinue = onNavigateChat
            )
        } else Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp)
                .verticalScroll(rememberScrollState())
                .align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Text(
                text = "Connect GitHub",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Connect your GitHub account so AgentSpawn can work with your repositories.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            GithubConnectCard(
                state = state,
                onConnect = viewModel::onConnectGithub,
                onOpenLoginPage = { viewModel.onOpenGithubLoginPage(true) },
                onCopyCode = { code ->
                    clipboardManager.setText(AnnotatedString(code))
                    showCopiedBanner = true
                }
            )
            if (state.errorMessage != null) {
                Text(
                    text = state.errorMessage.orEmpty(),
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (state.isGithubConnected) {
                AppPrimaryButton(text = "Continue", onClick = { showingProviders = true }, modifier = Modifier.fillMaxWidth())
            }
        }
        if (showCopiedBanner) {
            ToastBanner(
                message = "Copied",
                type = ToastType.Success,
                modifier = Modifier.align(Alignment.TopEnd).padding(24.dp)
            )
        }
    }
}

@Composable
private fun ProvidersOnboardingScreen(
    state: AccountsUiState,
    onConnect: (AgentProvider) -> Unit,
    onSubmitLoginCode: (AgentProvider, String) -> Unit,
    onContinue: () -> Unit,
) {
    Column(
        modifier = Modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Text(
            text = "Choose your provider",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Connect an AI coding agent to continue.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        AccountProviderList(state = state, onConnect = onConnect, onSubmitLoginCode = onSubmitLoginCode)
        if (state.errorMessage != null) {
            Text(text = state.errorMessage, color = MaterialTheme.colorScheme.error)
        }
        if (state.isLoggedIn) {
            AppPrimaryButton(text = "Continue", onClick = onContinue, modifier = Modifier.fillMaxWidth())
        }
    }
}

