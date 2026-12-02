package org.enciyo.agentspawn.ui.features.accounts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.enciyo.agentspawn.api.UserDto
import org.enciyo.agentspawn.ui.design.AppPalette
import org.enciyo.agentspawn.ui.design.AppPrimaryButton
import org.enciyo.agentspawn.ui.design.AppSecondaryButton
import org.enciyo.agentspawn.ui.features.components.AppTextField

/** Who is signed in, with the Log out action. */
@Composable
fun SignedInCard(
    user: UserDto,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsCard(modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "Signed in as ${user.username}", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = if (user.isAdmin) "Administrator" else "User",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            AppSecondaryButton(text = "Log out", onClick = onLogout)
        }
    }
}

/** Admin-only list of accounts with an add form; deleting asks for confirmation first. */
@Composable
fun UsersCard(
    state: UsersUiState,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onIsAdminChange: (Boolean) -> Unit,
    onCreate: () -> Unit,
    onDeleteRequest: (UserDto) -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsCard(modifier = modifier) {
        Column {
            Text(text = "Users", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "People who can sign in to this server. Each user has their own chats, logins and files.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Column {
            state.users.forEachIndexed { index, user ->
                if (index > 0) HorizontalDivider(color = AppPalette.Hairline)
                UserRow(
                    user = user,
                    isCurrentUser = user.id == state.currentUser?.id,
                    isDeleting = user.id == state.deletingUserId,
                    onDelete = { onDeleteRequest(user) },
                )
            }
        }
        HorizontalDivider(color = AppPalette.Hairline)
        Text(text = "Add user", style = MaterialTheme.typography.titleSmall)
        AppTextField(
            value = state.newUsername,
            onValueChange = onUsernameChange,
            placeholder = "Username (3-32 chars: a-z, 0-9, _ . -)",
            isEnabled = !state.isCreating,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, AppPalette.Border, MaterialTheme.shapes.medium),
        )
        AppTextField(
            value = state.newPassword,
            onValueChange = onPasswordChange,
            placeholder = "Password (at least 8 characters)",
            isEnabled = !state.isCreating,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, AppPalette.Border, MaterialTheme.shapes.medium),
        )
        Row(
            modifier = Modifier
                .clip(MaterialTheme.shapes.small)
                .clickable(enabled = !state.isCreating) { onIsAdminChange(!state.newIsAdmin) }
                .padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = state.newIsAdmin,
                onCheckedChange = onIsAdminChange,
                enabled = !state.isCreating,
            )
            Text(text = "Administrator", style = MaterialTheme.typography.bodyMedium)
        }
        if (state.errorMessage != null) {
            Text(text = state.errorMessage, color = MaterialTheme.colorScheme.error)
        }
        AppPrimaryButton(
            text = "Add user",
            onClick = onCreate,
            enabled = state.canCreate,
            isLoading = state.isCreating,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun UserRow(
    user: UserDto,
    isCurrentUser: Boolean,
    isDeleting: Boolean,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = user.username, style = MaterialTheme.typography.bodyLarge)
            val roles = listOfNotNull(
                if (user.isAdmin) "Administrator" else "User",
                "You".takeIf { isCurrentUser },
            )
            Text(
                text = roles.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        when {
            isDeleting -> CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            // The server refuses to delete the signed-in user, so there is no button for it
            !isCurrentUser -> IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Delete ${user.username}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun DeleteUserDialog(
    user: UserDto,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppPalette.Raised,
        title = { Text(text = "Delete ${user.username}?") },
        text = {
            Text(
                text = "${user.username} will no longer be able to sign in. Their chats and all their files " +
                    "(logins, repositories and workspaces) are removed. This cannot be undone."
            )
        },
        confirmButton = {
            AppSecondaryButton(
                text = "Delete ${user.username}",
                onClick = onConfirm,
                contentColor = MaterialTheme.colorScheme.error,
            )
        },
        dismissButton = {
            AppSecondaryButton(text = "Cancel", onClick = onDismiss)
        },
    )
}

@Composable
internal fun SettingsCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(AppPalette.Raised)
            .border(1.dp, AppPalette.Hairline, MaterialTheme.shapes.medium)
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        content()
    }
}
