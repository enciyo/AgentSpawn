package org.enciyo.agentspawn.ui.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

private val ButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
private val ButtonMinHeight = 36.dp

/** Main call-to-action: white pill with dark text ("Get Started", "Browse Marketplace"). */
@Composable
fun AppPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false,
) {
    Button(
        onClick = onClick,
        enabled = enabled && !isLoading,
        shape = CircleShape,
        contentPadding = ButtonPadding,
        colors = ButtonDefaults.buttonColors(
            containerColor = AppPalette.ButtonLight,
            contentColor = AppPalette.TextOnLight,
            disabledContainerColor = AppPalette.Hover,
            disabledContentColor = AppPalette.TextMuted,
        ),
        modifier = modifier.heightIn(min = ButtonMinHeight),
    ) {
        ButtonContent(text = text, isLoading = isLoading)
    }
}

/** Secondary action: transparent pill with a hairline border ("+ Add", "Review Diff"). */
@Composable
fun AppSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    contentColor: Color = AppPalette.TextPrimary,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled && !isLoading,
        shape = CircleShape,
        contentPadding = ButtonPadding,
        border = BorderStroke(1.dp, AppPalette.Border),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = contentColor,
            disabledContentColor = AppPalette.TextMuted,
        ),
        modifier = modifier.heightIn(min = ButtonMinHeight),
    ) {
        ButtonContent(text = text, isLoading = isLoading)
    }
}

@Composable
private fun ButtonContent(text: String, isLoading: Boolean) {
    if (isLoading) {
        CircularProgressIndicator(
            modifier = Modifier.size(14.dp),
            strokeWidth = 2.dp,
            color = LocalContentColor.current,
        )
        Spacer(Modifier.width(8.dp))
    }
    Text(text = text, style = MaterialTheme.typography.labelLarge)
}

/** Floating menu: raised surface, 12dp corners, hairline border (repo picker, model menu). */
@Composable
fun AppDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 6.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        offset = offset,
        shape = MaterialTheme.shapes.medium,
        containerColor = AppPalette.Raised,
        border = BorderStroke(1.dp, AppPalette.Hairline),
        shadowElevation = 8.dp,
        tonalElevation = 0.dp,
        modifier = modifier,
        content = content,
    )
}

/** Muted section label inside menus and lists ("Recents", "Cloud", "Installed"). */
@Composable
fun AppSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = AppPalette.TextMuted,
        modifier = modifier.padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

/** Pill tabs: active tab gets a filled pill, the rest are muted text ("Mine / Team / Explore"). */
@Composable
fun AppPillTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { index, label ->
            val isSelected = index == selectedIndex
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (isSelected) AppPalette.TextPrimary else AppPalette.TextMuted,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (isSelected) AppPalette.Hover else Color.Transparent)
                    .clickable { onSelect(index) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}
