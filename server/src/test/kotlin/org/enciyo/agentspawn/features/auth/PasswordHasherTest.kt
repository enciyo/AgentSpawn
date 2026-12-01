package org.enciyo.agentspawn.features.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PasswordHasherTest {

    @Test
    fun `hash verifies and rejects wrong password`() {
        val stored = PasswordHasher.hash("s3cret")
        assertTrue(PasswordHasher.verify("s3cret", stored))
        assertFalse(PasswordHasher.verify("nope", stored))
        assertNotEquals(stored, PasswordHasher.hash("s3cret")) // random salt
    }

    @Test
    fun `stored format is pbkdf2 with iterations, salt and key`() {
        val parts = PasswordHasher.hash("s3cret").split('$')
        assertEquals("pbkdf2", parts[0])
        assertEquals("210000", parts[1])
        assertEquals(4, parts.size)
    }

    @Test
    fun `malformed stored value never verifies`() {
        assertFalse(PasswordHasher.verify("s3cret", ""))
        assertFalse(PasswordHasher.verify("s3cret", "plain-text"))
        assertFalse(PasswordHasher.verify("s3cret", "pbkdf2\$abc\$AAAA\$AAAA"))
        assertFalse(PasswordHasher.verify("s3cret", "pbkdf2\$1000\$not base64!\$AAAA"))
    }
}
