package org.enciyo.agentspawn.features.auth

import arrow.core.Either
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.api.PersonalTokenDto
import java.sql.SQLException

/** In-memory fakes for the dependencies of [AuthService], shared by the service and route tests. */
internal class FakeUsers : UserRepository {
    val rows = mutableListOf<User>()
    private var nextId = 1

    /** When set, [create] throws it instead of storing the user. */
    var createError: Exception? = null

    override suspend fun create(username: String, passwordHash: String, isAdmin: Boolean): User {
        createError?.let { throw it }
        // Same SQLState Postgres and H2 report for a unique constraint violation
        if (rows.any { it.username == username }) throw SQLException("duplicate username", "23505")
        return User(nextId++, username, passwordHash, isAdmin).also(rows::add)
    }

    override suspend fun byId(id: Int) = rows.firstOrNull { it.id == id }
    override suspend fun byUsername(username: String) = rows.firstOrNull { it.username == username }
    override suspend fun all() = rows.toList()
    override suspend fun updatePasswordHash(id: Int, passwordHash: String) {
        rows.replaceAll { if (it.id == id) it.copy(passwordHash = passwordHash) else it }
    }
    override suspend fun delete(id: Int) {
        rows.removeAll { it.id == id }
    }

    override suspend fun count() = rows.size.toLong()
}

internal class FakeSessions(private val calls: MutableList<String> = mutableListOf()) : SessionRepository {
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
        calls += "revoke sessions $userId"
        stored.values.removeAll { it.first == userId }
    }
}

internal class FakePersonalTokens : PersonalTokenRepository {
    private class Row(val dto: PersonalTokenDto, val userId: Int, val tokenHash: String)

    private val rows = mutableListOf<Row>()
    private var nextId = 1

    val hashes get() = rows.map { it.tokenHash }

    override suspend fun create(userId: Int, name: String, tokenHash: String, createdAt: Long) =
        PersonalTokenDto(nextId++, name, createdAt).also { rows += Row(it, userId, tokenHash) }

    override suspend fun userIdFor(tokenHash: String) = rows.firstOrNull { it.tokenHash == tokenHash }?.userId
    override suspend fun forUser(userId: Int) = rows.filter { it.userId == userId }.map { it.dto }
    override suspend fun delete(id: Int, userId: Int) = rows.removeAll { it.dto.id == id && it.userId == userId }
}

/** Records into [calls], which [RecordingLogins] and [FakeSessions] can share to show the order of all three. */
internal class RecordingProvisioner(val calls: MutableList<String> = mutableListOf()) : UserProvisioner {
    var ensureResult: Either<AppError, Unit> = Either.Right(Unit)
    var removeResult: Either<AppError, Unit> = Either.Right(Unit)

    override suspend fun ensure(user: UserContext): Either<AppError, Unit> {
        calls += "ensure ${user.linuxUser}"
        return ensureResult
    }

    override suspend fun remove(user: UserContext): Either<AppError, Unit> {
        calls += "remove ${user.linuxUser}"
        return removeResult
    }
}

internal class RecordingLogins(val calls: MutableList<String> = mutableListOf()) : PendingLogins {
    override fun forget(userId: Int) {
        calls += "forget login $userId"
    }
}


/** An [AuthService] over fresh fakes; [now] is the clock. */
internal class AuthFixture(var now: Long = 1_000_000L) {
    /** Session, login and provisioner calls in the order they happened. */
    val calls = mutableListOf<String>()
    val users = FakeUsers()
    val sessions = FakeSessions(calls)
    val personalTokens = FakePersonalTokens()
    val provisioner = RecordingProvisioner(calls)
    val logins = RecordingLogins(calls)
    val contexts = UserContextFactory("/data/users")
    val service = AuthService(
        users = users,
        sessions = sessions,
        personalTokens = personalTokens,
        contexts = contexts,
        provisioner = provisioner,
        logins = logins,
        clock = { now },
    )
}
