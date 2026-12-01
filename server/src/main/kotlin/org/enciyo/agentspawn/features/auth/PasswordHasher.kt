package org.enciyo.agentspawn.features.auth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** PBKDF2-HMAC-SHA256 password hashes, stored as `pbkdf2$<iterations>$<b64 salt>$<b64 key>`. */
object PasswordHasher {
    private const val SCHEME = "pbkdf2"
    private const val ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 210_000
    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256

    private val random = SecureRandom()
    private val encoder = Base64.getEncoder()
    private val decoder = Base64.getDecoder()

    fun hash(password: String): String {
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val key = derive(password, salt, ITERATIONS)
        return listOf(SCHEME, ITERATIONS, encoder.encodeToString(salt), encoder.encodeToString(key)).joinToString("$")
    }

    /** False for a wrong password and for a [stored] value that is not in the format [hash] writes. */
    fun verify(password: String, stored: String): Boolean {
        val parts = stored.split('$')
        if (parts.size != 4 || parts[0] != SCHEME) return false
        // The iteration count is read from the stored value, so raising ITERATIONS keeps old hashes valid
        val iterations = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: return false
        val salt = parts[2].decodeOrNull() ?: return false
        val expected = parts[3].decodeOrNull() ?: return false
        // Constant-time comparison, so timing does not leak how many bytes matched
        return MessageDigest.isEqual(expected, derive(password, salt, iterations))
    }

    private fun derive(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun String.decodeOrNull(): ByteArray? =
        runCatching { decoder.decode(this) }.getOrNull()?.takeIf { it.isNotEmpty() }
}
