package org.enciyo.agentspawn.ui.features.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import org.enciyo.agentspawn.ui.design.AppPalette
import org.enciyo.agentspawn.ui.design.AppPrimaryButton
import org.enciyo.agentspawn.ui.design.AppSecondaryButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

enum class ProviderAvailability {
    Available,
    ComingSoon,
}

data class ProviderListItem(
    val id: String,
    val name: String,
    val actionLabel: String,
    val subtitle: String? = null,
    val availability: ProviderAvailability = ProviderAvailability.Available,
    val isLoading: Boolean = false,
    /** Secondary actions (e.g. "Disconnect") render as an outlined pill instead of the white primary pill. */
    val isSecondaryAction: Boolean = false,
)

/** Cursor-style list: muted header + bordered container with hairline-separated rows. */
@Composable
fun ProviderList(
    items: List<ProviderListItem>,
    onAction: (ProviderListItem) -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Providers",
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .background(AppPalette.Raised)
                .border(1.dp, AppPalette.Hairline, MaterialTheme.shapes.medium),
        ) {
            items.forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider(color = AppPalette.Hairline)
                ProviderListRow(item = item, onAction = { onAction(item) })
            }
        }
    }
}

@Composable
private fun ProviderListRow(
    item: ProviderListItem,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(32.dp)
                .clip(MaterialTheme.shapes.small)
                .background(AppPalette.Hover),
        ) {
            Text(
                text = item.name.take(1).uppercase(),
                style = MaterialTheme.typography.labelLarge,
                color = AppPalette.TextPrimary,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!item.subtitle.isNullOrBlank()) {
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (item.availability == ProviderAvailability.ComingSoon) {
            Text(
                text = item.actionLabel,
                style = MaterialTheme.typography.labelMedium,
                color = AppPalette.TextMuted,
                modifier = Modifier
                    .clip(CircleShape)
                    .border(1.dp, AppPalette.Hairline, CircleShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        } else if (item.isSecondaryAction) {
            AppSecondaryButton(
                text = item.actionLabel,
                onClick = onAction,
                isLoading = item.isLoading,
            )
        } else {
            AppPrimaryButton(
                text = item.actionLabel,
                onClick = onAction,
                isLoading = item.isLoading,
            )
        }
    }
}
