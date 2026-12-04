package org.enciyo.agentspawn.cli.acp

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.client.ClientSession
import com.agentclientprotocol.common.Event
import com.agentclientprotocol.common.SessionCreationParameters
import com.agentclientprotocol.model.Cost
import com.agentclientprotocol.model.McpServer
import com.agentclientprotocol.rpc.ACPJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import org.enciyo.agentspawn.api.AgentStreamEvent
import org.enciyo.agentspawn.api.AgentUsage
import org.enciyo.agentspawn.api.acp.SessionUpdate
import org.enciyo.agentspawn.cli.ProcessLauncher
import org.enciyo.agentspawn.features.auth.currentUserOrNull
import com.agentclientprotocol.model.ContentBlock as AcpContentBlock
import com.agentclientprotocol.model.SessionUpdate as AcpSessionUpdate

/** Runs one ACP agent CLI; every call starts its own agent process. */
@OptIn(UnstableApi::class)
class AcpAgent(
    private val command: String,
    private val launcher: ProcessLauncher,
    /** Read per session: each user has its own MCP config. */
    private val mcpServers: suspend () -> JsonArray = { JsonArray(emptyList()) },
) {

    fun prompt(
        cwd: String,
        sessionId: String?,
        prompt: String,
        model: String,
        onSession: suspend (String) -> Unit = {},
        onUsage: suspend (AgentUsage) -> Unit = {},
    ): Flow<AgentStreamEvent> = channelFlow {
        val forward: suspend (AcpSessionUpdate) -> Unit = { update -> update.toAppUpdate()?.let { send(AgentStreamEvent.Update(it)) } }
        withSession(cwd, sessionId, model, onUpdate = forward) { connection, session ->
            onSession(session.sessionId.value)
            send(AgentStreamEvent.TurnStarted)
            send(AgentStreamEvent.Update(SessionUpdate.UserMessageChunk(textBlock(prompt))))
            // The agent reports a turn's cost in `usage_update` while it runs; the last value wins.
            // claude-agent-acp sends the SDK's `total_cost_usd`, which counts from process start (the CLI saves but
            // never restores it on resume), and every turn runs in its own process, so it is this turn's cost alone.
            var turnCost: Cost? = null
            connection.sendPrompt(session, prompt) { event ->
                when (event) {
                    is Event.SessionUpdateEvent -> {
                        (event.update as? AcpSessionUpdate.UsageUpdate)?.cost?.let { turnCost = it }
                        forward(event.update)
                    }

                    is Event.PromptResponseEvent -> {
                        // Enum names are the wire names upper-cased: END_TURN → "end_turn"
                        send(AgentStreamEvent.TurnEnded(event.response.stopReason.name.lowercase()))
                        toAgentUsage(event.response.usage, turnCost)?.let { onUsage(it) }
                    }
                }
            }
        }
    }

    suspend fun history(cwd: String, sessionId: String): List<SessionUpdate> {
        val updates = mutableListOf<SessionUpdate>()
        connect(cwd, onUpdate = { update -> update.toAppUpdate()?.let { updates += it } }) { connection ->
            connection.loadSession(sessionId, sessionParameters(cwd))
        }
        return updates
    }

    suspend fun ask(cwd: String, prompt: String, model: String = ""): String {
        val answer = StringBuilder()
        withSession(cwd, sessionId = null, model) { connection, session ->
            connection.sendPrompt(session, prompt) { event ->
                when (val update = (event as? Event.SessionUpdateEvent)?.update) {
                    is AcpSessionUpdate.AgentMessageChunk -> answer.append((update.content as? AcpContentBlock.Text)?.text.orEmpty())
                    // Only the text after the last tool call is the answer
                    is AcpSessionUpdate.ToolCall -> answer.clear()
                    else -> Unit
                }
            }
        }
        return answer.toString().trim()
    }

    suspend fun models(cwd: String): List<String> =
        connect(cwd) { connection -> connection.openSession(cwd, sessionId = null).modelNames() }

    private suspend fun <T> connect(
        cwd: String,
        onUpdate: suspend (AcpSessionUpdate) -> Unit = {},
        block: suspend (AcpConnection) -> T,
    ): T = AcpConnection.start(launcher, currentUserOrNull(), command, cwd, onUpdate).use { block(it) }

    /** Connects, opens (or resumes) a session and selects [model] before running [block]. */
    private suspend fun <T> withSession(
        cwd: String,
        sessionId: String?,
        model: String,
        onUpdate: suspend (AcpSessionUpdate) -> Unit = {},
        block: suspend (AcpConnection, ClientSession) -> T,
    ): T = connect(cwd, onUpdate) { connection ->
        val session = connection.openSession(cwd, sessionId)
        session.selectModel(model)
        block(connection, session)
    }

    /** Resumes [sessionId] when given; a session the agent can't load is replaced with a new one. */
    private suspend fun AcpConnection.openSession(cwd: String, sessionId: String?): ClientSession {
        val parameters = sessionParameters(cwd)
        if (sessionId != null) {
            runCatching { loadSession(sessionId, parameters) }
                .onSuccess { return it }
                .onFailure { println("[ACP] session/load failed for $sessionId: ${it.message}") }
        }
        return newSession(parameters)
    }

    private suspend fun AcpConnection.sendPrompt(session: ClientSession, text: String, onEvent: suspend (Event) -> Unit) =
        run { session.prompt(listOf(AcpContentBlock.Text(text))).collect { onEvent(it) } }

    private suspend fun sessionParameters(cwd: String) =
        SessionCreationParameters(cwd = cwd, mcpServers = ACPJson.decodeFromJsonElement(ListSerializer(McpServer.serializer()), mcpServers()))
}
