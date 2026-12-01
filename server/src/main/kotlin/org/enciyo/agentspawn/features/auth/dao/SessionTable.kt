package org.enciyo.agentspawn.features.auth.dao

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table

object SessionTable : Table("user_sessions") {
    /** SHA-256 hex of the bearer token; the raw token is never stored. */
    val tokenHash = char("tokenHash", 64)
    val userId = integer("userId").references(UserTable.id, onDelete = ReferenceOption.CASCADE)

    /** Epoch millis after which the session is no longer valid. */
    val expiresAt = long("expiresAt")

    override val primaryKey = PrimaryKey(tokenHash)
}
