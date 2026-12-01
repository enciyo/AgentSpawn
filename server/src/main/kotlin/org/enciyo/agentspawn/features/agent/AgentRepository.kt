package org.enciyo.agentspawn.features.agent

import org.enciyo.agentspawn.api.AgentDto
import org.enciyo.agentspawn.api.AgentStatus
import org.enciyo.agentspawn.features.agent.dao.AgentDao

import org.enciyo.agentspawn.features.agent.dao.entity.AgentTable
import org.enciyo.agentspawn.features.agent.mapper.toAgentDto
import org.enciyo.agentspawn.features.agent.model.Agent

import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.jdbc.transactions.suspendTransaction
import org.jetbrains.exposed.v1.jdbc.update


/**
 * Chats are always read and changed on behalf of their owner: every method that takes a `userId`
 * matches only that user's rows, so another user's chat behaves like one that does not exist.
 */
interface AgentRepository {
    suspend fun allAgents(userId: Int): List<AgentDto>
    suspend fun agentById(id: String, userId: Int): AgentDto?
    suspend fun addAgent(agent: Agent): AgentDto
    suspend fun removeAgens(ids: List<String>, userId: Int)
    suspend fun updateStatus(chatId: String, userId: Int, status: AgentStatus): AgentDto
    suspend fun updateSessionId(chatId: String, userId: Int, sessionId: String)
    suspend fun updateLastModel(chatId: String, userId: Int, model: String)
    suspend fun updatePrOpenedAt(chatId: String, userId: Int, epochMillis: Long)

    /** Chats of every user whose PR was last opened or updated before [epochMillis]; for system jobs only. */
    suspend fun prOpenedBefore(epochMillis: Long): List<AgentDto>

    /** Gives every agent without an owner (created before there were users) to [userId]. */
    suspend fun assignOrphansTo(userId: Int)
}

class AgentRepositoryImpl : AgentRepository {
    override suspend fun allAgents(userId: Int): List<AgentDto> =
        suspendTransaction {
            AgentDao.find { ownedBy(userId) }
                .orderBy(AgentTable.id to SortOrder.DESC)
                .mapNotNull(AgentDao::toAgentDto)
        }

    override suspend fun agentById(id: String, userId: Int): AgentDto? = suspendTransaction {
        AgentDao.find { chat(id, userId) }
            .limit(1)
            .firstOrNull()
            ?.toAgentDto()
    }

    override suspend fun addAgent(agent: Agent) = suspendTransaction {
        val saved = AgentDao.new {
            name = agent.name
            chatId = agent.chatId
            text = agent.text
            repository = agent.repository
            ref = agent.ref
            branchName = agent.branchName
            pUri = agent.prUri
            provider = agent.provider
            status = agent.status.name
            lastModel = agent.lastModel
            userId = agent.userId
        }
        checkNotNull(saved.toAgentDto()) { "Agent ${agent.chatId} was saved without an owner" }
    }

    override suspend fun removeAgens(ids: List<String>, userId: Int) {
        suspendTransaction {
            AgentDao.find { (AgentTable.chatId inList ids) and ownedBy(userId) }
                .forEach(AgentDao::delete)
        }
    }

    override suspend fun updateStatus(chatId: String, userId: Int, status: AgentStatus): AgentDto =
        suspendTransaction {
            AgentDao.findSingleByAndUpdate(chat(chatId, userId)) {
                it.status = status.name
            }
                ?.toAgentDto()
                ?: throw IllegalArgumentException("Agent with chatId $chatId not found")
        }

    override suspend fun updateSessionId(chatId: String, userId: Int, sessionId: String) {
        suspendTransaction {
            AgentDao.findSingleByAndUpdate(chat(chatId, userId)) {
                it.sessionId = sessionId
            }
        }
    }

    override suspend fun updatePrOpenedAt(chatId: String, userId: Int, epochMillis: Long) {
        suspendTransaction {
            AgentDao.findSingleByAndUpdate(chat(chatId, userId)) {
                it.prOpenedAt = epochMillis
            }
        }
    }

    // Rows without an owner are skipped by the mapper, not thrown on
    override suspend fun prOpenedBefore(epochMillis: Long): List<AgentDto> = suspendTransaction {
        AgentDao.find { AgentTable.prOpenedAt less epochMillis }
            .mapNotNull(AgentDao::toAgentDto)
    }

    override suspend fun updateLastModel(chatId: String, userId: Int, model: String) {
        suspendTransaction {
            AgentDao.findSingleByAndUpdate(chat(chatId, userId)) {
                it.lastModel = model
            }
        }
    }

    override suspend fun assignOrphansTo(userId: Int) {
        suspendTransaction {
            AgentTable.update({ AgentTable.userId.isNull() }) {
                it[AgentTable.userId] = userId
            }
        }
    }

    private fun ownedBy(userId: Int): Op<Boolean> = AgentTable.userId eq userId

    /** Chat [chatId] if [userId] owns it. */
    private fun chat(chatId: String, userId: Int): Op<Boolean> = (AgentTable.chatId eq chatId) and ownedBy(userId)
}
