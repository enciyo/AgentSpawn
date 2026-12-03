package org.enciyo.agentspawn.features.agent

import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.enciyo.agentspawn.api.AgentDto
import org.enciyo.agentspawn.api.AgentLifecycleEvent
import org.enciyo.agentspawn.api.AgentProvider
import org.enciyo.agentspawn.api.AgentStatus
import org.enciyo.agentspawn.api.AgentUsage
import org.enciyo.agentspawn.api.CreateAgentRequest
import org.enciyo.agentspawn.api.CreateUserRequest
import org.enciyo.agentspawn.api.LoginResponse
import org.enciyo.agentspawn.cli.FileCli
import org.enciyo.agentspawn.cli.GitCli
import org.enciyo.agentspawn.cli.GitHubCli
import org.enciyo.agentspawn.cli.ProcessLauncher
import org.enciyo.agentspawn.cli.acp.AcpAgent
import org.enciyo.agentspawn.cli.agent.AgentCli
import org.enciyo.agentspawn.cli.agent.AgentProviderFactory
import org.enciyo.agentspawn.configurePlugins
import org.enciyo.agentspawn.configureRouting
import org.enciyo.agentspawn.connectTestDatabase
import org.enciyo.agentspawn.features.agent.model.Agent
import org.enciyo.agentspawn.features.auth.AuthService
import org.enciyo.agentspawn.features.auth.FakeUsers
import org.enciyo.agentspawn.features.auth.RecordingLogins
import org.enciyo.agentspawn.features.auth.RecordingProvisioner
import org.enciyo.agentspawn.features.auth.PersonalTokenRepositoryImpl
import org.enciyo.agentspawn.features.auth.SessionRepositoryImpl
import org.enciyo.agentspawn.features.auth.User
import org.enciyo.agentspawn.features.auth.UserContext
import org.enciyo.agentspawn.features.auth.UserContextFactory
import org.enciyo.agentspawn.features.auth.UserRepository
import org.enciyo.agentspawn.features.auth.UserRepositoryImpl
import org.enciyo.agentspawn.features.github.GithubService
import org.enciyo.agentspawn.features.process.ProcessService
import org.enciyo.agentspawn.features.secrets.FakeSecretStore
import org.koin.dsl.module
import org.koin.ktor.plugin.Koin
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A user sees and acts on only their own chats, lifecycle events and processes.
 * Example: Bora asks for Ayşe's chat by its id and gets the same 404 as for a chat that does not exist.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnershipTest {

    private val usersRoot = Files.createTempDirectory("users").toFile().canonicalPath
    private val contexts = UserContextFactory(usersRoot)
    private val users = UserRepositoryImpl()
    private val agents = AgentRepositoryImpl()
    private val authService = AuthService(
        users = users,
        sessions = SessionRepositoryImpl(),
        personalTokens = PersonalTokenRepositoryImpl(),
        contexts = contexts,
        provisioner = RecordingProvisioner(),
        logins = RecordingLogins(),
    )

    private val shell = RecordingShell()
    private val scope = CoroutineScope(SupervisorJob())
    private val hub = AgentStreamHub()
    private val githubService = GithubService(GitCli(shell), GitHubCli(shell), FakeSecretStore())

    // A background run stops when the agent starts: the recording shell never creates the chat folder (its cwd)
    private val agentCli = FakeAgentCli(AcpAgent(command = "true", launcher = ProcessLauncher(isolationEnabled = false)))
    private val service = AgentService(
        providerFactory = object : AgentProviderFactory {
            override fun provide(provider: AgentProvider): AgentCli = agentCli
        },
        scope = scope,
        agentRepository = agents,
        githubService = githubService,
        streamHub = hub,
        fileCli = FileCli(shell),
    )
    private val processes = mutableListOf<Process>()
    private val json = Json { ignoreUnknownKeys = true }

    private lateinit var userA: UserContext
    private lateinit var userB: UserContext

    @BeforeTest
    fun setUp() = runBlocking {
        connectTestDatabase()
        userA = createUser("ayse")
        userB = createUser("bora")
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        processes.forEach { it.destroyForcibly() }
        File(usersRoot).deleteRecursively()
    }

    @Test
    fun `user B cannot read user A agent`() = routeTest {
        chatOf(userA, "a1")

        val response = client.get("/agents/a1") { bearerAuth(login(userB)) }

        assertEquals(HttpStatusCode.NotFound, response.status)
    }

    @Test
    fun `usage of each turn adds up on the chat total`() = runBlocking {
        chatOf(userA, "a1")

        agents.addUsage("a1", userA.userId, AgentUsage(inputTokens = 100, outputTokens = 10, costUsd = 0.25))
        val total = agents.addUsage("a1", userA.userId, AgentUsage(inputTokens = 50, outputTokens = 5, costUsd = 0.5))

        assertEquals(AgentUsage(inputTokens = 150, outputTokens = 15, costUsd = 0.75), total)
        assertEquals(total, agents.agentById("a1", userA.userId)?.usage)
    }

    @Test
    fun `user B cannot add usage to A agent`() = runBlocking {
        chatOf(userA, "a1")

        assertFailsWith<IllegalArgumentException> { agents.addUsage("a1", userB.userId, AgentUsage(inputTokens = 1)) }
        assertEquals(AgentUsage(), agents.agentById("a1", userA.userId)?.usage)
    }

    @Test
    fun `user B list excludes A agents`() = routeTest {
        chatOf(userA, "a1")
        chatOf(userB, "b1")

        val response = client.get("/agents/list") { bearerAuth(login(userB)) }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(listOf("b1"), json.decodeFromString<List<AgentDto>>(response.bodyAsText()).map { it.id })
    }

    @Test
    fun `user B cannot delete or cancel A agent`() = routeTest {
        chatOf(userA, "a1")
        chatOf(userA, "a2", status = AgentStatus.RUNNING)
        val token = login(userB)

        assertEquals(HttpStatusCode.NotFound, client.delete("/agents/a1") { bearerAuth(token) }.status)
        assertEquals(HttpStatusCode.NotFound, client.post("/agents/a2/cancel") { bearerAuth(token) }.status)

        assertEquals(AgentStatus.COMPLETED, agents.agentById("a1", userA.userId)?.status)
        assertEquals(AgentStatus.RUNNING, agents.agentById("a2", userA.userId)?.status)
    }

    @Test
    fun `B stream of A chat is 404`() = routeTest {
        chatOf(userA, "a1")

        val other = client.get("/agents/a1/stream") { bearerAuth(login(userB)) }
        val own = client.get("/agents/a1/stream") { bearerAuth(login(userA)) }

        assertEquals(HttpStatusCode.NotFound, other.status)
        // The owner still gets the stream: a finished chat sends only its status
        assertEquals(HttpStatusCode.OK, own.status)
        val body = own.bodyAsText()
        assertTrue("COMPLETED" in body, body)
    }

    @Test
    fun `lifecycle events are per user`() = runTest {
        val bEvents = lifecycleOf(userB)

        hub.emitLifecycle(userA.userId, statusChanged("a1"))
        hub.emitLifecycle(userB.userId, statusChanged("b1"))
        runCurrent()

        assertEquals(listOf(statusChanged("b1")), bEvents)
    }

    @Test
    fun `provider login change reaches only that user`() = runTest {
        val aEvents = lifecycleOf(userA)
        val bEvents = lifecycleOf(userB)

        withContext(userA) { service.logout("claude") }
        runCurrent()

        assertEquals(listOf(AgentLifecycleEvent.ProviderAuthChanged("claude", false)), aEvents)
        assertEquals(emptyList(), bEvents)
    }

    @Test
    fun `new chat belongs to its creator`() = runTest {
        val bEvents = lifecycleOf(userB)

        val created = withContext(userA) { service.create(scratchRequest()) }.getOrNull()
        awaitRuns()
        runCurrent()

        assertNotNull(created)
        assertEquals(userA.userId, created.userId)
        assertNotNull(agents.agentById(created.id, userA.userId))
        assertNull(agents.agentById(created.id, userB.userId))
        assertEquals(emptyList(), bEvents)
    }

    @Test
    fun `clear removes only the caller's cursor chats`() = runTest {
        chatOf(userA, "a1", provider = AgentProvider.Cursor.name)
        chatOf(userB, "b1", provider = AgentProvider.Cursor.name)

        withContext(userA) { service.clear() }
        awaitRuns()

        assertNull(agents.agentById("a1", userA.userId))
        assertNotNull(agents.agentById("b1", userB.userId))
    }

    @Test
    fun `cleanup removes worktree as owner`() = runTest {
        oldPrChatOf(userA, "a1")

        cleanup(users).cleanUp()

        // Both the change check (`git status`) and the removal run as the owner
        val removal = shell.calls.singleOrNull { "rm -rf ~/projects/a1" in it.command }
        assertEquals(userA.userId, removal?.userId, shell.calls.joinToString { it.command })
        assertEquals(setOf<Int?>(userA.userId), shell.calls.map { it.userId }.toSet())
    }

    @Test
    fun `cleanup skips a chat whose owner is gone`() = runTest {
        oldPrChatOf(userA, "a1")

        // A repository that knows no user stands in for an owner deleted while the cleanup ran
        cleanup(FakeUsers()).cleanUp()

        assertEquals(emptyList(), shell.calls.map { it.command })
    }

    @Test
    fun `non admin sees and stops only own processes`() {
        val a = sleeper()
        val b = sleeper()
        val service = ProcessService(isolationEnabled = true, linuxUserOf = ownersOf(a to userA, b to userB))

        val visible = service.list(userB).map { it.pid }

        assertTrue(b.pid() in visible)
        assertFalse(a.pid() in visible)
        assertTrue(service.kill(userB, a.pid()).isLeft())
        assertTrue(a.isAlive)
        assertTrue(service.kill(userB, b.pid()).isRight())
    }

    @Test
    fun `admin and dev mode see every process`() {
        val a = sleeper()
        val b = sleeper()
        val owners = ownersOf(a to userA, b to userB)
        val admin = contexts.of(User(id = 3, username = "admin", passwordHash = "", isAdmin = true))

        val adminSees = ProcessService(isolationEnabled = true, linuxUserOf = owners).list(admin).map { it.pid }
        // With isolation off every child runs as the server user, so there is nothing to tell apart
        val devSees = ProcessService(isolationEnabled = false, linuxUserOf = owners).list(userB).map { it.pid }

        assertTrue(adminSees.containsAll(listOf(a.pid(), b.pid())))
        assertTrue(devSees.containsAll(listOf(a.pid(), b.pid())))
    }

    /** The production plugins and routes over the H2 repositories and the real [AgentService]. */
    private fun routeTest(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        install(Koin) {
            modules(module {
                single { authService }
                single { service }
            })
        }
        application {
            configurePlugins()
            configureRouting()
        }
        block()
    }

    private suspend fun ApplicationTestBuilder.login(user: UserContext): String {
        val response = client.post("/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"username":"${user.username}","password":"$PASSWORD"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, "login of ${user.username}")
        return json.decodeFromString<LoginResponse>(response.bodyAsText()).token
    }

    private suspend fun createUser(username: String): UserContext {
        val dto = authService.createUser(CreateUserRequest(username, PASSWORD)).getOrNull()!!
        return contexts.of(users.byId(dto.id)!!).also { File(it.home).mkdirs() }
    }

    private suspend fun chatOf(
        owner: UserContext,
        chatId: String,
        status: AgentStatus = AgentStatus.COMPLETED,
        provider: String = "claude",
        repository: String = "",
    ) = agents.addAgent(
        Agent(
            name = chatId,
            chatId = chatId,
            text = "prompt",
            repository = repository,
            ref = "main",
            branchName = "feature",
            provider = provider,
            status = status,
            lastModel = "model",
            userId = owner.userId,
        )
    )

    /** A pushed chat whose PR is older than the retention and whose worktree is in the owner's home. */
    private suspend fun oldPrChatOf(owner: UserContext, chatId: String) {
        chatOf(owner, chatId, repository = "owner/name")
        agents.updatePrOpenedAt(chatId, owner.userId, epochMillis = 0)
        File(owner.home, "projects/$chatId").mkdirs()
    }

    private fun cleanup(users: UserRepository) = WorktreeCleanup(
        scope = scope,
        agentRepository = agents,
        githubService = githubService,
        fileCli = FileCli(shell),
        users = users,
        contexts = contexts,
    )

    /** Collects [user]'s lifecycle events from now on, the way the `agents/events` route does. */
    private fun TestScope.lifecycleOf(user: UserContext): List<AgentLifecycleEvent> {
        val events = mutableListOf<AgentLifecycleEvent>()
        backgroundScope.launch(user, start = CoroutineStart.UNDISPATCHED) {
            service.lifecycleEvents().toList(events)
        }
        return events
    }

    private suspend fun awaitRuns() = scope.coroutineContext.job.children.toList().joinAll()

    private fun statusChanged(chatId: String) = AgentLifecycleEvent.AgentStatusChanged(chatId, AgentStatus.RUNNING)

    private fun sleeper(): Process = ProcessBuilder("sleep", "30").start().also(processes::add)

    private fun ownersOf(vararg owners: Pair<Process, UserContext>): (ProcessHandle) -> String? {
        val byPid = owners.associate { (process, user) -> process.pid() to user.linuxUser }
        return { byPid[it.pid()] }
    }

    private fun scratchRequest() = CreateAgentRequest(
        prompt = "hello",
        repository = "",
        ref = "",
        branchName = "",
        provider = "claude",
        model = "",
    )

    private companion object {
        const val PASSWORD = "password-123"
    }
}
