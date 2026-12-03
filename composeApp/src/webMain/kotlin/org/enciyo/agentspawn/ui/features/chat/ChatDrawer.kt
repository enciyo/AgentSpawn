package org.enciyo.agentspawn.ui.features.chat

import agentspawn.composeapp.generated.resources.Res
import agentspawn.composeapp.generated.resources.customize
import agentspawn.composeapp.generated.resources.home
import agentspawn.composeapp.generated.resources.new_agent
import agentspawn.composeapp.generated.resources.no_agents
import agentspawn.composeapp.generated.resources.settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ExitToApp
import androidx.compose.material.icons.automirrored.outlined.ViewSidebar
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.ViewSidebar
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.enciyo.agentspawn.AppVersion
import org.enciyo.agentspawn.api.AgentDto
import org.enciyo.agentspawn.api.AgentStatus.*
import org.enciyo.agentspawn.ui.design.AppDropdownMenu
import org.enciyo.agentspawn.ui.design.DrawerTokens
import org.enciyo.agentspawn.ui.features.components.AppItem
import org.enciyo.agentspawn.ui.features.components.AppItemLeading
import org.enciyo.agentspawn.ui.features.components.AppItemState
import org.jetbrains.compose.resources.stringResource

/** Cursor-style sidebar shell: header with logo + collapse toggle, flat background, right hairline. */
@Composable
internal fun Sidebar(
    isExpanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    val borderColor = MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .then(
                if (isExpanded) {
                    Modifier
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .drawBehind {
                            drawLine(
                                color = borderColor,
                                start = Offset(size.width, 0f),
                                end = Offset(size.width, size.height),
                                strokeWidth = 1.dp.toPx(),
                            )
                        }
                } else Modifier
            )
    ) {
        SidebarHeader(isExpanded = isExpanded, onToggle = onToggle)
        AnimatedVisibility(
            visible = isExpanded,
            enter = fadeIn() + expandHorizontally(expandFrom = Alignment.Start),
            exit = fadeOut() + shrinkHorizontally(shrinkTowards = Alignment.Start),
        ) {
            content()
        }
    }
}

@Composable
private fun SidebarHeader(isExpanded: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .then(if (isExpanded) Modifier.width(DrawerTokens.Width) else Modifier)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isExpanded) {
            Icon(
                imageVector = Icons.Outlined.ViewInAr,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.weight(1f))
        }
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.ViewSidebar,
            contentDescription = if (isExpanded) "Collapse sidebar" else "Expand sidebar",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(MaterialTheme.shapes.small)
                .clickable(onClick = onToggle)
                .padding(4.dp)
                .size(18.dp),
        )
    }
}

@Composable
internal fun DrawerContent(
    state: DrawerState,
    actions: DrawerActions,
    isCustomizeSelected: Boolean = false,
    isSettingsSelected: Boolean = false,
    isProcessesSelected: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .width(DrawerTokens.Width)
            .fillMaxHeight()
            .padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        AnimatedVisibility(state.errorMessage.isNullOrBlank().not()) {
            Text(
                text = state.errorMessage.orEmpty(),
                color = MaterialTheme.colorScheme.error,
            )
        }
        DrawerActions(
            onCustomize = actions.onCustomize,
            onSettings = actions.onSettings,
            onProcesses = actions.onProcesses,
            onNewAgent = actions.onNewAgent,
            isNewAgentSelected = !isCustomizeSelected && !isSettingsSelected && !isProcessesSelected &&
                state.selectedAgentId == null,
            isCustomizeSelected = isCustomizeSelected,
            isSettingsSelected = isSettingsSelected,
            isProcessesSelected = isProcessesSelected,
        )
        ChatsSectionHeader(state = state, actions = actions)
        if (state.isGrouped) {
            ProviderGroupedAgentList(
                groups = state.visibleGroups,
                selectedAgentId = state.selectedAgentId,
                selectedProviderId = state.selectedProviderId,
                onAgent = actions.onAgent,
                onDeleteAgent = actions.onDeleteAgent,
                onSelectProvider = actions.onSelectProvider,
                modifier = Modifier.weight(1f),
            )
        } else {
            FlatAgentList(
                agents = state.visibleAgents,
                selectedAgentId = state.selectedAgentId,
                onAgent = actions.onAgent,
                onDeleteAgent = actions.onDeleteAgent,
                modifier = Modifier.weight(1f),
            )
        }
        SidebarFooter(onHome = actions.onHome)
    }
}

@Composable
private fun DrawerActions(
    onCustomize: () -> Unit,
    onSettings: () -> Unit,
    onProcesses: () -> Unit,
    onNewAgent: () -> Unit,
    isNewAgentSelected: Boolean,
    isCustomizeSelected: Boolean,
    isSettingsSelected: Boolean,
    isProcessesSelected: Boolean,
) {
    AppItem(
        onClick = onNewAgent,
        state = AppItemState.withIcon(
            vector = Icons.Outlined.Add,
            text = stringResource(Res.string.new_agent),
            isSelected = isNewAgentSelected,
        )
    )
    AppItem(
        onClick = onCustomize,
        state = AppItemState.withIcon(
            vector = Icons.Outlined.Tune,
            text = stringResource(Res.string.customize),
            isSelected = isCustomizeSelected,
        )
    )
    AppItem(
        onClick = onSettings,
        state = AppItemState.withIcon(
            vector = Icons.Outlined.Settings,
            text = stringResource(Res.string.settings),
            isSelected = isSettingsSelected,
        )
    )
    AppItem(
        onClick = onProcesses,
        state = AppItemState.withIcon(
            vector = Icons.Outlined.Terminal,
            text = "Processes",
            isSelected = isProcessesSelected,
        )
    )
}

/** "Chats" label with a filter icon that opens the grouping, ordering and status menu. */
@Composable
private fun ChatsSectionHeader(
    state: DrawerState,
    actions: DrawerActions,
) {
    var isMenuOpen by remember { mutableStateOf(false) }
    fun pick(action: () -> Unit) {
        action()
        isMenuOpen = false
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 8.dp, top = 20.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "Chats",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        )
        Box {
            Icon(
                imageVector = Icons.Outlined.FilterList,
                contentDescription = "Group, order and filter chats",
                // Highlighted while a status filter hides some chats
                tint = if (state.statusFilter != ChatStatusFilter.All) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier
                    .clip(MaterialTheme.shapes.small)
                    .clickable { isMenuOpen = true }
                    .padding(4.dp)
                    .size(16.dp),
            )
            AppDropdownMenu(
                expanded = isMenuOpen,
                onDismissRequest = { isMenuOpen = false },
                modifier = Modifier.width(200.dp),
            ) {
                ChatMenuLabel("Grouping")
                MenuRow("Provider", state.isGrouped) { pick { actions.onGrouped(true) } }
                MenuRow("None", !state.isGrouped) { pick { actions.onGrouped(false) } }
                ChatMenuDivider()
                ChatMenuLabel("Ordering")
                ChatOrder.entries.forEach { order ->
                    MenuRow(order.label, state.order == order) { pick { actions.onOrder(order) } }
                }
                ChatMenuDivider()
                ChatMenuLabel("Status")
                ChatStatusFilter.entries.forEach { filter ->
                    MenuRow(filter.label, state.statusFilter == filter) { pick { actions.onStatusFilter(filter) } }
                }
            }
        }
    }
}

@Composable
private fun ChatMenuLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 2.dp),
    )
}

@Composable
private fun ChatMenuDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

@Composable
private fun SidebarFooter(onHome: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = AppVersion.NAME,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.ExitToApp,
            contentDescription = stringResource(Res.string.home),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier
                .clip(MaterialTheme.shapes.small)
                .clickable(onClick = onHome)
                .padding(4.dp)
                .size(16.dp),
        )
    }
}

@Composable
private fun FlatAgentList(
    agents: List<AgentDto>,
    selectedAgentId: String?,
    onAgent: (AgentDto) -> Unit,
    onDeleteAgent: (AgentDto) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (agents.isEmpty()) {
            item {
                AppItem(state = AppItemState.textOnly(stringResource(Res.string.no_agents)))
            }
        }
        items(agents, key = { it.id }) { agent ->
            AgentItem(
                agent = agent,
                isSelected = selectedAgentId == agent.id,
                onAgent = onAgent,
                onDelete = onDeleteAgent,
            )
        }
    }
}

@Composable
private fun ProviderGroupedAgentList(
    groups: List<ProviderGroup>,
    selectedAgentId: String?,
    selectedProviderId: String,
    onAgent: (AgentDto) -> Unit,
    onDeleteAgent: (AgentDto) -> Unit,
    onSelectProvider: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (groups.isEmpty()) {
            item {
                AppItem(state = AppItemState.textOnly(stringResource(Res.string.no_agents)))
            }
        }

        groups.forEach { group ->
            item(key = "header-${group.provider.id}") {
                ProviderSectionHeader(
                    group = group,
                    isSelected = group.provider.id.equals(selectedProviderId, ignoreCase = true),
                    onClick = { onSelectProvider(group.provider.id) },
                )
            }

            items(
                items = group.agents,
                key = { it.id },
            ) { agent ->
                AgentItem(
                    agent = agent,
                    isSelected = selectedAgentId == agent.id,
                    onAgent = onAgent,
                    onDelete = onDeleteAgent,
                )
            }

            item(key = "spacer-${group.provider.id}") {
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun ProviderSectionHeader(
    group: ProviderGroup,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    Text(
        text = "${group.provider.displayName} (${group.agents.size})",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = if (isSelected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
private fun AgentItem(
    agent: AgentDto,
    isSelected: Boolean,
    onAgent: (AgentDto) -> Unit,
    onDelete: (AgentDto) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()
    // First click arms the delete (icon turns red), second click deletes; leaving the row disarms it
    var isConfirming by remember { mutableStateOf(false) }
    LaunchedEffect(isHovered) { if (!isHovered) isConfirming = false }
    val leading = when (agent.status) {
        COMPLETED -> AppItemLeading.Image(Icons.Default.CheckCircleOutline)
        PENDING -> AppItemLeading.Loading(Icons.Default.CloudCircle)
        RUNNING -> AppItemLeading.Loading(Icons.Default.Circle)
        FAILED -> AppItemLeading.Image(Icons.Default.BuildCircle, tint = MaterialTheme.colorScheme.error)
        CANCELLED -> AppItemLeading.Image(Icons.Default.Cancel, tint = MaterialTheme.colorScheme.error)
        AWAITING_APPROVAL -> AppItemLeading.Image(Icons.Default.PauseCircleOutline, tint = MaterialTheme.colorScheme.primary)
    }
    AppItem(
        state = AppItemState(
            leading = leading,
            text = agent.title,
            isSelected = isSelected
        ),
        onClick = { onAgent(agent) },
        modifier = Modifier.hoverable(interaction),
        trailing = {
            // A running chat can't be deleted (stop it first), so no icon is offered
            if ((isHovered || isConfirming) && !agent.status.isActive) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = if (isConfirming) "Click again to delete" else "Delete chat",
                    tint = if (isConfirming) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(16.dp)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .clickable {
                            if (isConfirming) onDelete(agent) else isConfirming = true
                        },
                )
            }
        },
    )
}
