package org.enciyo.agentspawn.features.secrets

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM for the users' stored CLI secrets.
 *
 * Every [encrypt] draws a fresh random 12-byte nonce, so the same token saved twice gives different bytes.
 * The associated data is authenticated but not stored: [decrypt] fails unless it gets the same bytes back.
 * Example: a token sealed with `"3:GITHUB"` can't be opened as `"4:GITHUB"`, so copying user 3's row to
 * user 4 in the database does not hand user 4 the token.
 */
class SecretCipher(key: SecretsKey) {
    private val keySpec = SecretKeySpec(key.bytes, "AES")
    private val random = SecureRandom()

    fun encrypt(plaintext: String, associatedData: ByteArray): SealedSecret {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(associatedData)
        return SealedSecret(ciphertext = cipher.doFinal(plaintext.toByteArray()), nonce = nonce)
    }

    /** Throws [javax.crypto.AEADBadTagException] for a different key, different associated data or altered bytes. */
    fun decrypt(sealed: SealedSecret, associatedData: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(TAG_BITS, sealed.nonce))
        cipher.updateAAD(associatedData)
        return String(cipher.doFinal(sealed.ciphertext))
    }

    override fun toString() = "SecretCipher(key=***)"

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
    }
}

/** A secret as it is stored: the ciphertext (with the GCM tag at its end) and the nonce it was made with. */
class SealedSecret(val ciphertext: ByteArray, val nonce: ByteArray) {
    override fun toString() = "SealedSecret(***)"
}

/** The 32-byte master key from `SECRETS_KEY`; it never shows up in logs or error messages. */
class SecretsKey private constructor(internal val bytes: ByteArray) {
    override fun toString() = "SecretsKey(***)"

    companion object {
        private const val KEY_BYTES = 32
        private const val HOW_TO_GENERATE = "Generate one with `openssl rand -base64 32` and set it in .env (never commit it)."

        /** Fails with a message naming `SECRETS_KEY` when [base64] is missing, not base64 or not 32 bytes. */
        fun fromBase64(base64: String?): SecretsKey {
            require(!base64.isNullOrBlank()) { "SECRETS_KEY is not set. $HOW_TO_GENERATE" }
            val bytes = try {
                Base64.getDecoder().decode(base64.trim())
            } catch (_: IllegalArgumentException) {
                throw IllegalArgumentException("SECRETS_KEY is not valid base64. $HOW_TO_GENERATE")
            }
            require(bytes.size == KEY_BYTES) { "SECRETS_KEY must decode to $KEY_BYTES bytes, not ${bytes.size}. $HOW_TO_GENERATE" }
            return SecretsKey(bytes)
        }
    }
}
