package org.enciyo.agentspawn.features.auth

import arrow.core.Either
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.api.AgentDto
import org.enciyo.agentspawn.api.AgentStatus
import org.enciyo.agentspawn.features.agent.AgentRepository
import org.enciyo.agentspawn.features.agent.model.Agent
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

/** Only [assignOrphansTo] is used by AuthService. */
internal class FakeAgents : AgentRepository {
    val orphanOwners = mutableListOf<Int>()

    override suspend fun assignOrphansTo(userId: Int) {
        orphanOwners += userId
    }

    override suspend fun allAgents(userId: Int): List<AgentDto> = unused()
    override suspend fun agentById(id: String, userId: Int): AgentDto? = unused()
    override suspend fun addAgent(agent: Agent): AgentDto = unused()
    override suspend fun removeAgens(ids: List<String>, userId: Int) = unused()
    override suspend fun updateStatus(chatId: String, userId: Int, status: AgentStatus): AgentDto = unused()
    override suspend fun updateSessionId(chatId: String, userId: Int, sessionId: String) = unused()
    override suspend fun updateLastModel(chatId: String, userId: Int, model: String) = unused()
    override suspend fun updatePrOpenedAt(chatId: String, userId: Int, epochMillis: Long) = unused()
    override suspend fun prOpenedBefore(epochMillis: Long): List<AgentDto> = unused()

    private fun unused(): Nothing = error("Not used by AuthService")
}

/** An [AuthService] over fresh fakes; [now] is the clock. */
internal class AuthFixture(var now: Long = 1_000_000L) {
    /** Session, login and provisioner calls in the order they happened. */
    val calls = mutableListOf<String>()
    val users = FakeUsers()
    val sessions = FakeSessions(calls)
    val provisioner = RecordingProvisioner(calls)
    val logins = RecordingLogins(calls)
    val agents = FakeAgents()
    val contexts = UserContextFactory("/data/users")
    val service = AuthService(
        users = users,
        sessions = sessions,
        contexts = contexts,
        provisioner = provisioner,
        agents = agents,
        logins = logins,
        clock = { now },
    )
}
