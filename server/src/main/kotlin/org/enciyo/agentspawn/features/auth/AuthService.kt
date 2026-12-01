package org.enciyo.agentspawn.features.auth

import arrow.core.Either
import arrow.core.getOrElse
import arrow.core.raise.either
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.api.CreateUserRequest
import org.enciyo.agentspawn.api.LoginRequest
import org.enciyo.agentspawn.api.LoginResponse
import org.enciyo.agentspawn.api.UserDto
import org.enciyo.agentspawn.features.agent.AgentRepository
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.SQLException
import java.util.Base64
import java.util.UUID
import kotlin.time.Duration.Companion.days

class AuthService(
    private val users: UserRepository,
    private val sessions: SessionRepository,
    private val contexts: UserContextFactory,
    private val provisioner: UserProvisioner,
    private val agents: AgentRepository,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun login(request: LoginRequest): Either<AppError, LoginResponse> = either {
        val user = users.byUsername(request.username)
        // Unknown users still pay for one hash check, so response time does not reveal which usernames exist
        val passwordMatches = PasswordHasher.verify(request.password, user?.passwordHash ?: dummyHash)
        if (user == null || !passwordMatches) raise(INVALID_LOGIN)

        val token = newToken()
        sessions.create(user.id, sha256Hex(token), expiresAt = clock() + SESSION_TTL_MS)
        LoginResponse(token = token, user = user.toDto())
    }

    suspend fun logout(token: String) {
        sessions.delete(sha256Hex(token))
    }

    /** The token's user, or null when the token is unknown, expired or its user was deleted. */
    suspend fun authenticate(token: String): UserContext? {
        val userId = sessions.userIdFor(sha256Hex(token), clock()) ?: return null
        return users.byId(userId)?.let(contexts::of)
    }

    suspend fun createUser(request: CreateUserRequest): Either<AppError, UserDto> = either {
        val passwordHash = PasswordHasher.hash(request.password)
        val user = Either.catch { users.create(request.username, passwordHash, request.isAdmin) }
            .mapLeft { error ->
                if (error.isUniqueViolation()) AppError.Conflict("Username already taken: ${request.username}")
                else AppError.Internal(error.message ?: "Could not create user")
            }
            .bind()
        provisioner.ensure(contexts.of(user))
        user.toDto()
    }

    /** Removes the Linux account first; deleting the row also drops the user's sessions and agents. */
    suspend fun deleteUser(id: Int): Either<AppError, Unit> = either {
        val user = users.byId(id) ?: raise(AppError.NotFound("User not found: $id"))
        provisioner.remove(contexts.of(user))
        users.delete(user.id)
    }

    suspend fun listUsers(): List<UserDto> = users.all().map { it.toDto() }

    /**
     * Creates the first admin from [username]/[password] when no user exists yet, and gives it the agents
     * created before there were users. Does nothing once any user exists.
     */
    suspend fun bootstrapAdmin(username: String?, password: String?) {
        if (users.count() > 0) return
        if (username.isNullOrBlank() || password.isNullOrBlank()) {
            println("[Auth] No users yet; set ADMIN_USERNAME and ADMIN_PASSWORD to create the first admin")
            return
        }
        val admin = createUser(CreateUserRequest(username, password, isAdmin = true))
            .getOrElse { error("Could not create admin user: ${it.message}") }
        agents.assignOrphansTo(admin.id)
    }

    private fun newToken(): String {
        val bytes = ByteArray(TOKEN_BYTES).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private companion object {
        const val TOKEN_BYTES = 32
        val SESSION_TTL_MS = 30.days.inWholeMilliseconds

        /** One message for both an unknown user and a wrong password. */
        val INVALID_LOGIN = AppError.Unauthorized("Invalid username or password")

        val random = SecureRandom()

        /** Hash of a random password nobody knows; checked against when the username is unknown. */
        val dummyHash by lazy { PasswordHasher.hash(UUID.randomUUID().toString()) }
    }
}

/** Only the SHA-256 of a session token is stored, so a leaked database does not leak live tokens. */
private fun sha256Hex(token: String): String =
    MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).toHexString()

/** SQLState of a unique constraint violation (Postgres and H2). */
private const val UNIQUE_VIOLATION = "23505"

private fun Throwable.isUniqueViolation() = this is SQLException && sqlState == UNIQUE_VIOLATION

private fun User.toDto() = UserDto(id = id, username = username, isAdmin = isAdmin)
