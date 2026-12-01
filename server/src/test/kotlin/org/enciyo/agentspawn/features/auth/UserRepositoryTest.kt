package org.enciyo.agentspawn.features.auth

import kotlinx.coroutines.runBlocking
import org.enciyo.agentspawn.connectTestDatabase
import java.sql.SQLException
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class UserRepositoryTest {

    private val repo: UserRepository = UserRepositoryImpl()
    private val sessions: SessionRepository = SessionRepositoryImpl()

    @BeforeTest
    fun setUp() = connectTestDatabase()

    @Test
    fun `create then find by username`() = runBlocking {
        val created = repo.create("ayse", "hash", isAdmin = false)
        assertEquals(created, repo.byUsername("ayse"))
        assertEquals(created, repo.byId(created.id))
        assertEquals(1L, repo.count())
    }

    @Test
    fun `duplicate username fails with unique violation`(): Unit = runBlocking {
        repo.create("ayse", "h", false)
        // AuthService maps this SQLState to AppError.Conflict
        val error = assertFailsWith<SQLException> { repo.create("ayse", "h", false) }
        assertEquals("23505", error.sqlState)
    }

    @Test
    fun `all lists users and delete removes one`() = runBlocking {
        val ayse = repo.create("ayse", "h", isAdmin = true)
        val mehmet = repo.create("mehmet", "h", isAdmin = false)
        assertEquals(listOf(ayse, mehmet), repo.all())

        repo.delete(ayse.id)

        assertNull(repo.byId(ayse.id))
        assertEquals(listOf(mehmet), repo.all())
    }

    @Test
    fun `expired session is not returned`() = runBlocking {
        val user = repo.create("ayse", "h", false)
        sessions.create(user.id, "a".repeat(64), expiresAt = 1_000)
        assertNull(sessions.userIdFor("a".repeat(64), now = 2_000))
        assertEquals(user.id, sessions.userIdFor("a".repeat(64), now = 500))
    }

    @Test
    fun `deleted session is not returned`() = runBlocking {
        val user = repo.create("ayse", "h", false)
        sessions.create(user.id, "a".repeat(64), expiresAt = 1_000)
        sessions.create(user.id, "b".repeat(64), expiresAt = 1_000)

        sessions.delete("a".repeat(64))
        assertNull(sessions.userIdFor("a".repeat(64), now = 500))
        assertEquals(user.id, sessions.userIdFor("b".repeat(64), now = 500))

        sessions.deleteForUser(user.id)
        assertNull(sessions.userIdFor("b".repeat(64), now = 500))
    }

    @Test
    fun `deleting user deletes sessions`() = runBlocking {
        val user = repo.create("ayse", "h", false)
        sessions.create(user.id, "a".repeat(64), expiresAt = 1_000)

        repo.delete(user.id)

        assertNull(sessions.userIdFor("a".repeat(64), now = 500))
    }
}
