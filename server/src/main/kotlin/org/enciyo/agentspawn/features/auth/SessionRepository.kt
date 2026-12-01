package org.enciyo.agentspawn.features.auth

import org.enciyo.agentspawn.features.auth.dao.SessionTable
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.suspendTransaction

/** Sessions are keyed by the SHA-256 hex of the bearer token; the raw token is never stored. */
interface SessionRepository {
    suspend fun create(userId: Int, tokenHash: String, expiresAt: Long)

    /** The session's user, or null when the session is unknown or expired at [now] (epoch millis). */
    suspend fun userIdFor(tokenHash: String, now: Long): Int?
    suspend fun delete(tokenHash: String)
    suspend fun deleteForUser(userId: Int)
}

class SessionRepositoryImpl : SessionRepository {
    override suspend fun create(userId: Int, tokenHash: String, expiresAt: Long) {
        suspendTransaction {
            SessionTable.insert {
                it[SessionTable.tokenHash] = tokenHash
                it[SessionTable.userId] = userId
                it[SessionTable.expiresAt] = expiresAt
            }
        }
    }

    override suspend fun userIdFor(tokenHash: String, now: Long): Int? = suspendTransaction {
        SessionTable.selectAll()
            .where { (SessionTable.tokenHash eq tokenHash) and (SessionTable.expiresAt greater now) }
            .singleOrNull()
            ?.get(SessionTable.userId)
    }

    override suspend fun delete(tokenHash: String) {
        suspendTransaction {
            SessionTable.deleteWhere { SessionTable.tokenHash eq tokenHash }
        }
    }

    override suspend fun deleteForUser(userId: Int) {
        suspendTransaction {
            SessionTable.deleteWhere { SessionTable.userId eq userId }
        }
    }
}
