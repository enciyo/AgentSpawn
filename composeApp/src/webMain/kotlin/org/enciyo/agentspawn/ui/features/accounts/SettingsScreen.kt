package org.enciyo.agentspawn.ui.features.accounts

import agentspawn.composeapp.generated.resources.Res
import agentspawn.composeapp.generated.resources.settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import org.jetbrains.compose.resources.stringResource
import org.enciyo.agentspawn.ui.features.components.ToastBanner
import org.enciyo.agentspawn.ui.features.components.ToastType
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Duration.Companion.milliseconds

/**
 * Settings pane inside the chat screen: lets a user who already finished
 * onboarding connect more agent providers or change the GitHub account.
 * It also shows who is signed in (with Log out) and, for admins, the users list.
 */
@Composable
fun SettingsScreen(
    viewModel: AccountsViewModel = koinViewModel(),
    usersViewModel: UsersViewModel = koinViewModel(),
    tokensViewModel: PersonalTokensViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsState()
    val usersState by usersViewModel.state.collectAsState()
    val tokensState by tokensViewModel.state.collectAsState()
    val uriHandler = LocalUriHandler.current
    val clipboardManager = LocalClipboardManager.current
    var showCopiedBanner by remember { mutableStateOf(false) }

    LaunchedEffect(showCopiedBanner) {
        if (showCopiedBanner) {
            delay(2200.milliseconds)
            showCopiedBanner = false
        }
    }

    LaunchedEffect(usersState.notice) {
        if (usersState.notice != null) {
            delay(2200.milliseconds)
            usersViewModel.onNoticeShown()
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is AccountsEvent.OpenLoginUrl -> uriHandler.openUri(event.url)
                // Already in chat; onboarding-only navigation is ignored here.
                is AccountsEvent.NavigateToChat -> Unit
            }
        }
    }

    Box(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Text(
                text = stringResource(Res.string.settings),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
            usersState.currentUser?.let { user ->
                SignedInCard(user = user, onLogout = usersViewModel::onLogout)
            }
            PersonalTokensCard(
                state = tokensState,
                onNameChange = tokensViewModel::onNameChange,
                onCreate = tokensViewModel::onCreate,
                onRevoke = tokensViewModel::onRevoke,
                onCopy = { token ->
                    clipboardManager.setText(AnnotatedString(token))
                    showCopiedBanner = true
                },
                onCreatedTokenDismiss = tokensViewModel::onCreatedTokenDismiss,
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
            AccountProviderList(
                state = state,
                onConnect = viewModel::onProviderToggle,
                onSubmitLoginCode = viewModel::onSubmitLoginCode,
            )
            if (state.errorMessage != null) {
                Text(
                    text = state.errorMessage.orEmpty(),
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (usersState.isAdmin) {
                UsersCard(
                    state = usersState,
                    onUsernameChange = usersViewModel::onNewUsernameChange,
                    onPasswordChange = usersViewModel::onNewPasswordChange,
                    onIsAdminChange = usersViewModel::onNewIsAdminChange,
                    onCreate = usersViewModel::onCreateUser,
                    onDeleteRequest = usersViewModel::onDeleteRequest,
                )
            } else if (usersState.errorMessage != null) {
                // Admins see their errors inside the Users card
                Text(
                    text = usersState.errorMessage.orEmpty(),
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
        val bannerMessage = if (showCopiedBanner) "Copied" else usersState.notice
        if (bannerMessage != null) {
            ToastBanner(
                message = bannerMessage,
                type = ToastType.Success,
                modifier = Modifier.align(Alignment.TopEnd).padding(24.dp)
            )
        }
    }
    usersState.pendingDelete?.let { user ->
        DeleteUserDialog(
            user = user,
            onConfirm = usersViewModel::onDeleteConfirm,
            onDismiss = usersViewModel::onDeleteDismiss,
        )
    }
}
