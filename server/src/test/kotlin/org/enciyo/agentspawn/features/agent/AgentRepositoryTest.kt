package org.enciyo.agentspawn.features.agent

import kotlinx.coroutines.runBlocking
import org.enciyo.agentspawn.connectTestDatabase
import org.enciyo.agentspawn.features.agent.dao.entity.AgentTable
import org.enciyo.agentspawn.features.agent.model.Agent
import org.enciyo.agentspawn.features.auth.UserRepositoryImpl
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.suspendTransaction
import org.jetbrains.exposed.v1.jdbc.update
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
        agents.addAgent(agent("orphan"))
        agents.addAgent(agent("owned"))
        suspendTransaction {
            AgentTable.update({ AgentTable.chatId eq "owned" }) { it[AgentTable.userId] = ayse.id }
        }

        agents.assignOrphansTo(admin.id)

        assertEquals(mapOf("orphan" to admin.id, "owned" to ayse.id), owners())
    }

    private suspend fun owners() = suspendTransaction {
        AgentTable.selectAll().associate { it[AgentTable.chatId] to it[AgentTable.userId] }
    }

    private fun agent(chatId: String) = Agent(
        name = chatId,
        chatId = chatId,
        text = "prompt",
        repository = "",
        ref = "",
        branchName = "",
        provider = "claude",
        lastModel = "model",
    )
}
