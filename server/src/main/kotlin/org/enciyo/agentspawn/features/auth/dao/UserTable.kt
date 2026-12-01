package org.enciyo.agentspawn.features.auth.dao

import org.jetbrains.exposed.v1.core.dao.id.IntIdTable

object UserTable : IntIdTable("users") {
    val username = varchar("username", 64).uniqueIndex()
    val passwordHash = varchar("passwordHash", 255)
    val isAdmin = bool("isAdmin").default(false)
}
