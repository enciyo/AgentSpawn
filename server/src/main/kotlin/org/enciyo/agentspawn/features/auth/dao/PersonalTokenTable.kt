package org.enciyo.agentspawn.features.auth.dao

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.dao.id.IntIdTable

object PersonalTokenTable : IntIdTable("personal_tokens") {
    val userId = integer("userId").references(UserTable.id, onDelete = ReferenceOption.CASCADE)
    val name = varchar("name", 64)

    /** SHA-256 hex of the token; the raw token is shown once at creation and never stored. */
    val tokenHash = char("tokenHash", 64).uniqueIndex()

    /** Epoch millis. */
    val createdAt = long("createdAt")
}
