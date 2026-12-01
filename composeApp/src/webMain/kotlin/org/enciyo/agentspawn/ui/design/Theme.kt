package org.enciyo.agentspawn.ui.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Neutral dark palette modelled on Cursor's web agent:
 * near-black layers that step up in ~4% increments, hairline borders,
 * white "pill" primary actions and muted grey secondary text.
 */
object AppPalette {
    val Background = Color(0xFF141414)      // main canvas
    val Sidebar = Color(0xFF181818)         // sidebar layer
    val Raised = Color(0xFF1E1E1E)          // composer, menus, cards, lists
    val Hover = Color(0xFF262626)           // selected row, active tab, hover
    val HoverStrong = Color(0xFF2E2E2E)
    val Hairline = Color(0xFF2A2A2A)        // dividers, container borders
    val Border = Color(0xFF3A3A3A)          // outlined buttons, inputs
    val TextPrimary = Color(0xFFE4E4E4)
    val TextMuted = Color(0xFF9A9A9A)       // labels, descriptions, placeholders
    val TextOnLight = Color(0xFF111111)
    val ButtonLight = Color(0xFFF2F2F2)     // primary pill button
    val Accent = Color(0xFF3B82F6)          // small status dots / links
    val Success = Color(0xFF22C55E)
    val Error = Color(0xFFF87171)
    val ErrorContainer = Color(0xFF3A1D1D)
}

object DrawerTokens {
    val Width = 260.dp
    val MinWidth = 48.dp
}

private val AppColorScheme = darkColorScheme(
    primary = AppPalette.ButtonLight,
    onPrimary = AppPalette.TextOnLight,
    primaryContainer = AppPalette.Hover,
    onPrimaryContainer = AppPalette.TextPrimary,
    inversePrimary = AppPalette.Border,
    secondary = AppPalette.TextPrimary,
    onSecondary = AppPalette.TextOnLight,
    secondaryContainer = AppPalette.Hover,
    onSecondaryContainer = AppPalette.TextPrimary,
    tertiary = AppPalette.Accent,
    onTertiary = Color.White,
    tertiaryContainer = AppPalette.Hover,
    onTertiaryContainer = AppPalette.TextPrimary,
    background = AppPalette.Background,
    onBackground = AppPalette.TextPrimary,
    surface = AppPalette.Background,
    onSurface = AppPalette.TextPrimary,
    surfaceVariant = AppPalette.Hover,
    onSurfaceVariant = AppPalette.TextMuted,
    surfaceTint = Color.Transparent,
    inverseSurface = AppPalette.TextPrimary,
    inverseOnSurface = AppPalette.TextOnLight,
    error = AppPalette.Error,
    onError = AppPalette.TextOnLight,
    errorContainer = AppPalette.ErrorContainer,
    onErrorContainer = AppPalette.Error,
    outline = AppPalette.Border,
    outlineVariant = AppPalette.Hairline,
    scrim = Color.Black,
    surfaceBright = AppPalette.HoverStrong,
    surfaceDim = AppPalette.Background,
    surfaceContainerLowest = AppPalette.Background,
    surfaceContainerLow = AppPalette.Sidebar,
    surfaceContainer = AppPalette.Raised,
    surfaceContainerHigh = AppPalette.Hover,
    surfaceContainerHighest = AppPalette.HoverStrong,
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),    // list rows, icon tiles
    medium = RoundedCornerShape(12.dp),  // menus, cards, list containers
    large = RoundedCornerShape(16.dp),   // composer
    extraLarge = RoundedCornerShape(20.dp),
)

val textFieldColors
    @Composable
    get() = TextFieldDefaults.colors(
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent,
        disabledContainerColor = Color.Transparent,
        errorContainerColor = Color.Transparent,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        disabledIndicatorColor = Color.Transparent,
    )

@Composable
fun AgentSpawnWrappedTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = AppColorScheme,
        shapes = AppShapes,
        content = content,
    )
}
