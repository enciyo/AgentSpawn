package org.enciyo.agentspawn.features.auth

import arrow.core.Either
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.api.CreateUserRequest
import org.enciyo.agentspawn.api.LoginRequest
import org.enciyo.agentspawn.api.UserDto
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

    private val fixture = AuthFixture()
    private val users = fixture.users
    private val sessions = fixture.sessions
    private val provisioner = fixture.provisioner
    private val service = fixture.service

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
    fun `five failed logins lock the name for 30 seconds`() = runBlocking {
        service.createUser(CreateUserRequest("ayse", "pw"))
        repeat(5) { service.login(LoginRequest("ayse", "nope")) }

        // Locked: even the right password is refused until the lock ends
        assertIs<AppError.Unauthorized>(service.login(LoginRequest("ayse", "pw")).leftOrNull())
        fixture.now += 30_000
        assertTrue(service.login(LoginRequest("ayse", "pw")).isRight())
    }

    @Test
    fun `each further failure doubles the lock up to 15 minutes`() = runBlocking {
        service.createUser(CreateUserRequest("ayse", "pw"))
        repeat(5) { service.login(LoginRequest("ayse", "nope")) }
        fixture.now += 30_000

        for (lockMs in listOf(60_000L, 120_000L, 240_000L, 480_000L, 900_000L, 900_000L)) {
            service.login(LoginRequest("ayse", "nope"))
            fixture.now += lockMs - 1
            assertIs<AppError.Unauthorized>(service.login(LoginRequest("ayse", "pw")).leftOrNull(), "lock of $lockMs ms")
            fixture.now += 1
        }
        assertTrue(service.login(LoginRequest("ayse", "pw")).isRight())
    }

    @Test
    fun `a locked name answers like a wrong password, whether or not the user exists`() = runBlocking {
        service.createUser(CreateUserRequest("ayse", "pw"))
        val wrongPassword = service.login(LoginRequest("ayse", "nope"))
        repeat(4) { service.login(LoginRequest("ayse", "nope")) }
        repeat(5) { service.login(LoginRequest("mehmet", "nope")) }

        assertEquals(wrongPassword, service.login(LoginRequest("ayse", "pw")))
        assertEquals(wrongPassword, service.login(LoginRequest("mehmet", "pw")))
        assertTrue(sessions.stored.isEmpty())
    }

    @Test
    fun `a successful login clears the failures`() = runBlocking {
        service.createUser(CreateUserRequest("ayse", "pw"))
        repeat(4) { service.login(LoginRequest("ayse", "nope")) }
        assertTrue(service.login(LoginRequest("ayse", "pw")).isRight())

        repeat(4) { service.login(LoginRequest("ayse", "nope")) }
        assertTrue(service.login(LoginRequest("ayse", "pw")).isRight())
    }

    @Test
    fun `failures for one name do not lock another`() = runBlocking {
        service.createUser(CreateUserRequest("bora", "pw"))
        repeat(5) { service.login(LoginRequest("ayse", "nope")) }

        assertTrue(service.login(LoginRequest("bora", "pw")).isRight())
    }

    @Test
    fun `token expires after 30 days`() = runBlocking {
        service.createUser(CreateUserRequest("ayse", "pw"))
        val token = service.login(LoginRequest("ayse", "pw")).getOrNull()!!.token

        fixture.now += (30.days - 1.milliseconds).inWholeMilliseconds
        assertNotNull(service.authenticate(token))

        fixture.now += 2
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
    fun `createUser removes the user again when provisioning fails`() = runBlocking {
        val failure = AppError.Internal("Could not set up the Linux account of ayse")
        provisioner.ensureResult = Either.Left(failure)

        val result = service.createUser(CreateUserRequest("ayse", "pw"))

        // No user row without a Linux account behind it
        assertEquals(failure, result.leftOrNull())
        assertTrue(service.listUsers().isEmpty())
    }

    @Test
    fun `createUser hides database errors`() = runBlocking {
        users.createError = SQLException("insert into users failed: connection reset", "08006")

        val result = service.createUser(CreateUserRequest("ayse", "pw"))

        assertEquals(AppError.Internal("Could not create user"), result.leftOrNull())
    }

    @Test
    fun `deleteUser revokes sessions, forgets the login and removes the account then the user`() = runBlocking {
        service.createUser(CreateUserRequest("admin", "pw", isAdmin = true))
        service.createUser(CreateUserRequest("ayse", "pw"))
        val token = service.login(LoginRequest("ayse", "pw")).getOrNull()!!.token

        assertEquals(Either.Right(Unit), actingAs(1) { service.deleteUser(2) })

        // Sessions go first, so the user cannot start new processes once pkill has run
        assertEquals(
            listOf("ensure as_u1", "ensure as_u2", "revoke sessions 2", "forget login 2", "remove as_u2"),
            fixture.calls,
        )
        assertEquals(listOf("admin"), service.listUsers().map { it.username })
        assertNull(service.authenticate(token))
    }

    @Test
    fun `deleteUser keeps the user when the account cannot be removed`() = runBlocking {
        service.createUser(CreateUserRequest("admin", "pw", isAdmin = true))
        service.createUser(CreateUserRequest("ayse", "pw"))
        val token = service.login(LoginRequest("ayse", "pw")).getOrNull()!!.token
        val failure = AppError.Internal("Could not remove the Linux account of ayse")
        provisioner.removeResult = Either.Left(failure)

        assertEquals(failure, actingAs(1) { service.deleteUser(2) }.leftOrNull())

        // The row (and the agents it cascades to) stays, so the delete can be retried; the user is logged out
        assertEquals(listOf("admin", "ayse"), service.listUsers().map { it.username })
        assertNull(service.authenticate(token))
    }

    @Test
    fun `deleteUser of unknown id is NotFound`() = runBlocking {
        service.createUser(CreateUserRequest("admin", "pw", isAdmin = true))

        assertIs<AppError.NotFound>(actingAs(1) { service.deleteUser(42) }.leftOrNull())
        assertTrue(provisioner.calls.none { it.startsWith("remove") })
    }

    @Test
    fun `admin cannot delete themself`() = runBlocking {
        service.createUser(CreateUserRequest("admin", "pw", isAdmin = true))
        service.createUser(CreateUserRequest("other", "pw", isAdmin = true))

        assertIs<AppError.BadRequest>(actingAs(1) { service.deleteUser(1) }.leftOrNull())
        assertEquals(2, service.listUsers().size)
    }

    @Test
    fun `admin can delete another admin`() = runBlocking {
        service.createUser(CreateUserRequest("admin", "pw", isAdmin = true))
        service.createUser(CreateUserRequest("other", "pw", isAdmin = true))

        assertEquals(Either.Right(Unit), actingAs(1) { service.deleteUser(2) })
        assertEquals(listOf("admin"), service.listUsers().map { it.username })
    }

    @Test
    fun `last admin cannot be deleted`() = runBlocking {
        service.createUser(CreateUserRequest("admin", "pw", isAdmin = true))
        service.createUser(CreateUserRequest("ayse", "pw"))

        // The admin-only route never lets a non-admin get here; the service still guards it
        assertIs<AppError.Conflict>(actingAs(2) { service.deleteUser(1) }.leftOrNull())
        assertTrue(provisioner.calls.none { it.startsWith("remove") })
        assertEquals(2, service.listUsers().size)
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
    fun `bootstrapAdmin creates the admin only on empty users table`() = runBlocking {
        service.bootstrapAdmin("admin", "pw")
        service.bootstrapAdmin("other", "pw")

        assertEquals(listOf(UserDto(1, "admin", true)), service.listUsers())
    }


    @Test
    fun `a changed ADMIN_PASSWORD replaces the admin's password on the next start and ends its sessions`() = runBlocking {
        service.bootstrapAdmin("admin", "old")
        service.login(LoginRequest("admin", "old")).getOrNull()!!

        service.bootstrapAdmin("admin", "new")

        assertTrue(sessions.stored.isEmpty())
        assertTrue(service.login(LoginRequest("admin", "old")).isLeft())
        assertTrue(service.login(LoginRequest("admin", "new")).isRight())
    }

    @Test
    fun `an unchanged ADMIN_PASSWORD keeps the admin's sessions`() = runBlocking {
        service.bootstrapAdmin("admin", "pw")
        service.login(LoginRequest("admin", "pw")).getOrNull()!!

        service.bootstrapAdmin("admin", "pw")

        assertEquals(1, sessions.stored.size)
    }

    @Test
    fun `ADMIN_USERNAME naming a regular user does not change that user's password`() = runBlocking {
        service.bootstrapAdmin("admin", "pw")
        users.create("ayse", PasswordHasher.hash("ayse-pw"), isAdmin = false)

        service.bootstrapAdmin("ayse", "taken-over")

        assertTrue(service.login(LoginRequest("ayse", "ayse-pw")).isRight())
    }

    @Test
    fun `bootstrapAdmin needs both username and password`() = runBlocking {
        service.bootstrapAdmin("admin", null)
        service.bootstrapAdmin(null, "pw")
        service.bootstrapAdmin("", "pw")

        assertTrue(service.listUsers().isEmpty())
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

    @Test
    fun `currentUserOrNull is null outside a request`(): Unit = runBlocking {
        val context = UserContextFactory("/data/users").of(User(7, "ayse", "hash", isAdmin = false))
        assertEquals("ayse", withContext(context) { currentUserOrNull()?.username })
        assertNull(currentUserOrNull())
    }

    /** Runs [block] as the request of user [id], the way authenticated routes do. */
    private suspend fun <T> actingAs(id: Int, block: suspend () -> T): T =
        withContext(fixture.contexts.of(users.byId(id)!!)) { block() }
}
