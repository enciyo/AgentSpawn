package org.enciyo.agentspawn.features.auth

import kotlinx.coroutines.runBlocking
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull

class UserRepositoryTest {

    private val repo: UserRepository = UserRepositoryImpl()
    private val sessions: SessionRepository = SessionRepositoryImpl()

    @BeforeTest
    fun setUp() {
        // A fresh in-memory database per test, migrated with the real Flyway scripts.
        // DATABASE_TO_LOWER folds unquoted identifiers to lower case like Postgres does.
        val url = "jdbc:h2:mem:test-${UUID.randomUUID()};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        Flyway.configure()
            .dataSource(url, "sa", "")
            .locations("classpath:db/migration")
            .load()
            .migrate()
        TransactionManager.defaultDatabase = Database.connect(url, user = "sa", password = "")
    }

    @Test
    fun `create then find by username`() = runBlocking {
        val created = repo.create("ayse", "hash", isAdmin = false)
        assertEquals(created, repo.byUsername("ayse"))
        assertEquals(created, repo.byId(created.id))
        assertEquals(1L, repo.count())
    }

    @Test
    fun `duplicate username fails`(): Unit = runBlocking {
        repo.create("ayse", "h", false)
        assertFails { repo.create("ayse", "h", false) }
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
