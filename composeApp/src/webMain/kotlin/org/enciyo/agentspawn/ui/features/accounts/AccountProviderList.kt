package org.enciyo.agentspawn.ui.features.accounts

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.enciyo.agentspawn.api.AgentProvider
import org.enciyo.agentspawn.ui.features.chat.ProviderCatalog
import org.enciyo.agentspawn.ui.features.components.ProviderAvailability
import org.enciyo.agentspawn.ui.features.components.ProviderList
import org.enciyo.agentspawn.ui.features.components.ProviderListItem

@Composable
fun AccountProviderList(
    state: AccountsUiState,
    onConnect: (AgentProvider) -> Unit,
    modifier: Modifier = Modifier,
) {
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
                ProviderListItem(
                    id = info.id,
                    name = info.displayName,
                    actionLabel = if (providerState.isLoggedIn) "Disconnect" else "Connect",
                    subtitle = providerState.loggedMail,
                    isLoading = providerState.isLoading
                )
            }
        },
        onAction = { item ->
            ProviderCatalog.byId(item.id)?.agentProvider?.let(onConnect)
        },
        modifier = modifier
    )
}
