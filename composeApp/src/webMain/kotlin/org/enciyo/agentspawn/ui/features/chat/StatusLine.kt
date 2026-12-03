package org.enciyo.agentspawn.ui.features.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import org.enciyo.agentspawn.api.AgentUsage
import androidx.compose.material3.MaterialTheme
import org.enciyo.agentspawn.ui.design.AppDropdownMenu
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import org.enciyo.agentspawn.ui.design.AgentSpawnWrappedTheme
import org.enciyo.agentspawn.ui.features.components.AppTextField

data class StatusLineActions(
    val onSelectRepo: (String) -> Unit,
    val onSearchRepo: (String) -> Unit,
    val onExpandRepo: () -> Unit,
    val onSelectBranch: (String) -> Unit,
    val onSearchBranch: (String) -> Unit,
    val onExpandBranch: () -> Unit,
    val onChangeTargetBranch: (String) -> Unit,
    val onSelectProvider: (String) -> Unit,
    val onSelectModel: (String) -> Unit,
    val onSearchModel: (String) -> Unit,
    val onSendMessage: () -> Unit,
    val onCancelAgent: () -> Unit = {},
    val onToggleAutoCommit: () -> Unit = {},
    val onToggleScratch: () -> Unit = {},
)

@Composable
internal fun StatusLine(
    state: InputState,
    actions: StatusLineActions,
    selectedProvider: String,
    providers: List<String>,
    isChatStarted: Boolean,
    isChatRunning: Boolean = false,
    isLoading: Boolean,
    usage: AgentUsage = AgentUsage(),
    modifier: Modifier = Modifier,
) {
    val canInteract = !isLoading
    val hasProvider = selectedProvider.isNotBlank()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 36.dp)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (usage.totalTokens > 0) {
                Text(
                    text = usage.label(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ModelSelector(
                selectedModel = state.selectedModel,
                models = state.filteredModels,
                onSelectModel = actions.onSelectModel,
                onSearchModel = actions.onSearchModel,
                searchQuery = state.searchModel,
                isEnable = canInteract && hasProvider,
                visible = hasProvider && (state.filteredModels.isNotEmpty() || state.searchModel.isNotBlank()),
                providerLabel = selectedProvider,
            )
            when {
                // While the agent runs the send button turns into a stop button
                isChatRunning -> RoundActionButton(
                    onClick = actions.onCancelAgent,
                    contentDescription = "Stop",
                ) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.surface)
                    )
                }

                state.isVisibleSendButton && canInteract -> RoundActionButton(
                    onClick = actions.onSendMessage,
                    contentDescription = "Send (Enter)",
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowUpward,
                        tint = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.size(16.dp),
                        contentDescription = null,
                    )
                }
            }
        }
    }
}

@Composable
private fun RoundActionButton(
    onClick: () -> Unit,
    contentDescription: String,
    content: @Composable () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.onSurface)
            .clickable(onClickLabel = contentDescription, onClick = onClick),
    ) { content() }
}

/** Repository/branch picker shown as a chip above the composer (like Cursor's "Start from scratch"). */
@Composable
internal fun ContextSelector(
    state: InputState,
    actions: StatusLineActions,
    selectedProvider: String,
    providers: List<String>,
    isChatStarted: Boolean,
    isLoading: Boolean,
    modifier: Modifier = Modifier,
) {
    val canEditRepoBranch = !isChatStarted && !isLoading
    val canEditProvider = !isChatStarted && !isLoading
    var contextOpen by remember { mutableStateOf(false) }
    val contextLabel = if (state.isScratch) "Start from scratch" else listOf(
        state.selectedRepository.substringAfter('/'),
        state.selectedBranch,
    ).filter { it.isNotBlank() }.joinToString(" \u00B7 ").ifBlank { "Repository" }

    // Always visible: scratch mode needs no repository, so the chip is the way into it
    Box(modifier = modifier) {
        Box {
            Row(
                modifier = Modifier
                    .clip(MaterialTheme.shapes.small)
                    .clickable { contextOpen = true }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = contextLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
            AppDropdownMenu(
                expanded = contextOpen,
                onDismissRequest = { contextOpen = false },
                modifier = Modifier.width(320.dp),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PopoverRow("Start from scratch") {
                        Switch(
                            checked = state.isScratch,
                            onCheckedChange = { actions.onToggleScratch() },
                            enabled = canEditRepoBranch,
                            modifier = Modifier.scale(0.7f),
                        )
                    }
                    // Repository settings only matter when working on a repo
                    if (!state.isScratch) PopoverRow("Repository") {
                        DropdownSelector(
                            items = state.repositories,
                            selectedItem = state.selectedRepository,
                            isEnable = canEditRepoBranch,
                            onItemSelected = actions.onSelectRepo,
                            searchQuery = state.searchRepo,
                            onSearch = actions.onSearchRepo,
                            onExpand = actions.onExpandRepo,
                            isLoading = state.isRepoLoading,
                            displayText = { it.substringAfter('/') },
                        )
                    }
                    if (!state.isScratch) PopoverRow("Base branch") {
                        DropdownSelector(
                            items = state.branches,
                            selectedItem = state.selectedBranch,
                            isEnable = canEditRepoBranch,
                            onItemSelected = actions.onSelectBranch,
                            searchQuery = state.searchBranch,
                            onSearch = actions.onSearchBranch,
                            onExpand = actions.onExpandBranch,
                            isLoading = state.isBranchLoading,
                        )
                    }
                    if (!state.isScratch && state.isVisibleTargetBranch(isChatStarted)) {
                        PopoverRow("Target branch") {
                            TargetBranch(
                                value = state.targetBranch,
                                onValueChange = actions.onChangeTargetBranch,
                                isEnabled = canEditRepoBranch,
                            )
                        }
                    }
                    if (!isChatStarted && !state.isScratch) {
                        PopoverRow("Auto-PR") {
                            Switch(
                                checked = state.autoCommit,
                                onCheckedChange = { actions.onToggleAutoCommit() },
                                enabled = canEditRepoBranch,
                                modifier = Modifier.scale(0.7f),
                            )
                        }
                    }
                    PopoverRow("Provider") {
                        ProviderSelector(
                            selectedProvider = selectedProvider,
                            providers = providers,
                            onSelectProvider = actions.onSelectProvider,
                            isEnable = canEditProvider,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PopoverRow(label: String, content: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(contentAlignment = Alignment.CenterEnd) { content() }
    }
}

@Composable
private fun ProviderSelector(
    selectedProvider: String,
    providers: List<String>,
    onSelectProvider: (String) -> Unit,
    isEnable: Boolean,
) {
    val items = remember(providers, selectedProvider) {
        if (selectedProvider.isNotBlank() && selectedProvider !in providers) {
            listOf(selectedProvider) + providers
        } else {
            providers
        }
    }
    AnimatedVisibility(
        visible = items.isNotEmpty() || selectedProvider.isNotBlank(),
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        DropdownSelector(
            items = items,
            selectedItem = selectedProvider.ifBlank { "Provider" },
            isEnable = isEnable && items.isNotEmpty(),
            onItemSelected = onSelectProvider,
            onSearch = {},
            searchQuery = "",
            isLoading = false,
        )
    }
}

@Composable
private fun ModelSelector(
    selectedModel: String,
    searchQuery: String,
    models: List<String>,
    onSelectModel: (String) -> Unit,
    onSearchModel: (String) -> Unit,
    isEnable: Boolean,
    visible: Boolean,
    providerLabel: String = "",
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        DropdownSelector(
            items = models,
            selectedItem = selectedModel,
            isEnable = isEnable,
            onItemSelected = onSelectModel,
            onSearch = onSearchModel,
            searchQuery = searchQuery,
            isLoading = false,
            displayText = {
                val name = it.replace(Regex("-\\d{8}$"), "")
                if (providerLabel.isBlank()) name else "$providerLabel \u00B7 $name"
            },
        )
    }
}

@Composable
private fun TargetBranch(
    value: String,
    onValueChange: (String) -> Unit,
    isEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    var fieldWidthDp by remember { mutableStateOf(120.dp) }

    LaunchedEffect(isEnabled) {
        if (isEnabled) {
            focusRequester.requestFocus()
        }
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Sync,
            contentDescription = "Select Target Branch",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(12.dp),
        )

        AppTextField(
            value = value,
            onValueChange = onValueChange,
            isEnabled = isEnabled,
            placeholder = "feature/...-ai-NNN",
            textStyle = MaterialTheme.typography.bodySmall,
            contentPadding = PaddingValues(vertical = 0.dp),
            line = 1,
            modifier = Modifier
                .widthIn(min = fieldWidthDp, max = 320.dp)
                .onSizeChanged { size ->
                    val measured = with(density) { size.width.toDp() }
                    if (measured > fieldWidthDp) {
                        fieldWidthDp = minOf(measured, 320.dp)
                    }
                }
                .onPreviewKeyEvent {
                    if (isEnabled && it.key == Key.Enter) {
                        focusManager.moveFocus(FocusDirection.Down)
                        focusRequester.freeFocus()
                    } else false
                }
                .then(if (isEnabled) Modifier.focusRequester(focusRequester) else Modifier),
        )
    }
}

private val PreviewStatusLineActions = StatusLineActions(
    onSelectRepo = {},
    onSearchRepo = {},
    onExpandRepo = {},
    onSelectBranch = {},
    onSearchBranch = {},
    onExpandBranch = {},
    onChangeTargetBranch = {},
    onSelectProvider = {},
    onSelectModel = {},
    onSearchModel = {},
    onSendMessage = {},
)

private val PreviewInputState = InputState(
    text = "Ask something",
    repositories = listOf("Mavra-Android/NasaAssignment", "enciyo/AgentSpawn"),
    selectedRepository = "Mavra-Android/NasaAssignment",
    isRepoLoading = false,
    branches = listOf("develop", "main"),
    selectedBranch = "develop",
    isBranchLoading = false,
    targetBranch = "feature/status-line",
    models = listOf("gpt-5.3-codex-low", "gpt-5.3-codex-high"),
    selectedModel = "gpt-5.3-codex-low",
)

@Preview(showBackground = true, widthDp = 720, name = "StatusLine — chat before")
@Composable
private fun StatusLinePreviewBeforeChat() {
    AgentSpawnWrappedTheme {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                .padding(vertical = 8.dp),
        ) {
            StatusLine(
                state = PreviewInputState,
                actions = PreviewStatusLineActions,
                selectedProvider = "Cursor",
                providers = listOf("Cursor", "ChatGPT"),
                isChatStarted = false,
                isLoading = false,
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 720, name = "StatusLine — chat started")
@Composable
private fun StatusLinePreviewChatStarted() {
    AgentSpawnWrappedTheme {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                .padding(vertical = 8.dp),
        ) {
            StatusLine(
                state = PreviewInputState,
                actions = PreviewStatusLineActions,
                selectedProvider = "Cursor",
                providers = listOf("Cursor"),
                isChatStarted = true,
                isLoading = false,
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 720, name = "StatusLine — loading")
@Composable
private fun StatusLinePreviewLoading() {
    AgentSpawnWrappedTheme {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                .padding(vertical = 8.dp),
        ) {
            StatusLine(
                state = PreviewInputState,
                actions = PreviewStatusLineActions,
                selectedProvider = "Cursor",
                providers = listOf("Cursor"),
                isChatStarted = true,
                isLoading = true,
            )
        }
    }
}
