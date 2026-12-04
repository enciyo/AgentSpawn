package org.enciyo.agentspawn.features.auth

import org.enciyo.agentspawn.features.auth.dao.UserTable
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insertAndGetId
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.suspendTransaction
import org.jetbrains.exposed.v1.jdbc.update

data class User(val id: Int, val username: String, val passwordHash: String, val isAdmin: Boolean)

interface UserRepository {
    /** Throws when [username] is already taken (unique constraint). */
    suspend fun create(username: String, passwordHash: String, isAdmin: Boolean): User
    suspend fun byId(id: Int): User?
    suspend fun byUsername(username: String): User?
    suspend fun all(): List<User>
    suspend fun updatePasswordHash(id: Int, passwordHash: String)

    /** Also removes the user's sessions and agents (ON DELETE CASCADE). */
    suspend fun delete(id: Int)
    suspend fun count(): Long
}

class UserRepositoryImpl : UserRepository {
    override suspend fun create(username: String, passwordHash: String, isAdmin: Boolean): User =
        suspendTransaction {
            val id = UserTable.insertAndGetId {
                it[UserTable.username] = username
                it[UserTable.passwordHash] = passwordHash
                it[UserTable.isAdmin] = isAdmin
            }
            User(id.value, username, passwordHash, isAdmin)
        }

    override suspend fun byId(id: Int): User? = suspendTransaction {
        UserTable.selectAll()
            .where { UserTable.id eq id }
            .singleOrNull()
            ?.toUser()
    }

    override suspend fun byUsername(username: String): User? = suspendTransaction {
        UserTable.selectAll()
            .where { UserTable.username eq username }
            .singleOrNull()
            ?.toUser()
    }

    override suspend fun all(): List<User> = suspendTransaction {
        UserTable.selectAll()
            .orderBy(UserTable.id to SortOrder.ASC)
            .map { it.toUser() }
    }

    override suspend fun delete(id: Int) {
        suspendTransaction {
            UserTable.deleteWhere { UserTable.id eq id }
        }
    }

    override suspend fun updatePasswordHash(id: Int, passwordHash: String) {
        suspendTransaction {
            UserTable.update({ UserTable.id eq id }) { it[UserTable.passwordHash] = passwordHash }
        }
    }

    override suspend fun count(): Long = suspendTransaction {
        UserTable.selectAll().count()
    }
}

private fun ResultRow.toUser() = User(
    id = this[UserTable.id].value,
    username = this[UserTable.username],
    passwordHash = this[UserTable.passwordHash],
    isAdmin = this[UserTable.isAdmin],
)
