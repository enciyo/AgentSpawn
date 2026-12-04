package org.enciyo.agentspawn.features.secrets

import kotlinx.coroutines.runBlocking
import org.enciyo.agentspawn.connectTestDatabase
import org.enciyo.agentspawn.features.auth.UserRepositoryImpl
import org.enciyo.agentspawn.features.secrets.dao.UserSecretTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.suspendTransaction
import org.jetbrains.exposed.v1.jdbc.update
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class SecretStoreTest {

    private val users = UserRepositoryImpl()
    private val store: SecretStore = SecretStoreImpl(SecretCipher(testSecretsKey(seed = 1)))

    @BeforeTest
    fun setUp() = connectTestDatabase()

    @Test
    fun `put then get returns the secret and stores only ciphertext`() = runBlocking {
        val ayse = users.create("ayse", "h", isAdmin = false).id

        store.put(ayse, SecretKind.GITHUB, "ghp_ayse")

        assertEquals("ghp_ayse", store.get(ayse, SecretKind.GITHUB))
        val stored = suspendTransaction { UserSecretTable.selectAll().single()[UserSecretTable.ciphertext] }
        assertFalse("ghp_ayse" in String(stored, Charsets.ISO_8859_1))
    }

    @Test
    fun `get is null for a kind or user without a secret`() = runBlocking {
        val ayse = users.create("ayse", "h", isAdmin = false).id
        val mehmet = users.create("mehmet", "h", isAdmin = false).id
        store.put(ayse, SecretKind.GITHUB, "ghp_ayse")

        assertNull(store.get(ayse, SecretKind.CLAUDE))
        assertNull(store.get(mehmet, SecretKind.GITHUB))
    }

    @Test
    fun `put again replaces the secret`() = runBlocking {
        val ayse = users.create("ayse", "h", isAdmin = false).id

        store.put(ayse, SecretKind.GITHUB, "ghp_old")
        store.put(ayse, SecretKind.GITHUB, "ghp_new")

        assertEquals("ghp_new", store.get(ayse, SecretKind.GITHUB))
        assertEquals(1L, suspendTransaction { UserSecretTable.selectAll().count() })
    }

    @Test
    fun `delete removes only that kind and tolerates a missing secret`() = runBlocking {
        val ayse = users.create("ayse", "h", isAdmin = false).id
        store.put(ayse, SecretKind.GITHUB, "ghp_ayse")
        store.put(ayse, SecretKind.CLAUDE, "sk-ant-ayse")

        store.delete(ayse, SecretKind.GITHUB)
        store.delete(ayse, SecretKind.GITHUB)

        assertNull(store.get(ayse, SecretKind.GITHUB))
        assertEquals("sk-ant-ayse", store.get(ayse, SecretKind.CLAUDE))
    }

    @Test
    fun `envFor maps each saved kind to its env var for that user only`() = runBlocking {
        val ayse = users.create("ayse", "h", isAdmin = false).id
        val mehmet = users.create("mehmet", "h", isAdmin = false).id
        val bora = users.create("bora", "h", isAdmin = false).id
        store.put(ayse, SecretKind.GITHUB, "ghp_ayse")
        store.put(ayse, SecretKind.CLAUDE, "sk-ant-ayse")
        store.put(mehmet, SecretKind.GITHUB, "ghp_mehmet")

        assertEquals(mapOf("GH_TOKEN" to "ghp_ayse", "CLAUDE_CODE_OAUTH_TOKEN" to "sk-ant-ayse"), store.envFor(ayse))
        assertEquals(mapOf("GH_TOKEN" to "ghp_mehmet"), store.envFor(mehmet))
        assertEquals(emptyMap(), store.envFor(bora))
    }

    @Test
    fun `a row moved to another user or kind can't be decrypted`(): Unit = runBlocking {
        val ayse = users.create("ayse", "h", isAdmin = false).id
        val mehmet = users.create("mehmet", "h", isAdmin = false).id
        store.put(ayse, SecretKind.GITHUB, "ghp_ayse")

        suspendTransaction { UserSecretTable.update({ UserSecretTable.userId eq ayse }) { it[userId] = mehmet } }
        assertNull(store.get(mehmet, SecretKind.GITHUB))
        assertEquals(emptyMap(), store.envFor(mehmet))

        suspendTransaction { UserSecretTable.update({ UserSecretTable.userId eq mehmet }) { it[userId] = ayse; it[kind] = SecretKind.CLAUDE } }
        assertNull(store.get(ayse, SecretKind.CLAUDE))
    }

    @Test
    fun `a secret that can't be decrypted is skipped and saving it again replaces it`(): Unit = runBlocking {
        val ayse = users.create("ayse", "h", isAdmin = false).id
        val otherKey = SecretStoreImpl(SecretCipher(testSecretsKey(seed = 2)))
        otherKey.put(ayse, SecretKind.GITHUB, "ghp_old_key")
        store.put(ayse, SecretKind.CLAUDE, "sk-ant-ayse")

        // e.g. after SECRETS_KEY changed: the other secrets still reach the user's processes
        assertEquals(mapOf("CLAUDE_CODE_OAUTH_TOKEN" to "sk-ant-ayse"), store.envFor(ayse))

        store.put(ayse, SecretKind.GITHUB, "ghp_new")
        assertEquals("ghp_new", store.get(ayse, SecretKind.GITHUB))
    }

    @Test
    fun `a key other than the one that stored it can't decrypt`(): Unit = runBlocking {
        val ayse = users.create("ayse", "h", isAdmin = false).id
        store.put(ayse, SecretKind.GITHUB, "ghp_ayse")

        val otherKey = SecretStoreImpl(SecretCipher(testSecretsKey(seed = 2)))

        assertNull(otherKey.get(ayse, SecretKind.GITHUB))
    }

    @Test
    fun `deleting the user deletes their secrets`() = runBlocking {
        val ayse = users.create("ayse", "h", isAdmin = false).id
        store.put(ayse, SecretKind.GITHUB, "ghp_ayse")

        users.delete(ayse)

        assertEquals(0L, suspendTransaction { UserSecretTable.selectAll().count() })
    }
}
