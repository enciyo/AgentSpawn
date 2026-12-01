package org.enciyo.agentspawn.features.agent

import kotlinx.coroutines.runBlocking
import org.enciyo.agentspawn.connectTestDatabase
import org.enciyo.agentspawn.features.agent.dao.entity.AgentTable
import org.enciyo.agentspawn.features.agent.model.Agent
import org.enciyo.agentspawn.features.auth.UserRepositoryImpl
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.suspendTransaction
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AgentRepositoryTest {

    private val agents = AgentRepositoryImpl()
    private val users = UserRepositoryImpl()

    @BeforeTest
    fun setUp() = connectTestDatabase()

    @Test
    fun `assignOrphansTo only claims agents without an owner`() = runBlocking {
        val admin = users.create("admin", "h", isAdmin = true)
        val ayse = users.create("ayse", "h", isAdmin = false)
        insertOrphan("orphan")
        agents.addAgent(agent("owned", userId = ayse.id))

        agents.assignOrphansTo(admin.id)

        assertEquals(mapOf("orphan" to admin.id, "owned" to ayse.id), owners())
    }

    @Test
    fun `a chat without an owner is visible to nobody`() = runBlocking {
        val ayse = users.create("ayse", "h", isAdmin = false)
        insertOrphan("orphan", prOpenedAt = 0)

        assertEquals(emptyList(), agents.allAgents(ayse.id))
        // The system job reads every owner's chats, but skips one that has none instead of failing
        assertEquals(emptyList(), agents.prOpenedBefore(Long.MAX_VALUE))
    }

    private suspend fun owners() = suspendTransaction {
        AgentTable.selectAll().associate { it[AgentTable.chatId] to it[AgentTable.userId] }
    }

    /** A row from before there were users; [AgentRepository.addAgent] always sets an owner. */
    private suspend fun insertOrphan(chatId: String, prOpenedAt: Long? = null) = suspendTransaction {
        AgentTable.insert {
            it[name] = chatId
            it[AgentTable.chatId] = chatId
            it[text] = "prompt"
            it[repository] = ""
            it[ref] = ""
            it[branchName] = ""
            it[provider] = "claude"
            it[AgentTable.prOpenedAt] = prOpenedAt
        }
    }

    private fun agent(chatId: String, userId: Int) = Agent(
        name = chatId,
        chatId = chatId,
        text = "prompt",
        repository = "",
        ref = "",
        branchName = "",
        provider = "claude",
        lastModel = "model",
        userId = userId,
    )
}
