package org.enciyo.agentspawn.ui.features.processes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.enciyo.agentspawn.api.ProcessDto
import org.enciyo.agentspawn.api.SystemStatsDto
import org.enciyo.agentspawn.ui.features.chat.border
import kotlin.math.roundToInt
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Clock

private const val REFRESH_INTERVAL_MS = 3_000L

/** Live list of processes running under the server: agent sessions, leftover shells, dev servers agents started. */
@Composable
fun ProcessesScreen(
    modifier: Modifier = Modifier,
    viewModel: ProcessesViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsState()

    // Polls only while the pane is on screen
    LaunchedEffect(Unit) {
        while (true) {
            viewModel.refresh()
            delay(REFRESH_INTERVAL_MS)
        }
    }

    Column(
        modifier = modifier.widthIn(min = 200.dp, max = 720.dp).fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text = "Processes", style = MaterialTheme.typography.headlineSmall)
        Text(
            text = "Running under the server · refreshes every ${REFRESH_INTERVAL_MS / 1000}s",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        state.stats?.let { SystemStatsRow(it) }
        state.errorMessage?.let {
            Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        when {
            state.isLoading -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            state.rows.isEmpty() -> Text(
                text = "Nothing running.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> LazyColumn {
                items(state.rows, key = { it.process.pid }) { row ->
                    ProcessItem(
                        row = row,
                        isConfirming = state.confirmingPid == row.process.pid,
                        onStop = { viewModel.onStop(row.process.pid) },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }
        }
    }
}

@Composable
private fun ProcessItem(
    row: ProcessRow,
    isConfirming: Boolean,
    onStop: () -> Unit,
) {
    val process = row.process
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var isExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (row.depth * 20).dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f).clickable { isExpanded = !isExpanded },
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // Long command lines collapse to one line; click to see all of it
            Text(
                text = process.command,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                maxLines = if (isExpanded) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = process.meta(),
                style = MaterialTheme.typography.labelSmall,
                color = muted,
            )
        }
        Text(
            text = if (isConfirming) "Confirm" else "Stop",
            style = MaterialTheme.typography.labelMedium,
            color = if (isConfirming) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.error,
            modifier = Modifier
                .clip(MaterialTheme.shapes.small)
                .background(
                    if (isConfirming) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f)
                )
                .clickable(onClick = onStop)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/** "PID 123 · 4m ago · CPU 2.1s" */
private fun ProcessDto.meta(): String = listOfNotNull(
    "PID $pid",
    startedAt?.let { "${elapsed(it)} ago" },
    cpuMillis?.let { "CPU ${(it / 100) / 10.0}s" },
).joinToString(" · ")

private fun elapsed(startedAt: Long): String {
    val seconds = ((Clock.System.now().toEpochMilliseconds() - startedAt) / 1000).coerceAtLeast(0)
    return when {
        seconds < 60 -> "${seconds}s"
        seconds < 3600 -> "${seconds / 60}m"
        seconds < 86_400 -> "${seconds / 3600}h"
        else -> "${seconds / 86_400}d"
    }
}

/** Three equal boxes: CPU, memory, disk usage in percent with a thin usage bar. */
@Composable
private fun SystemStatsRow(stats: SystemStatsDto) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StatBox(
            label = "CPU",
            percent = stats.cpuPercent,
            detail = "${stats.cpuCores} cores",
            modifier = Modifier.weight(1f),
        )
        StatBox(
            label = "Memory",
            percent = percentOf(stats.memoryUsedBytes, stats.memoryTotalBytes),
            detail = "${gigabytes(stats.memoryUsedBytes)} / ${gigabytes(stats.memoryTotalBytes)} GB",
            modifier = Modifier.weight(1f),
        )
        StatBox(
            label = "Disk",
            percent = percentOf(stats.diskUsedBytes, stats.diskTotalBytes),
            detail = "${gigabytes(stats.diskUsedBytes)} / ${gigabytes(stats.diskTotalBytes)} GB",
            modifier = Modifier.weight(1f),
        )
    }
}

/** Usage at or above this turns the bar red. */
private const val HIGH_USAGE_PERCENT = 90.0

@Composable
private fun StatBox(
    label: String,
    percent: Double?,
    detail: String,
    modifier: Modifier = Modifier,
) {
    val isHigh = (percent ?: 0.0) >= HIGH_USAGE_PERCENT
    Column(
        modifier = modifier
            .border(shape = MaterialTheme.shapes.medium)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            // CPU has no value until the second sample
            text = percent?.let { "${it.roundToInt()}%" } ?: "—",
            style = MaterialTheme.typography.headlineSmall,
            color = if (isHigh) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        LinearProgressIndicator(
            progress = { ((percent ?: 0.0) / 100).toFloat().coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
            color = if (isHigh) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
            drawStopIndicator = {},
        )
        Text(text = detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun percentOf(used: Long, total: Long): Double? =
    if (total > 0) used * 100.0 / total else null

/** One decimal, e.g. 3.1 */
private fun gigabytes(bytes: Long): String {
    val tenths = (bytes / 1_073_741_824.0 * 10).roundToInt()
    return "${tenths / 10}.${tenths % 10}"
}
