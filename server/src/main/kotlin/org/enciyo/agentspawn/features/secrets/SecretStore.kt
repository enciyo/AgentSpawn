package org.enciyo.agentspawn.features.secrets

import org.enciyo.agentspawn.features.secrets.dao.UserSecretTable
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.suspendTransaction
import org.jetbrains.exposed.v1.jdbc.update
import javax.crypto.AEADBadTagException

/** A CLI secret a user can store, and the env var every process of that user gets it in. */
enum class SecretKind(val envVar: String) {
    GITHUB("GH_TOKEN"),
    CLAUDE("CLAUDE_CODE_OAUTH_TOKEN"),
}

/** Per-user CLI secrets, encrypted at rest. */
interface SecretStore {
    /** Saves [value], replacing the user's earlier secret of the same [kind]. */
    suspend fun put(userId: Int, kind: SecretKind, value: String)

    /** The plaintext, or `null` when the user has none of this [kind] or it can't be decrypted. */
    suspend fun get(userId: Int, kind: SecretKind): String?

    /** Does nothing when there is no such secret. */
    suspend fun delete(userId: Int, kind: SecretKind)

    /** Env vars for the user's processes, e.g. `{GH_TOKEN=ghp_...}`; only the kinds the user has saved and that decrypt. */
    suspend fun envFor(userId: Int): Map<String, String>
}

class SecretStoreImpl(private val cipher: SecretCipher) : SecretStore {

    override suspend fun put(userId: Int, kind: SecretKind, value: String) {
        val sealed = cipher.encrypt(value, associatedData(userId, kind))
        // Update, else insert: Exposed's upsert on H2 (the test database) turns bytes >= 0x80 into U+FFFD
        suspendTransaction {
            val updated = UserSecretTable.update({ ownedBy(userId, kind) }) {
                it[ciphertext] = sealed.ciphertext
                it[nonce] = sealed.nonce
            }
            if (updated == 0) {
                UserSecretTable.insert {
                    it[UserSecretTable.userId] = userId
                    it[UserSecretTable.kind] = kind
                    it[ciphertext] = sealed.ciphertext
                    it[nonce] = sealed.nonce
                }
            }
        }
    }

    override suspend fun get(userId: Int, kind: SecretKind): String? =
        sealedSecrets(userId)[kind]?.let { decrypt(userId, kind, it) }

    override suspend fun delete(userId: Int, kind: SecretKind) {
        suspendTransaction {
            UserSecretTable.deleteWhere { ownedBy(userId, kind) }
        }
    }

    override suspend fun envFor(userId: Int): Map<String, String> =
        sealedSecrets(userId).entries
            .mapNotNull { (kind, sealed) -> decrypt(userId, kind, sealed)?.let { kind.envVar to it } }
            .toMap()

    private suspend fun sealedSecrets(userId: Int): Map<SecretKind, SealedSecret> = suspendTransaction {
        UserSecretTable.selectAll()
            .where { UserSecretTable.userId eq userId }
            .associate { it[UserSecretTable.kind] to SealedSecret(it[UserSecretTable.ciphertext], it[UserSecretTable.nonce]) }
    }

    /**
     * `null` for a wrong SECRETS_KEY or a row moved to another user. Treated as no secret, so the user's processes
     * (the login that saves it again among them) still run; that save replaces the row.
     */
    private fun decrypt(userId: Int, kind: SecretKind, sealed: SealedSecret): String? = try {
        cipher.decrypt(sealed, associatedData(userId, kind))
    } catch (_: AEADBadTagException) {
        println("[Secrets] the stored $kind secret of user $userId can't be decrypted; ignored until it is saved again")
        null
    }

    private fun ownedBy(userId: Int, kind: SecretKind) =
        (UserSecretTable.userId eq userId) and (UserSecretTable.kind eq kind)

    /** Ties a ciphertext to its owner and kind, so a row copied to another user or kind fails to decrypt. */
    private fun associatedData(userId: Int, kind: SecretKind) = "$userId:${kind.name}".toByteArray()
}
