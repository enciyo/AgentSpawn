package org.enciyo.agentspawn.features.auth

import arrow.core.Either
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.api.AgentDto
import org.enciyo.agentspawn.api.AgentStatus
import org.enciyo.agentspawn.api.CreateUserRequest
import org.enciyo.agentspawn.api.LoginRequest
import org.enciyo.agentspawn.api.UserDto
import org.enciyo.agentspawn.features.agent.AgentRepository
import org.enciyo.agentspawn.features.agent.model.Agent
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds

class AuthServiceTest {

    private var now = 1_000_000L
    private val users = FakeUsers()
    private val sessions = FakeSessions()
    private val provisioner = RecordingProvisioner()
    private val agents = FakeAgents()
    private val service = AuthService(
        users = users,
        sessions = sessions,
        contexts = UserContextFactory("/data/users"),
        provisioner = provisioner,
        agents = agents,
        clock = { now },
    )

    @Test
    fun `login returns token that authenticates`() = runBlocking {
        service.createUser(CreateUserRequest("ayse", "pw"))
        val token = service.login(LoginRequest("ayse", "pw")).getOrNull()!!.token
        assertEquals("ayse", service.authenticate(token)?.username)
        assertFalse(sessions.stored.keys.contains(token)) // only the hash is stored
    }

    @Test
    fun `login response carries the user`() = runBlocking {
        service.createUser(CreateUserRequest("ayse", "pw", isAdmin = true))
        val response = service.login(LoginRequest("ayse", "pw")).getOrNull()!!
        assertEquals(UserDto(id = 1, username = "ayse", isAdmin = true), response.user)
    }

    @Test
    fun `wrong password and unknown user give same Unauthorized`() = runBlocking {
        service.createUser(CreateUserRequest("ayse", "pw"))
        val wrongPassword = service.login(LoginRequest("ayse", "nope"))
        val unknownUser = service.login(LoginRequest("mehmet", "pw"))
        assertIs<AppError.Unauthorized>(wrongPassword.leftOrNull())
        assertEquals(wrongPassword, unknownUser)
        assertTrue(sessions.stored.isEmpty())
    }

    @Test
    fun `token expires after 30 days`() = runBlocking {
        service.createUser(CreateUserRequest("ayse", "pw"))
        val token = service.login(LoginRequest("ayse", "pw")).getOrNull()!!.token

        now += (30.days - 1.milliseconds).inWholeMilliseconds
        assertNotNull(service.authenticate(token))

        now += 2
        assertNull(service.authenticate(token))
    }

    @Test
    fun `logout invalidates token`() = runBlocking {
        service.createUser(CreateUserRequest("ayse", "pw"))
        val token = service.login(LoginRequest("ayse", "pw")).getOrNull()!!.token

        service.logout(token)

        assertNull(service.authenticate(token))
    }

    @Test
    fun `unknown token does not authenticate`() = runBlocking {
        assertNull(service.authenticate("garbage"))
    }

    @Test
    fun `duplicate username is Conflict`(): Unit = runBlocking {
        service.createUser(CreateUserRequest("ayse", "pw"))
        val result = service.createUser(CreateUserRequest("ayse", "other"))
        assertIs<AppError.Conflict>(result.leftOrNull())
    }

    @Test
    fun `createUser stores a hash and provisions the account`() = runBlocking {
        val created = service.createUser(CreateUserRequest("ayse", "pw")).getOrNull()!!

        assertEquals(UserDto(id = 1, username = "ayse", isAdmin = false), created)
        assertTrue(PasswordHasher.verify("pw", users.rows.single().passwordHash))
        assertEquals(listOf("ensure as_u1"), provisioner.calls)
    }

    @Test
    fun `deleteUser removes the account then the user`() = runBlocking {
        service.createUser(CreateUserRequest("ayse", "pw"))
        val token = service.login(LoginRequest("ayse", "pw")).getOrNull()!!.token

        assertEquals(Either.Right(Unit), service.deleteUser(1))

        assertEquals(listOf("ensure as_u1", "remove as_u1"), provisioner.calls)
        assertTrue(service.listUsers().isEmpty())
        assertNull(service.authenticate(token))
    }

    @Test
    fun `deleteUser of unknown id is NotFound`() = runBlocking {
        assertIs<AppError.NotFound>(service.deleteUser(42).leftOrNull())
        assertTrue(provisioner.calls.isEmpty())
    }

    @Test
    fun `listUsers returns dtos`() = runBlocking {
        service.createUser(CreateUserRequest("ayse", "pw", isAdmin = true))
        service.createUser(CreateUserRequest("mehmet", "pw"))
        assertEquals(
            listOf(UserDto(1, "ayse", true), UserDto(2, "mehmet", false)),
            service.listUsers(),
        )
    }

    @Test
    fun `bootstrapAdmin runs only on empty users table`() = runBlocking {
        service.bootstrapAdmin("admin", "pw")
        service.bootstrapAdmin("other", "pw")

        assertEquals(listOf(UserDto(1, "admin", true)), service.listUsers())
        assertEquals(listOf(1), agents.orphanOwners)
    }

    @Test
    fun `bootstrapAdmin needs both username and password`() = runBlocking {
        service.bootstrapAdmin("admin", null)
        service.bootstrapAdmin(null, "pw")
        service.bootstrapAdmin("", "pw")

        assertTrue(service.listUsers().isEmpty())
        assertTrue(agents.orphanOwners.isEmpty())
    }

    @Test
    fun `user context uses uid 10000 plus id`() {
        val context = UserContextFactory("/data/users").of(User(7, "ayse", "hash", isAdmin = false))
        assertEquals(10007, context.uid)
        assertEquals("as_u7", context.linuxUser)
        assertEquals("/data/users/7", context.home)
        assertEquals(7, context.userId)
    }

    @Test
    fun `currentUser reads the coroutine context`(): Unit = runBlocking {
        val context = UserContextFactory("/data/users").of(User(7, "ayse", "hash", isAdmin = false))
        assertEquals("ayse", withContext(context) { currentUser().username })
        assertFailsWith<IllegalStateException> { currentUser() }
    }
}

private class FakeUsers : UserRepository {
    val rows = mutableListOf<User>()
    private var nextId = 1

    override suspend fun create(username: String, passwordHash: String, isAdmin: Boolean): User {
        // Same SQLState Postgres and H2 report for a unique constraint violation
        if (rows.any { it.username == username }) throw SQLException("duplicate username", "23505")
        return User(nextId++, username, passwordHash, isAdmin).also(rows::add)
    }

    override suspend fun byId(id: Int) = rows.firstOrNull { it.id == id }
    override suspend fun byUsername(username: String) = rows.firstOrNull { it.username == username }
    override suspend fun all() = rows.toList()
    override suspend fun delete(id: Int) {
        rows.removeAll { it.id == id }
    }

    override suspend fun count() = rows.size.toLong()
}

private class FakeSessions : SessionRepository {
    /** tokenHash -> (userId, expiresAt) */
    val stored = mutableMapOf<String, Pair<Int, Long>>()

    override suspend fun create(userId: Int, tokenHash: String, expiresAt: Long) {
        stored[tokenHash] = userId to expiresAt
    }

    override suspend fun userIdFor(tokenHash: String, now: Long) =
        stored[tokenHash]?.takeIf { (_, expiresAt) -> now < expiresAt }?.first

    override suspend fun delete(tokenHash: String) {
        stored.remove(tokenHash)
    }

    override suspend fun deleteForUser(userId: Int) {
        stored.values.removeAll { it.first == userId }
    }
}

private class RecordingProvisioner : UserProvisioner {
    val calls = mutableListOf<String>()

    override suspend fun ensure(user: UserContext) {
        calls += "ensure ${user.linuxUser}"
    }

    override suspend fun remove(user: UserContext) {
        calls += "remove ${user.linuxUser}"
    }
}

/** Only [assignOrphansTo] is used by AuthService. */
private class FakeAgents : AgentRepository {
    val orphanOwners = mutableListOf<Int>()

    override suspend fun assignOrphansTo(userId: Int) {
        orphanOwners += userId
    }

    override suspend fun allAgents(): List<AgentDto> = unused()
    override suspend fun agentById(id: String): AgentDto? = unused()
    override suspend fun addAgent(agent: Agent): AgentDto = unused()
    override suspend fun removeAgens(ids: List<String>) = unused()
    override suspend fun update(copy: AgentDto): AgentDto = unused()
    override suspend fun updateStatus(chatId: String, status: AgentStatus): AgentDto = unused()
    override suspend fun updateSessionId(chatId: String, sessionId: String) = unused()
    override suspend fun updateLastModel(chatId: String, model: String) = unused()
    override suspend fun updatePrOpenedAt(chatId: String, epochMillis: Long) = unused()
    override suspend fun prOpenedBefore(epochMillis: Long): List<AgentDto> = unused()

    private fun unused(): Nothing = error("Not used by AuthService")
}
