package org.enciyo.agentspawn.features.auth

import org.enciyo.agentspawn.api.PersonalTokenDto
import org.enciyo.agentspawn.features.auth.dao.PersonalTokenTable
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insertAndGetId
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.suspendTransaction

/** Personal tokens are keyed by the SHA-256 hex of the token; the raw token is never stored. */
interface PersonalTokenRepository {
    suspend fun create(userId: Int, name: String, tokenHash: String, createdAt: Long): PersonalTokenDto
    suspend fun userIdFor(tokenHash: String): Int?
    suspend fun forUser(userId: Int): List<PersonalTokenDto>

    /** Deletes [id] only when it belongs to [userId]; false when there was nothing to delete. */
    suspend fun delete(id: Int, userId: Int): Boolean
}

class PersonalTokenRepositoryImpl : PersonalTokenRepository {
    override suspend fun create(userId: Int, name: String, tokenHash: String, createdAt: Long): PersonalTokenDto =
        suspendTransaction {
            val id = PersonalTokenTable.insertAndGetId {
                it[PersonalTokenTable.userId] = userId
                it[PersonalTokenTable.name] = name
                it[PersonalTokenTable.tokenHash] = tokenHash
                it[PersonalTokenTable.createdAt] = createdAt
            }
            PersonalTokenDto(id.value, name, createdAt)
        }

    override suspend fun userIdFor(tokenHash: String): Int? = suspendTransaction {
        PersonalTokenTable.selectAll()
            .where { PersonalTokenTable.tokenHash eq tokenHash }
            .singleOrNull()
            ?.get(PersonalTokenTable.userId)
    }

    override suspend fun forUser(userId: Int): List<PersonalTokenDto> = suspendTransaction {
        PersonalTokenTable.selectAll()
            .where { PersonalTokenTable.userId eq userId }
            .orderBy(PersonalTokenTable.id to SortOrder.ASC)
            .map { it.toDto() }
    }

    override suspend fun delete(id: Int, userId: Int): Boolean = suspendTransaction {
        PersonalTokenTable.deleteWhere { (PersonalTokenTable.id eq id) and (PersonalTokenTable.userId eq userId) } > 0
    }
}

private fun ResultRow.toDto() = PersonalTokenDto(
    id = this[PersonalTokenTable.id].value,
    name = this[PersonalTokenTable.name],
    createdAt = this[PersonalTokenTable.createdAt],
)
