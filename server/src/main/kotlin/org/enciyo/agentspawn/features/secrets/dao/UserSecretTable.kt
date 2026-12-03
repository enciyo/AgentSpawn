package org.enciyo.agentspawn.features.secrets.dao

import org.enciyo.agentspawn.features.auth.dao.UserTable
import org.enciyo.agentspawn.features.secrets.SecretKind
import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table

/** One encrypted CLI secret per user and kind; the plaintext is never stored. */
object UserSecretTable : Table("user_secrets") {
    val userId = integer("userId").references(UserTable.id, onDelete = ReferenceOption.CASCADE)
    val kind = enumerationByName<SecretKind>("kind", 32)

    /** AES-256-GCM output, the auth tag included. */
    val ciphertext = binary("ciphertext")
    val nonce = binary("nonce", 12)

    override val primaryKey = PrimaryKey(userId, kind)
}
