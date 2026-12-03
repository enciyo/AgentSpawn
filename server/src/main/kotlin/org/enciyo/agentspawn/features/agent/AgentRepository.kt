package org.enciyo.agentspawn.features.agent

import org.enciyo.agentspawn.api.AgentDto
import org.enciyo.agentspawn.api.AgentStatus
import org.enciyo.agentspawn.api.AgentUsage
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

    /** Adds one turn's [usage] to the chat's running total and returns the new total. */
    suspend fun addUsage(chatId: String, userId: Int, usage: AgentUsage): AgentUsage

    /** Chats of every user whose PR was last opened or updated before [epochMillis]; for system jobs only. */
    suspend fun prOpenedBefore(epochMillis: Long): List<AgentDto>

}

class AgentRepositoryImpl : AgentRepository {
    override suspend fun allAgents(userId: Int): List<AgentDto> =
        suspendTransaction {
            AgentDao.find { ownedBy(userId) }
                .orderBy(AgentTable.id to SortOrder.DESC)
                .map(AgentDao::toAgentDto)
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
        saved.toAgentDto()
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
            .map(AgentDao::toAgentDto)
    }

    override suspend fun updateLastModel(chatId: String, userId: Int, model: String) {
        suspendTransaction {
            AgentDao.findSingleByAndUpdate(chat(chatId, userId)) {
                it.lastModel = model
            }
        }
    }


    override suspend fun addUsage(chatId: String, userId: Int, usage: AgentUsage): AgentUsage = suspendTransaction {
        val updated = AgentDao.findSingleByAndUpdate(chat(chatId, userId)) {
            it.inputTokens += usage.inputTokens
            it.outputTokens += usage.outputTokens
            it.costUsd += usage.costUsd
        } ?: throw IllegalArgumentException("Agent with chatId $chatId not found")
        updated.toAgentDto().usage
    }

    private fun ownedBy(userId: Int): Op<Boolean> = AgentTable.userId eq userId

    /** Chat [chatId] if [userId] owns it. */
    private fun chat(chatId: String, userId: Int): Op<Boolean> = (AgentTable.chatId eq chatId) and ownedBy(userId)
}
