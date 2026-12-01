package org.enciyo.agentspawn.ui.features.chat

import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.Stable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.animation.*
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.enciyo.agentspawn.api.ContentPart


/** Chat animations are kept short so expanding rows and new messages feel instant. */
private const val FAST_ANIMATION_MS = 150

/** Larger than any single message; scrollBy only consumes what is left to the end. */
private const val SCROLL_TO_END_PX = 100_000f
internal val FastExpand = fadeIn(tween(FAST_ANIMATION_MS)) + expandVertically(tween(FAST_ANIMATION_MS))
internal val FastCollapse = fadeOut(tween(FAST_ANIMATION_MS)) + shrinkVertically(tween(FAST_ANIMATION_MS))

/**
 * Scroll position of the message list. Owned by the chat route so it survives the list leaving
 * composition (e.g. switching to Processes and back) instead of restarting at the top.
 */
@Stable
internal class MessageListState {
    val list = LazyListState()

    /** Follow new output only while the user is at the bottom. */
    var followBottom by mutableStateOf(true)
}

@Composable
internal fun ColumnScope.MessageScreenAnimatedVisibility(
    state: ChatUiState,
    listState: MessageListState,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        // Also visible right after sending, before the first streamed message arrives
        visible = state.isChatStarted || state.message.isLoading || state.message.status.isActive,
        enter = slideInVertically(tween(FAST_ANIMATION_MS)) { -it / 2 } +
            fadeIn(tween(FAST_ANIMATION_MS)) +
            expandVertically(tween(FAST_ANIMATION_MS), expandFrom = Alignment.Top),
        exit = ExitTransition.None,
        modifier = modifier
            .weight(1f)
    ) {
        MessageScreen(state = state.message, scrollState = listState)
    }
}

@Composable
private fun MessageScreen(
    state: MessageState,
    scrollState: MessageListState,
    modifier: Modifier = Modifier,
) {
    val listState = scrollState.list
    // Agent working → "Planning next moves"; only fetching history → "Loading conversation"
    val statusLine = when {
        state.status.isActive -> "Planning next moves"
        state.isLoading -> "Loading conversation"
        else -> null
    }
    // Top-down list (not reverseLayout): expanding a "Thought"/"Ran" row grows downward and its header stays put.
    // Follow new output only while the user is at the bottom, so reading older messages isn't interrupted.
    var followBottom by scrollState::followBottom
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            // The first value is emitted before the restored list is laid out; only real scroll ends count
            .drop(1)
            .filter { !it }
            .collect { followBottom = !listState.canScrollForward }
    }
    // Computed from state: layoutInfo still describes the previous frame when content changes
    val lastIndex = state.messages.size + (if (statusLine != null) 1 else 0) - 1
    // Jump to the last item, then scroll past its start: scrollBy stops at the list end, so a long
    // last message shows its end. (An Int.MAX_VALUE item offset overflowed and landed at the top.)
    suspend fun scrollToEnd() {
        if (!followBottom || lastIndex < 0) return
        // A freshly created list (e.g. back from Processes) has no layout yet and would ignore the scroll
        snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > lastIndex }
        listState.scrollToItem(lastIndex)
        listState.scrollBy(SCROLL_TO_END_PX)
    }
    val newest = state.messages.firstOrNull() // messages are newest-first
    LaunchedEffect(state.messages.size, newest, statusLine) { scrollToEnd() }
    // Content can grow after the scroll (markdown is parsed asynchronously, the pane animates in):
    // while following and the user isn't scrolling, keep re-pinning whenever the end moves out of view
    LaunchedEffect(listState, lastIndex) {
        snapshotFlow { listState.canScrollForward }
            .distinctUntilChanged()
            .filter { it && !listState.isScrollInProgress }
            .collect { scrollToEnd() }
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(top = 32.dp, bottom = 64.dp)
    ) {
        items(state.messages.asReversed()) { message ->
            Column(
                modifier = Modifier.animateItem(
                    fadeInSpec = tween(FAST_ANIMATION_MS),
                    placementSpec = tween(FAST_ANIMATION_MS),
                    fadeOutSpec = tween(FAST_ANIMATION_MS),
                ),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                message.parts.forEach { part ->
                    when (part) {
                        is ContentPart.UserQuery -> UserQueryPart(part.query)
                        is ContentPart.Thinking -> ThinkingPart(part.text)
                        is ContentPart.ToolCall -> ToolPart(part)

                        is ContentPart.Text -> TextPart(part.text)
                    }
                }
            }
        }
        // Replaces a full-screen spinner, so the chat is never blanked while loading
        if (statusLine != null) {
            item { ShimmerText(statusLine) }
        }
    }
}

/** Shimmering status line, e.g. "Planning next moves" while the agent is working. */
@Composable
private fun ShimmerText(text: String, modifier: Modifier = Modifier) {
    val base = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    val highlight = MaterialTheme.colorScheme.onSurface
    val shift by rememberInfiniteTransition(label = "planning").animateFloat(
        initialValue = -200f,
        targetValue = 400f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmer",
    )
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.bodyMedium.copy(
            brush = Brush.linearGradient(
                colors = listOf(base, highlight, base),
                start = Offset(shift, 0f),
                end = Offset(shift + 200f, 0f),
            )
        ),
    )
}

/** Shell input of a tool call, when its raw input has a `command` string. */
private data class ShellCommand(val command: String, val description: String?)

private fun ContentPart.ToolCall.shellCommand(): ShellCommand? = runCatching {
    val input = Json.parseToJsonElement(args).jsonObject
    val command = input["command"]?.jsonPrimitive?.contentOrNull ?: return null
    ShellCommand(command, input["description"]?.jsonPrimitive?.contentOrNull)
}.getOrNull()

/**
 * Collapsible "Ran <label>" row; expanded it shows a terminal-like block.
 * Shell calls render `$ command` followed by the output, other tools their input and result.
 */
@Composable
private fun ToolPart(part: ContentPart.ToolCall) {
    val shell = remember(part.args) { part.shellCommand() }
    val isRunning = part.result == null
    var isExpanded by remember { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        CollapsibleHeader(
            verb = if (isRunning) "Running" else "Ran",
            detail = shell?.description ?: shell?.command ?: part.name,
            isExpanded = isExpanded,
            onToggle = { isExpanded = !isExpanded },
        )
        AnimatedVisibility(isExpanded, enter = FastExpand, exit = FastCollapse) {
            TerminalBlock(
                text = buildAnnotatedString {
                    if (shell != null) {
                        withStyle(SpanStyle(color = muted)) { append("$ ") }
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface)) { append(shell.command) }
                    } else {
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface)) { append(part.args) }
                    }
                    part.result?.stripCodeFence()?.takeIf { it.isNotBlank() }?.let {
                        withStyle(SpanStyle(color = muted)) { append("\n" + it) }
                    }
                },
            )
        }
    }
}

/** Agents may wrap tool output in a markdown fence (```console … ```); the block is already code-styled. */
private fun String.stripCodeFence(): String {
    val trimmed = trim()
    if (!trimmed.startsWith("```")) return trimmed
    return trimmed.substringAfter('\n', "").removeSuffix("```").trimEnd()
}

@Composable
private fun TerminalBlock(text: AnnotatedString) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .border(shape = MaterialTheme.shapes.small)
            .heightIn(max = 240.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        SelectionContainer {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        }
    }
}

@Composable
/** Agent replies are markdown (headings, lists, tables, code), so they are rendered rather than shown raw. */
private fun TextPart(text: String) {
    SelectionContainer {
        Markdown(
            content = text,
            colors = markdownColor(text = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)),
            typography = markdownTypography(
                text = MaterialTheme.typography.bodyMedium,
                paragraph = MaterialTheme.typography.bodyMedium,
                h1 = MaterialTheme.typography.titleLarge,
                h2 = MaterialTheme.typography.titleMedium,
                h3 = MaterialTheme.typography.titleSmall,
            ),
        )
    }
}

@Composable
private fun UserQueryPart(
    text: String,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .border()
            .padding(16.dp)
    ) {
        SelectionContainer {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

/** "Ran …" / "Thought …" row: verb in the primary text color, detail muted, chevron toggles the body. */
@Composable
private fun CollapsibleHeader(
    verb: String,
    detail: String,
    isExpanded: Boolean,
    onToggle: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onToggle)
            .padding(vertical = 2.dp),
    ) {
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface)) { append(verb) }
                if (detail.isNotBlank()) withStyle(SpanStyle(color = muted)) { append(" $detail") }
            },
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(
            imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            tint = muted,
            modifier = Modifier.size(16.dp),
            contentDescription = null,
        )
    }
}

/** ACP gives no thinking duration, so short thoughts read "briefly" and longer ones just "Thought". */
private const val BRIEF_THOUGHT_CHARS = 300

@Composable
private fun ThinkingPart(text: String) {
    var isExpanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        CollapsibleHeader(
            verb = "Thought",
            detail = if (text.length <= BRIEF_THOUGHT_CHARS) "briefly" else "",
            isExpanded = isExpanded,
            onToggle = { isExpanded = !isExpanded },
        )
        AnimatedVisibility(isExpanded, enter = FastExpand, exit = FastCollapse) {
            SelectionContainer {
                Text(
                    text = text.trim(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}


