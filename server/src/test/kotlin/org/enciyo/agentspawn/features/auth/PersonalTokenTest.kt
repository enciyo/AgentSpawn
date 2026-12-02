package org.enciyo.agentspawn.features.auth

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.api.CreatePersonalTokenRequest
import org.enciyo.agentspawn.api.CreateUserRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersonalTokenTest {

    private val fixture = AuthFixture()
    private val service = fixture.service

    /** Runs [block] as a freshly created user, like an authenticated request would. */
    private fun <T> asUser(username: String, block: suspend () -> T): T = runBlocking {
        val user = fixture.users.byUsername(username)
            ?: service.createUser(CreateUserRequest(username, "pw")).getOrNull()!!.let { fixture.users.byUsername(username)!! }
        withContext(fixture.contexts.of(user)) { block() }
    }

    @Test
    fun `created token authenticates as its owner and only its hash is stored`() {
        val created = asUser("ayse") { service.createPersonalToken(CreatePersonalTokenRequest("ci")).getOrNull()!! }

        assertTrue(created.token.startsWith("asp_"))
        assertFalse(fixture.personalTokens.hashes.contains(created.token))
        assertEquals("ayse", runBlocking { service.authenticate(created.token) }?.username)
    }

    @Test
    fun `revoked token stops authenticating`() {
        val created = asUser("ayse") { service.createPersonalToken(CreatePersonalTokenRequest("ci")).getOrNull()!! }

        asUser("ayse") { service.revokePersonalToken(created.info.id) }

        assertNull(runBlocking { service.authenticate(created.token) })
    }

    @Test
    fun `a user cannot list or revoke someone else's token`() {
        val created = asUser("ayse") { service.createPersonalToken(CreatePersonalTokenRequest("ci")).getOrNull()!! }

        assertEquals(emptyList(), asUser("mehmet") { service.listPersonalTokens() })
        val result = asUser("mehmet") { service.revokePersonalToken(created.info.id) }
        assertIs<AppError.NotFound>(result.leftOrNull())
        assertEquals("ayse", runBlocking { service.authenticate(created.token) }?.username)
    }

    @Test
    fun `blank or too long name is rejected`() {
        asUser("ayse") {
            assertIs<AppError.BadRequest>(service.createPersonalToken(CreatePersonalTokenRequest("  ")).leftOrNull())
            assertIs<AppError.BadRequest>(
                service.createPersonalToken(CreatePersonalTokenRequest("x".repeat(65))).leftOrNull()
            )
        }
    }
}
