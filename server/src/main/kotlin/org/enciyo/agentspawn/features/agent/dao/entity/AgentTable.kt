package org.enciyo.agentspawn.features.agent.dao.entity

import org.enciyo.agentspawn.features.auth.dao.UserTable
import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.dao.id.IntIdTable


object AgentTable : IntIdTable("agent") {
    val name = varchar("name", 50)
    val chatId = varchar("chatId", 255)
    val text = varchar("text", 255)
    val repository = varchar("repository", 255)
    val ref = varchar("ref", 255)
    val branchName = varchar("branchName", 255)
    val prUri = varchar("prUri", 255).nullable()
    val provider = varchar("provider", 255)
    val status = varchar("status", 50).default("PENDING")
    val lastModel = varchar("lastModel", 255).nullable()

    /** The agent's ACP session id; assigned via session/new on the first run. */
    val sessionId = varchar("sessionId", 255).nullable()

    /** Epoch millis when the PR was last opened or updated; the worktree is removed 7 days later. */
    val prOpenedAt = long("prOpenedAt").nullable()

    /** Running usage totals over all turns of the chat. */
    val inputTokens = long("inputTokens").default(0)
    val outputTokens = long("outputTokens").default(0)
    val costUsd = double("costUsd").default(0.0)

    /** Owner of the chat. */
    val userId = integer("userId")
        .references(UserTable.id, onDelete = ReferenceOption.CASCADE)
}