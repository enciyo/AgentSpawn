package org.enciyo.agentspawn.features.auth

import arrow.core.Either
import arrow.core.getOrElse
import arrow.core.raise.either
import arrow.core.raise.ensure
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.api.CreatePersonalTokenRequest
import org.enciyo.agentspawn.api.CreateUserRequest
import org.enciyo.agentspawn.api.LoginRequest
import org.enciyo.agentspawn.api.LoginResponse
import org.enciyo.agentspawn.api.PersonalTokenCreated
import org.enciyo.agentspawn.api.PersonalTokenDto
import org.enciyo.agentspawn.api.UserDto
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.SQLException
import java.util.Base64
import java.util.UUID
import kotlin.time.Duration.Companion.days

class AuthService(
    private val users: UserRepository,
    private val sessions: SessionRepository,
    private val personalTokens: PersonalTokenRepository,
    private val contexts: UserContextFactory,
    private val provisioner: UserProvisioner,
    private val logins: PendingLogins,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val throttle = LoginThrottle(clock)

    suspend fun login(request: LoginRequest): Either<AppError, LoginResponse> = either {
        // Agents can reach the API too; a locked name gets the wrong-password answer, whether or not it exists
        ensure(throttle.tryAttempt(request.username)) { INVALID_LOGIN }
        val user = users.byUsername(request.username)
        // Unknown users still pay for one hash check, so response time does not reveal which usernames exist
        val passwordMatches = PasswordHasher.verify(request.password, user?.passwordHash ?: dummyHash)
        if (user == null || !passwordMatches) raise(INVALID_LOGIN)
        throttle.reset(request.username)

        val token = newToken()
        sessions.create(user.id, sha256Hex(token), expiresAt = clock() + SESSION_TTL_MS)
        LoginResponse(token = token, user = user.toDto())
    }

    suspend fun logout(token: String) {
        sessions.delete(sha256Hex(token))
    }

    /** The token's user, or null when the token is unknown, expired, revoked or its user was deleted. */
    suspend fun authenticate(token: String): UserContext? {
        val hash = sha256Hex(token)
        val userId = sessions.userIdFor(hash, clock()) ?: personalTokens.userIdFor(hash) ?: return null
        return users.byId(userId)?.let(contexts::of)
    }

    suspend fun listPersonalTokens(): List<PersonalTokenDto> = personalTokens.forUser(currentUser().userId)

    /** Creates a token that never expires until revoked. The raw token is returned only here. */
    suspend fun createPersonalToken(request: CreatePersonalTokenRequest): Either<AppError, PersonalTokenCreated> =
        either {
            val name = request.name.trim()
            ensure(name.isNotEmpty() && name.length <= MAX_TOKEN_NAME) {
                AppError.BadRequest("Token name must be 1-$MAX_TOKEN_NAME characters")
            }
            val token = PERSONAL_TOKEN_PREFIX + newToken()
            val info = personalTokens.create(currentUser().userId, name, sha256Hex(token), clock())
            PersonalTokenCreated(token = token, info = info)
        }

    suspend fun revokePersonalToken(id: Int): Either<AppError, Unit> = either {
        ensure(personalTokens.delete(id, currentUser().userId)) { AppError.NotFound("Token not found: $id") }
    }

    suspend fun createUser(request: CreateUserRequest): Either<AppError, UserDto> = either {
        val passwordHash = PasswordHasher.hash(request.password)
        val user = Either.catch { users.create(request.username, passwordHash, request.isAdmin) }
            .mapLeft { error ->
                if (error.isUniqueViolation()) {
                    AppError.Conflict("Username already taken: ${request.username}")
                } else {
                    // The driver message may contain SQL, so it is logged instead of sent to the client
                    println("[Auth] could not create user ${request.username}: ${error.message}")
                    AppError.Internal("Could not create user")
                }
            }
            .bind()
        // No user row without a Linux account behind it
        provisioner.ensure(contexts.of(user))
            .onLeft { users.delete(user.id) }
            .bind()
        user.toDto()
    }

    /**
     * Deletes user [id] on behalf of [currentUser], who may not delete themself, and never the last admin.
     * Revokes the user's sessions, cancels their pending login and removes the Linux account (killing its
     * processes) first; deleting the row also drops the user's agents. If the account cannot be removed,
     * the row stays so the delete can be retried, and the user stays logged out.
     */
    suspend fun deleteUser(id: Int): Either<AppError, Unit> = either {
        val user = users.byId(id) ?: raise(AppError.NotFound("User not found: $id"))
        ensure(user.id != currentUser().userId) { AppError.BadRequest("You cannot delete your own account") }
        ensure(!user.isAdmin || users.all().count { it.isAdmin } > 1) {
            AppError.Conflict("Cannot delete the last admin")
        }
        // Logged out first, so the user cannot start new processes after pkill has run
        sessions.deleteForUser(user.id)
        logins.forget(user.id)
        provisioner.remove(contexts.of(user)).bind()
        users.delete(user.id)
    }

    suspend fun listUsers(): List<UserDto> = users.all().map { it.toDto() }

    /**
     * Creates the first admin from [username]/[password] when no user exists yet. Later starts keep that admin's
     * password in sync with ADMIN_PASSWORD, so changing it in .env and restarting takes effect.
     */
    suspend fun bootstrapAdmin(username: String?, password: String?) {
        if (users.count() == 0L) return createFirstAdmin(username, password)
        if (username.isNullOrBlank() || password.isNullOrBlank()) return
        // Only an existing admin: ADMIN_USERNAME must not reset a regular user's password
        val admin = users.byUsername(username)?.takeIf { it.isAdmin } ?: return
        if (PasswordHasher.verify(password, admin.passwordHash)) return
        users.updatePasswordHash(admin.id, PasswordHasher.hash(password))
        // Sessions opened with the old password end too
        sessions.deleteForUser(admin.id)
        println("[Auth] Admin password for '$username' updated from ADMIN_PASSWORD")
    }

    private suspend fun createFirstAdmin(username: String?, password: String?) {
        if (username.isNullOrBlank() || password.isNullOrBlank()) {
            println("[Auth] No users yet; set ADMIN_USERNAME and ADMIN_PASSWORD to create the first admin")
            return
        }
        createUser(CreateUserRequest(username, password, isAdmin = true))
            .getOrElse { error("Could not create admin user: ${it.message}") }
    }

    private fun newToken(): String {
        val bytes = ByteArray(TOKEN_BYTES).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private companion object {
        const val TOKEN_BYTES = 32
        const val MAX_TOKEN_NAME = 64

        /** Tells a personal token apart from a session token at a glance, e.g. in a leaked config. */
        const val PERSONAL_TOKEN_PREFIX = "asp_"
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
