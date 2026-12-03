package org.enciyo.agentspawn.ui.features.chat

import org.enciyo.agentspawn.ui.design.AppPrimaryButton
import org.enciyo.agentspawn.ui.design.AppSecondaryButton
import androidx.compose.animation.*
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import org.enciyo.agentspawn.api.AgentDto
import org.enciyo.agentspawn.api.AgentStatus
import org.enciyo.agentspawn.ui.design.DrawerTokens
import org.enciyo.agentspawn.ui.features.components.DisplayScreen
import org.enciyo.agentspawn.ui.features.customize.CustomizeScreen
import org.enciyo.agentspawn.ui.features.accounts.SettingsScreen
import org.enciyo.agentspawn.ui.features.processes.ProcessesScreen
import androidx.lifecycle.compose.LifecycleStartEffect
import org.koin.compose.viewmodel.koinViewModel


data class DrawerActions(
    val onAgent: (AgentDto) -> Unit,
    val onDeleteAgent: (AgentDto) -> Unit,
    val onHome: () -> Unit,
    val onCustomize: () -> Unit,
    val onSettings: () -> Unit,
    val onProcesses: () -> Unit,
    val onNewAgent: () -> Unit,
    val onSelectProvider: (String) -> Unit,
    val onGrouped: (Boolean) -> Unit,
    val onOrder: (ChatOrder) -> Unit,
    val onStatusFilter: (ChatStatusFilter) -> Unit,
)

data class InputActions(
    val onInputChange: (String) -> Unit,
    val onSendMessage: () -> Unit,
)

@Composable
fun ChatRoute(
    initialChatId: String? = null,
    viewModel: ChatViewModel = koinViewModel(),
    onSnackMessage: (String) -> Unit,
    onHome: () -> Unit,
) {
    val state by viewModel.state.collectAsState()

    LaunchedEffect(initialChatId) { viewModel.openChatFromUrl(initialChatId) }
    // The address bar follows the open chat, so the link can be copied and a reload keeps the chat
    LaunchedEffect(state.drawer.selectedAgentId) { showChatInUrl(state.drawer.selectedAgentId) }

    // Agent list polling stops when the tab is hidden (lifecycle STOP)
    LifecycleStartEffect(viewModel) {
        viewModel.onVisibilityChanged(true)
        onStopOrDispose { viewModel.onVisibilityChanged(false) }
    }

    LaunchedEffect(Unit) {
        viewModel.event.collect { event ->
            when (event) {
                is ChatEvent.NavigateToHome -> onHome()
                is ChatEvent.ShowError -> onSnackMessage(event.message)
            }
        }
    }

    val drawerActions = remember(viewModel) {
        DrawerActions(
            onAgent = viewModel::onAgent,
            onDeleteAgent = viewModel::onDeleteAgent,
            onHome = viewModel::onHome,
            onCustomize = viewModel::onCustomize,
            onSettings = viewModel::onSettings,
            onProcesses = viewModel::onProcesses,
            onNewAgent = viewModel::onNewAgent,
            onSelectProvider = viewModel::onSelectProvider,
            onGrouped = viewModel::onGrouped,
            onOrder = viewModel::onOrder,
            onStatusFilter = viewModel::onStatusFilter,
        )
    }
    val inputActions = remember(viewModel) {
        InputActions(
            onInputChange = viewModel::onInputChange,
            onSendMessage = viewModel::onSendMessage,
        )
    }
    val statusLineActions = remember(viewModel) {
        StatusLineActions(
            onSelectRepo = viewModel::onSelectRepo,
            onToggleScratch = viewModel::onToggleScratch,
            onSearchRepo = viewModel::onSearchRepo,
            onExpandRepo = viewModel::onExpandRepo,
            onSelectBranch = viewModel::onSelectBranch,
            onSearchBranch = viewModel::onSearchBranch,
            onExpandBranch = viewModel::onExpandBranch,
            onChangeTargetBranch = viewModel::onChangeTargetBranch,
            onSelectProvider = viewModel::onSelectProviderByDisplayName,
            onSelectModel = viewModel::onSelectModel,
            onSearchModel = viewModel::onSearchModel,
            onSendMessage = viewModel::onSendMessage,
            onCancelAgent = viewModel::onCancelAgent,
            onToggleAutoCommit = viewModel::onToggleAutoCommit,
        )
    }

    ChatScreen(
        state = state,
        drawerActions = drawerActions,
        inputActions = inputActions,
        statusLineActions = statusLineActions,
        onApprove = viewModel::onApproveAgent,
        onToggleDiff = viewModel::onToggleDiffExpanded,
        onReject = viewModel::onCancelAgent,
    )
}

@Composable
internal fun Modifier.border(
    shape: Shape = MaterialTheme.shapes.medium,
    backgroundColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant
) = this
    .clip(shape = shape)
    .background(color = backgroundColor, shape = shape)
    .border(width = 1.dp, color = borderColor, shape = shape)

@Composable
fun ChatScreen(
    state: ChatUiState,
    drawerActions: DrawerActions,
    inputActions: InputActions,
    statusLineActions: StatusLineActions,
    onApprove: () -> Unit,
    onToggleDiff: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isExpanded by remember { mutableStateOf(true) }

    val alignmentBias by animateFloatAsState(
        targetValue = if (state.isChatStarted) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "layout_move"
    )

    DisplayScreen { isDesktop ->

        val animStartPadding by animateDpAsState(
            targetValue = if (isDesktop) if (isExpanded) DrawerTokens.Width else DrawerTokens.MinWidth else 0.dp
        )
        val animEndPadding by animateDpAsState(
            targetValue = if (isDesktop) if (isExpanded) 0.dp else DrawerTokens.MinWidth else 0.dp
        )

        // Kept outside the pane switch so the message list keeps its scroll position; a new chat starts fresh
        val messageListState = remember(state.drawer.selectedAgentId) { MessageListState() }

        Row(
            modifier = modifier
                .padding(start = animStartPadding, end = animEndPadding)
                .fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(vertical = 16.dp, horizontal = 32.dp),
                contentAlignment = when (state.mainPane) {
                    MainPane.Chat -> BiasAlignment(0f, alignmentBias)
                    MainPane.Customize -> Alignment.TopCenter
                    MainPane.Settings -> Alignment.TopCenter
                    MainPane.Processes -> Alignment.TopCenter
                },
            ) {
                when (state.mainPane) {
                    MainPane.Customize -> CustomizeScreen()
                    MainPane.Settings -> SettingsScreen()
                    MainPane.Processes -> ProcessesScreen()
                    MainPane.Chat -> {
                        Column(
                            modifier = Modifier.widthIn(min = 200.dp, max = 720.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            MessageScreenAnimatedVisibility(state, messageListState)
                            AnimatedVisibility(visible = state.message.status == AgentStatus.AWAITING_APPROVAL) {
                                ApprovalCard(
                                    state = state.message,
                                    onApprove = onApprove,
                                    onToggleDiff = onToggleDiff,
                                    onReject = onReject,
                                )
                            }
                            ContextSelector(
                                state = state.input,
                                actions = statusLineActions,
                                selectedProvider = state.drawer.selectedProvider.displayName,
                                providers = state.drawer.selectableProviderNames,
                                isChatStarted = state.isChatStarted,
                                isLoading = state.message.isLoading ||
                                    state.message.status.isActive ||
                                    state.input.isPending ||
                                    !state.input.isEnabled,
                                modifier = Modifier.align(Alignment.Start).padding(bottom = 6.dp),
                            )
                            Column(
                                modifier = Modifier.border(
                                    shape = RoundedCornerShape(16.dp),
                                    backgroundColor = MaterialTheme.colorScheme.surfaceContainer,
                                ).padding(bottom = 6.dp)
                            ) {
                                InputScreen(
                                    state = state.input,
                                    actions = inputActions,
                                    focusKey = state.drawer.selectedAgentId,
                                )
                                StatusLine(
                                    state = state.input,
                                    actions = statusLineActions,
                                    selectedProvider = state.drawer.selectedProvider.displayName,
                                    providers = state.drawer.selectableProviderNames,
                                    isChatStarted = state.isChatStarted,
                                    isChatRunning = state.message.status.isActive,
                                    isLoading = state.message.isLoading ||
                                        state.message.status.isActive ||
                                        state.input.isPending ||
                                        !state.input.isEnabled,
                                    usage = state.message.usage,
                                )
                            }
                        }
                    }
                }
            }
        }

        Sidebar(
            isExpanded = isExpanded,
            onToggle = { isExpanded = !isExpanded },
        ) {
            DrawerContent(
                state = state.drawer,
                actions = drawerActions,
                isCustomizeSelected = state.mainPane == MainPane.Customize,
                isSettingsSelected = state.mainPane == MainPane.Settings,
                isProcessesSelected = state.mainPane == MainPane.Processes,
            )
        }
    }
}

@Composable
private fun ApprovalCard(
    state: MessageState,
    onApprove: () -> Unit,
    onToggleDiff: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .border(
                shape = MaterialTheme.shapes.medium,
                backgroundColor = MaterialTheme.colorScheme.surfaceContainer,
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Changes ready for review (Auto-PR is off)",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppSecondaryButton(
                    text = if (state.isDiffExpanded) "Hide Diff" else "Review Diff",
                    onClick = onToggleDiff,
                )
                AppSecondaryButton(
                    text = "Reject",
                    onClick = onReject,
                    contentColor = MaterialTheme.colorScheme.error,
                )
                AppPrimaryButton(
                    text = "Approve & PR",
                    onClick = onApprove,
                    isLoading = state.isApproving,
                )
            }
        }
        AnimatedVisibility(visible = state.isDiffExpanded, enter = FastExpand, exit = FastCollapse) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
                    .background(
                        color = MaterialTheme.colorScheme.surface,
                        shape = MaterialTheme.shapes.small,
                    )
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = MaterialTheme.shapes.small,
                    )
                    .padding(8.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (state.isDiffLoading) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally).padding(16.dp))
                } else {
                    Text(
                        text = state.diff?.ifBlank { "No changes detected." } ?: "No changes detected.",
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}
