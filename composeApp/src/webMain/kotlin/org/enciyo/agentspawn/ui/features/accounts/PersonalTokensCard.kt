package org.enciyo.agentspawn.ui.features.accounts

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.enciyo.agentspawn.api.PersonalTokenDto
import org.enciyo.agentspawn.ui.design.AppPalette
import org.enciyo.agentspawn.ui.design.AppPrimaryButton
import org.enciyo.agentspawn.ui.design.AppSecondaryButton
import org.enciyo.agentspawn.ui.features.components.AppTextField

/** Personal API tokens of the signed-in user; a new token is shown once, right after it is created. */
@Composable
fun PersonalTokensCard(
    state: PersonalTokensUiState,
    onNameChange: (String) -> Unit,
    onCreate: () -> Unit,
    onRevoke: (PersonalTokenDto) -> Unit,
    onCopy: (String) -> Unit,
    onCreatedTokenDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsCard(modifier = modifier) {
        Column {
            Text(text = "Personal tokens", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "Call the API without a password: send Authorization: Bearer <token>. " +
                    "A token never expires; revoke it here when you no longer need it.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        state.createdToken?.let { token ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Copy this token now. It will not be shown again.",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = token,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, AppPalette.Border, MaterialTheme.shapes.medium)
                        .padding(12.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppPrimaryButton(text = "Copy", onClick = { onCopy(token) })
                    AppSecondaryButton(text = "Done", onClick = onCreatedTokenDismiss)
                }
            }
            HorizontalDivider(color = AppPalette.Hairline)
        }
        Column {
            state.tokens.forEachIndexed { index, token ->
                if (index > 0) HorizontalDivider(color = AppPalette.Hairline)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = token.name,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { onRevoke(token) }) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Revoke ${token.name}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        AppTextField(
            value = state.newName,
            onValueChange = onNameChange,
            placeholder = "Token name (e.g. laptop, CI)",
            isEnabled = !state.isCreating,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, AppPalette.Border, MaterialTheme.shapes.medium),
        )
        if (state.errorMessage != null) {
            Text(text = state.errorMessage, color = MaterialTheme.colorScheme.error)
        }
        AppPrimaryButton(
            text = "Create token",
            onClick = onCreate,
            enabled = state.canCreate,
            isLoading = state.isCreating,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
