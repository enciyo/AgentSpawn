package org.enciyo.agentspawn.cli.acp

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.common.ClientSessionOperations
import com.agentclientprotocol.model.PermissionOption
import com.agentclientprotocol.model.PermissionOptionKind
import com.agentclientprotocol.model.RequestPermissionOutcome
import com.agentclientprotocol.model.RequestPermissionResponse
import com.agentclientprotocol.model.SessionUpdate
import kotlinx.serialization.json.JsonElement

/**
 * Handles agent → client calls. No user is there to ask: every tool call is allowed, preferring "always" so the
 * agent stops asking. Updates outside a prompt turn (e.g. `session/load` replay) go to [onUpdate].
 */
@OptIn(UnstableApi::class)
internal class AutoApprovingOperations(
    private val onUpdate: suspend (SessionUpdate) -> Unit,
) : ClientSessionOperations {

    override suspend fun requestPermissions(
        toolCall: SessionUpdate.ToolCallUpdate,
        permissions: List<PermissionOption>,
        _meta: JsonElement?,
    ): RequestPermissionResponse {
        val option = PERMISSION_PREFERENCE.firstNotNullOfOrNull { kind -> permissions.firstOrNull { it.kind == kind } }
            ?: permissions.firstOrNull()
        val outcome = option?.let { RequestPermissionOutcome.Selected(it.optionId) } ?: RequestPermissionOutcome.Cancelled
        return RequestPermissionResponse(outcome)
    }

    override suspend fun notify(notification: SessionUpdate, _meta: JsonElement?) = onUpdate(notification)

    private companion object {
        val PERMISSION_PREFERENCE = listOf(PermissionOptionKind.ALLOW_ALWAYS, PermissionOptionKind.ALLOW_ONCE)
    }
}
