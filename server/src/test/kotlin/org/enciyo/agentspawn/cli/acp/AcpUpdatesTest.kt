package org.enciyo.agentspawn.cli.acp

import com.agentclientprotocol.model.Cost
import com.agentclientprotocol.model.Usage
import org.enciyo.agentspawn.api.AgentUsage
import org.enciyo.agentspawn.api.acp.ContentBlock
import org.enciyo.agentspawn.api.acp.SessionUpdate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.agentclientprotocol.model.ContentBlock as AcpContentBlock
import com.agentclientprotocol.model.SessionUpdate as AcpSessionUpdate

class AcpUpdatesTest {

    @Test
    fun `usage is null without tokens and without a USD cost`() {
        assertNull(toAgentUsage(tokens = null, cost = Cost(amount = 1.5, currency = "EUR")))
    }

    @Test
    fun `usage counts cache tokens as input and takes a USD cost in any case`() {
        val tokens = Usage(inputTokens = 10, outputTokens = 3, totalTokens = 20, cachedReadTokens = 5, cachedWriteTokens = 2)

        val usage = toAgentUsage(tokens, Cost(amount = 0.2, currency = "usd"))

        assertEquals(AgentUsage(inputTokens = 17, outputTokens = 3, costUsd = 0.2), usage)
    }

    @Test
    fun `supported update is converted to the app DTO`() {
        val update = AcpSessionUpdate.AgentMessageChunk(AcpContentBlock.Text("hi"))

        assertEquals(SessionUpdate.AgentMessageChunk(ContentBlock(type = "text", text = "hi")), update.toAppUpdate())
    }

    @Test
    fun `update the client does not render is dropped`() {
        assertNull(AcpSessionUpdate.AvailableCommandsUpdate(emptyList()).toAppUpdate())
    }

    @Test
    fun `model matches by id, by name ignoring case, or by id without its variant`() {
        assertTrue(matchesModel(modelId = "opus", name = "Opus", model = "opus"))
        assertTrue(matchesModel(modelId = "x", name = "Opus", model = "opus"))
        assertTrue(matchesModel(modelId = "opus[1m]", name = "Opus 1M", model = "opus"))
        assertFalse(matchesModel(modelId = "sonnet", name = "Sonnet", model = "opus"))
    }
}
