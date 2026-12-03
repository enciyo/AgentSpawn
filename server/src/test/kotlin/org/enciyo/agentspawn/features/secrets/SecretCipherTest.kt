package org.enciyo.agentspawn.features.secrets

import java.util.Base64
import javax.crypto.AEADBadTagException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class SecretCipherTest {

    private val cipher = SecretCipher(testSecretsKey(seed = 1))
    private val ayseGithub = "3:GITHUB".toByteArray()

    @Test
    fun `decrypt gives back what encrypt sealed`() {
        val sealed = cipher.encrypt("ghp_abc123", ayseGithub)

        assertEquals("ghp_abc123", cipher.decrypt(sealed, ayseGithub))
        assertEquals(12, sealed.nonce.size)
    }

    @Test
    fun `a different key can't decrypt`() {
        val sealed = cipher.encrypt("ghp_abc123", ayseGithub)

        assertFailsWith<AEADBadTagException> { SecretCipher(testSecretsKey(seed = 2)).decrypt(sealed, ayseGithub) }
    }

    @Test
    fun `different associated data can't decrypt`() {
        val sealed = cipher.encrypt("ghp_abc123", ayseGithub)

        assertFailsWith<AEADBadTagException> { cipher.decrypt(sealed, "4:GITHUB".toByteArray()) }
        assertFailsWith<AEADBadTagException> { cipher.decrypt(sealed, "3:CLAUDE".toByteArray()) }
    }

    @Test
    fun `altered ciphertext can't decrypt`() {
        val sealed = cipher.encrypt("ghp_abc123", ayseGithub)
        val altered = sealed.ciphertext.copyOf().also { it[0] = (it[0] + 1).toByte() }

        assertFailsWith<AEADBadTagException> { cipher.decrypt(SealedSecret(altered, sealed.nonce), ayseGithub) }
    }

    @Test
    fun `every encryption uses a new nonce`() {
        val first = cipher.encrypt("ghp_abc123", ayseGithub)
        val second = cipher.encrypt("ghp_abc123", ayseGithub)

        assertFalse(first.nonce.contentEquals(second.nonce))
        assertFalse(first.ciphertext.contentEquals(second.ciphertext))
    }

    @Test
    fun `nothing prints the key or the secret`() {
        val key = testSecretsKey(seed = 1)
        val sealed = cipher.encrypt("ghp_abc123", ayseGithub)

        assertEquals("SecretsKey(***)", key.toString())
        assertEquals("SecretCipher(key=***)", cipher.toString())
        assertEquals("SealedSecret(***)", sealed.toString())
    }

    @Test
    fun `key is read from base64 of 32 bytes`() {
        val bytes = ByteArray(32) { it.toByte() }

        assertContentEquals(bytes, SecretsKey.fromBase64(Base64.getEncoder().encodeToString(bytes)).bytes)
    }
}

/** A valid key; different seeds give different keys. */
internal fun testSecretsKey(seed: Int): SecretsKey =
    SecretsKey.fromBase64(Base64.getEncoder().encodeToString(ByteArray(32) { (it * seed).toByte() }))
