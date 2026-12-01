package org.enciyo.agentspawn.ui.features.accounts

import org.enciyo.agentspawn.ui.design.AppPrimaryButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.enciyo.agentspawn.api.AgentProvider
import org.enciyo.agentspawn.ui.features.chat.ProviderCatalog
import org.enciyo.agentspawn.ui.features.components.AppTextField
import org.enciyo.agentspawn.ui.features.components.ProviderAvailability
import org.enciyo.agentspawn.ui.features.components.ProviderList
import org.enciyo.agentspawn.ui.features.components.ProviderListItem

@Composable
fun AccountProviderList(
    state: AccountsUiState,
    onConnect: (AgentProvider) -> Unit,
    onSubmitLoginCode: (AgentProvider, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ProviderList(
            items = ProviderCatalog.all.map { info ->
                val provider = info.agentProvider
                if (provider == null) {
                    ProviderListItem(
                        id = info.id,
                        name = info.displayName,
                        actionLabel = "Coming Soon",
                        availability = ProviderAvailability.ComingSoon
                    )
                } else {
                    val providerState = state.provider(provider)
                    val waitingForBrowser = providerState.loginUrl != null
                    ProviderListItem(
                        id = info.id,
                        name = info.displayName,
                        actionLabel = when {
                            waitingForBrowser -> "Open login page"
                            providerState.isLoggedIn -> "Disconnect"
                            else -> "Connect"
                        },
                        subtitle = if (waitingForBrowser) "Waiting for login in the browser…" else providerState.loggedMail,
                        isSecondaryAction = !waitingForBrowser && providerState.isLoggedIn,
                        isLoading = providerState.isLoading
                    )
                }
            },
            onAction = { item ->
                ProviderCatalog.byId(item.id)?.agentProvider?.let(onConnect)
            },
        )
        state.providerStates
            .filter { (_, providerState) -> providerState.loginUrl != null && providerState.acceptsLoginCode }
            .forEach { (provider, providerState) ->
                LoginCodeInput(
                    providerName = ProviderCatalog.byAgentProvider(provider).displayName,
                    isLoading = providerState.isLoading,
                    onSubmit = { code -> onSubmitLoginCode(provider, code) },
                )
            }
    }
}

/** For logins that show a code on the provider's page after sign-in (Claude in Docker). */
@Composable
private fun LoginCodeInput(
    providerName: String,
    isLoading: Boolean,
    onSubmit: (String) -> Unit,
) {
    var code by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "After signing in, $providerName shows a code. Paste it here.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppTextField(
                value = code,
                onValueChange = { code = it },
                placeholder = "$providerName login code",
                isEnabled = !isLoading,
                modifier = Modifier.weight(1f),
            )
            AppPrimaryButton(text = "Submit", onClick = { onSubmit(code) }, enabled = code.isNotBlank() && !isLoading)
        }
    }
}
