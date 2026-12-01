package org.enciyo.agentspawn.ui.features.accounts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import org.enciyo.agentspawn.ui.design.AppPalette
import org.enciyo.agentspawn.ui.design.AppPrimaryButton
import org.enciyo.agentspawn.ui.design.AppSecondaryButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun GithubConnectCard(
    state: AccountsUiState,
    onConnect: () -> Unit,
    onOpenLoginPage: () -> Unit,
    onCopyCode: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(AppPalette.Raised)
            .border(1.dp, AppPalette.Hairline, MaterialTheme.shapes.medium),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = if (state.isGithubConnected) AppPalette.Success
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Column {
                    Text(
                        text = if (state.isGithubConnected) "GitHub connected"
                        else "Connect your GitHub account",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = if (state.isGithubConnected) "Your account is ready to use."
                        else "Authorize access using GitHub's secure device sign-in.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (!state.isGithubConnected && state.githubState.code.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppSecondaryButton(text = "Open GitHub", onClick = onOpenLoginPage)
                    Text(
                        text = "Enter this one-time code on GitHub",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SelectionContainer {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = state.githubState.code,
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold
                            )
                            IconButton(onClick = { onCopyCode(state.githubState.code) }) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = "Copy code"
                                )
                            }
                        }
                    }
                }
            }
            if (state.isGithubConnected) {
                AppSecondaryButton(
                    text = "Disconnect GitHub",
                    onClick = onConnect,
                    isLoading = state.githubState.isLoading,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                AppPrimaryButton(
                    text = "Continue with GitHub",
                    onClick = onConnect,
                    isLoading = state.githubState.isLoading,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Text(
                text = "You'll confirm the connection on GitHub with a one-time code. AgentSpawn never asks for your GitHub password.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
