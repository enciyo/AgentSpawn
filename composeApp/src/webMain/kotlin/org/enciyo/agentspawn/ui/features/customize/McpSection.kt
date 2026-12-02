package org.enciyo.agentspawn.ui.features.customize

import agentspawn.composeapp.generated.resources.Res
import agentspawn.composeapp.generated.resources.customize_mcp_json_placeholder
import agentspawn.composeapp.generated.resources.customize_mcp_save
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.enciyo.agentspawn.api.McpConnectionState
import org.enciyo.agentspawn.api.McpServerConfig
import org.enciyo.agentspawn.api.McpStatusDto
import org.enciyo.agentspawn.api.McpToolDto
import org.enciyo.agentspawn.ui.design.AppPalette
import org.enciyo.agentspawn.ui.design.AppPillTabs
import org.enciyo.agentspawn.ui.design.AppPrimaryButton
import org.enciyo.agentspawn.ui.design.AppSecondaryButton
import org.enciyo.agentspawn.ui.features.components.AppTextField
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun McpSection(
    state: CustomizeUiState,
    viewModel: CustomizeViewModel,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.isLoading) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
            return@Column
        }
        if (state.showJsonEditor) {
            McpJsonEditor(
                state = state,
                onJsonChange = viewModel::onMcpJsonChange,
                onSave = viewModel::saveMcp,
            )
        } else {
            McpServerList(
                state = state,
                onAdd = viewModel::onAddServerClick,
                onToggle = viewModel::onServerExpandToggle,
                onReload = viewModel::checkServer,
                onEdit = viewModel::onEditServerClick,
                onDelete = viewModel::deleteServer,
            )
        }
        state.errorMessage?.let { error ->
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Text(
            text = if (state.showJsonEditor) "Back to list" else "Edit JSON",
            style = MaterialTheme.typography.bodySmall,
            color = AppPalette.TextMuted,
            modifier = Modifier.clickable(onClick = viewModel::onJsonEditorToggle),
        )
    }

    state.serverForm?.let { form ->
        McpServerDialog(
            form = form,
            isSaving = state.isSaving,
            errorMessage = state.errorMessage,
            onChange = viewModel::onServerFormChange,
            onSubmit = viewModel::submitServerForm,
            onDismiss = viewModel::onServerFormDismiss,
        )
    }
}

@Composable
private fun McpServerList(
    state: CustomizeUiState,
    onAdd: () -> Unit,
    onToggle: (String) -> Unit,
    onReload: (String) -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    ListCard {
        state.servers.entries.forEachIndexed { index, (name, server) ->
            if (index > 0) HorizontalDivider(color = AppPalette.Hairline)
            McpServerRow(
                name = name,
                server = server,
                status = state.statuses[name] ?: McpServerStatus(),
                expanded = name in state.expandedServers,
                onToggle = { onToggle(name) },
                onReload = { onReload(name) },
                onEdit = { onEdit(name) },
                onDelete = { onDelete(name) },
            )
        }
    }
    ListCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onAdd)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Text("New MCP Server", style = MaterialTheme.typography.bodyMedium)
            Text(
                text = "Add a Custom MCP Server",
                style = MaterialTheme.typography.bodySmall,
                color = AppPalette.TextMuted,
            )
        }
    }
}

@Composable
private fun McpServerRow(
    name: String,
    server: McpServerConfig,
    status: McpServerStatus,
    expanded: Boolean,
    onToggle: () -> Unit,
    onReload: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val result = status.result
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StatusDot(status)
            Column(modifier = Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = statusSummary(server, status),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (result?.state == McpConnectionState.FAILED) {
                        MaterialTheme.colorScheme.error
                    } else {
                        AppPalette.TextMuted
                    },
                    maxLines = 2,
                )
            }
            if (server.url != null) {
                RowAction("Reload", AppPalette.TextMuted, onReload)
            }
            RowAction("Edit", AppPalette.TextMuted, onEdit)
            RowAction("Delete", MaterialTheme.colorScheme.error, onDelete)
        }
        if (expanded) McpServerDetails(server, result)
    }
}

@Composable
private fun StatusDot(status: McpServerStatus) {
    val color = when {
        status.isChecking -> AppPalette.Accent
        status.result?.state == McpConnectionState.CONNECTED -> AppPalette.Success
        status.result?.state == McpConnectionState.FAILED -> AppPalette.Error
        else -> AppPalette.TextMuted
    }
    Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
}

private fun statusSummary(server: McpServerConfig, status: McpServerStatus): String {
    val result = status.result
    return when {
        status.isChecking -> "Checking..."
        result?.state == McpConnectionState.CONNECTED -> {
            val version = listOfNotNull(result.serverName, result.serverVersion).joinToString(" ")
            "Connected · ${result.tools.size} tools" + if (version.isNotEmpty()) " · $version" else ""
        }
        result?.state == McpConnectionState.FAILED -> result.error ?: "Connection failed"
        else -> server.url ?: listOfNotNull(server.command).plus(server.args).joinToString(" ")
    }
}

@Composable
private fun RowAction(text: String, color: Color, onClick: () -> Unit) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = color,
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun McpServerDetails(server: McpServerConfig, result: McpStatusDto?) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 36.dp, end = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        server.url?.let { DetailLine("URL", it) }
        if (server.headers.isNotEmpty()) {
            // Values stay hidden: they are usually tokens
            DetailLine("Headers", server.headers.keys.joinToString(", "))
        }
        val tools = result?.tools.orEmpty()
        if (result?.state == McpConnectionState.CONNECTED && tools.isEmpty()) {
            DetailLine("Tools", "none")
        }
        tools.forEach { McpToolItem(it) }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Text(
        text = "$label: $value",
        style = MaterialTheme.typography.bodySmall,
        color = AppPalette.TextMuted,
    )
}

@Composable
private fun McpToolItem(tool: McpToolDto) {
    var showSchema by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(tool.name, style = MaterialTheme.typography.bodyMedium)
        tool.description?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = AppPalette.TextMuted, maxLines = 3)
        }
        tool.inputSchema?.let { schema ->
            RowAction(if (showSchema) "Hide schema" else "Schema", AppPalette.Accent) { showSchema = !showSchema }
            if (showSchema) {
                Text(
                    text = schemaJson.encodeToString(JsonElement.serializer(), schema),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .background(AppPalette.Background)
                        .padding(8.dp),
                )
            }
        }
    }
}

private val schemaJson = Json { prettyPrint = true }

@Composable
private fun ListCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(AppPalette.Raised),
    ) {
        content()
    }
}

@Composable
private fun McpServerDialog(
    form: McpServerForm,
    isSaving: Boolean,
    errorMessage: String?,
    onChange: (McpServerForm) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .clip(MaterialTheme.shapes.large)
                .background(AppPalette.Raised)
                .border(1.dp, AppPalette.Hairline, MaterialTheme.shapes.large)
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(if (form.isEditing) "Edit MCP server" else "Add New MCP server", style = MaterialTheme.typography.titleMedium)
            HorizontalDivider(color = AppPalette.Hairline)

            FormRow("Name") {
                FormField(form.name, "Name", enabled = !form.isEditing) { onChange(form.copy(name = it)) }
            }
            FormRow("Type") {
                AppPillTabs(
                    tabs = listOf("URL", "Command"),
                    selectedIndex = if (form.isUrl) 0 else 1,
                    onSelect = { onChange(form.copy(isUrl = it == 0)) },
                )
            }
            if (form.isUrl) {
                FormRow("Server URL") {
                    FormField(form.url, "https://example.com/mcp") { onChange(form.copy(url = it)) }
                }
                HeaderRows(form = form, onChange = onChange)
            } else {
                FormRow("Command") {
                    FormField(form.command, "npx") { onChange(form.copy(command = it)) }
                }
                FormRow("Arguments") {
                    FormField(form.args, "-y some-mcp-server") { onChange(form.copy(args = it)) }
                }
            }

            errorMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            HorizontalDivider(color = AppPalette.Hairline)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                AppSecondaryButton(text = "Cancel", onClick = onDismiss)
                AppPrimaryButton(
                    text = if (form.isEditing) "Save" else "Add MCP",
                    onClick = onSubmit,
                    enabled = form.canSubmit,
                    isLoading = isSaving,
                )
            }
        }
    }
}

@Composable
private fun HeaderRows(
    form: McpServerForm,
    onChange: (McpServerForm) -> Unit,
) {
    fun update(index: Int, row: HeaderRow) =
        onChange(form.copy(headers = form.headers.mapIndexed { i, old -> if (i == index) row else old }))

    FormRow("HTTP headers") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            form.headers.forEachIndexed { index, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FormField(row.key, "Key", Modifier.weight(1f)) { update(index, row.copy(key = it)) }
                    FormField(row.value, "Value", Modifier.weight(1f)) { update(index, row.copy(value = it)) }
                }
            }
            Text(
                text = "+ Add header",
                style = MaterialTheme.typography.bodySmall,
                color = AppPalette.TextMuted,
                modifier = Modifier.clickable { onChange(form.copy(headers = form.headers + HeaderRow())) },
            )
        }
    }
}

@Composable
private fun FormRow(label: String, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.Top) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(110.dp).padding(top = 10.dp),
        )
        Box(modifier = Modifier.weight(1f)) { content() }
    }
}

@Composable
private fun FormField(
    value: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onValueChange: (String) -> Unit,
) {
    AppTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = placeholder,
        isEnabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, AppPalette.Border, MaterialTheme.shapes.small),
    )
}

@Composable
private fun McpJsonEditor(
    state: CustomizeUiState,
    onJsonChange: (String) -> Unit,
    onSave: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppTextField(
            value = state.mcpJson,
            onValueChange = onJsonChange,
            placeholder = stringResource(Res.string.customize_mcp_json_placeholder),
            line = 18,
            visualTransformation = rememberJsonSyntaxHighlightTransformation(),
            modifier = Modifier
                .fillMaxWidth()
                .height(360.dp)
                .border(
                    width = 1.dp,
                    color = if (state.isMcpJsonValid) {
                        MaterialTheme.colorScheme.outlineVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    shape = MaterialTheme.shapes.medium,
                )
                .padding(8.dp),
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            AppPrimaryButton(
                text = stringResource(Res.string.customize_mcp_save),
                onClick = onSave,
                enabled = state.canSave,
                isLoading = state.isSaving,
            )
        }
    }
}
