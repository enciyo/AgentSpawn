package org.enciyo.agentspawn.features.agent.mapper

import org.enciyo.agentspawn.api.AgentDto
import org.enciyo.agentspawn.api.AgentStatus
import org.enciyo.agentspawn.features.agent.dao.AgentDao

/**
 * Null for a row without an owner: nobody may see or touch it.
 * Startup gives every such row (created before there were users) to the admin, so none should be left.
 */
fun AgentDao.toAgentDto(): AgentDto? {
    val owner = userId ?: return null
    return AgentDto(
        id = this.chatId,
        title = this.text,
        status = AgentStatus.valueOf(this.status),
        provider = this.provider,
        branchName = this.branchName,
        ref = this.ref,
        repository = this.repository,
        lastModel = this.lastModel.orEmpty(),
        userId = owner,
        sessionId = this.sessionId,
    )
}
