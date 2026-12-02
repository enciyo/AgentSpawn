package org.enciyo.agentspawn.features.agent

import arrow.core.Either
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.api.AgentProvider
import org.enciyo.agentspawn.api.CreateAgentRequest
import org.enciyo.agentspawn.cli.FileCli
import org.enciyo.agentspawn.cli.Folders
import org.enciyo.agentspawn.cli.GitCli
import org.enciyo.agentspawn.cli.GitHubCli
import org.enciyo.agentspawn.cli.InteractiveLogin
import org.enciyo.agentspawn.cli.ProcessLauncher
import org.enciyo.agentspawn.cli.acp.AcpAgent
import org.enciyo.agentspawn.cli.agent.AgentCli
import org.enciyo.agentspawn.cli.agent.AgentProviderFactory
import org.enciyo.agentspawn.cli.providers.ClaudeCli
import org.enciyo.agentspawn.connectTestDatabase
import org.enciyo.agentspawn.features.auth.User
import org.enciyo.agentspawn.features.auth.UserContext
import org.enciyo.agentspawn.features.auth.UserContextFactory
import org.enciyo.agentspawn.features.auth.UserRepositoryImpl
import org.enciyo.agentspawn.features.auth.currentUser
import org.enciyo.agentspawn.features.github.GithubService
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Paths, caches, background runs and logins belong to the user of the request.
 * Example: users 1 and 2 ask for the same provider's models; each gets the list its own CLI reported.
 */
class UserScopedStateTest {

    // Canonical, so paths printed by child processes (`pwd`) compare equal on macOS (/var -> /private/var)
    private val usersRoot = Files.createTempDirectory("users").toFile().canonicalPath
    private val contexts = UserContextFactory(usersRoot)
    private val userA = user(1, "ayse")
    private val userB = user(2, "bora")

    private val shell = RecordingShell()
    private val launcher = ProcessLauncher(isolationEnabled = false)
    private val agentCli = FakeAgentCli(AcpAgent(command = "sh ${fakeAcpAgent()}", launcher = launcher))
    private val scope = CoroutineScope(SupervisorJob())
    private val githubService = GithubService(GitCli(shell), GitHubCli(shell))
    private val service = AgentService(
        providerFactory = object : AgentProviderFactory {
            override fun provide(provider: AgentProvider): AgentCli = agentCli
        },
        scope = scope,
        agentRepository = AgentRepositoryImpl(),
        githubService = githubService,
        streamHub = AgentStreamHub(),
        fileCli = FileCli(shell),
    )

    @BeforeTest
    fun setUp() {
        connectTestDatabase()
        // Chats reference their owner, so users 1 and 2 exist in the database too
        runBlocking {
            UserRepositoryImpl().run {
                create(userA.username, passwordHash = "", isAdmin = false)
                create(userB.username, passwordHash = "", isAdmin = false)
            }
        }
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        File(usersRoot).deleteRecursively()
    }

    @Test
    fun `background run keeps the user`() = runTest {
        val created = withContext(userA) { service.create(scratchRequest()) }
        assertTrue(created.isRight())
        awaitRuns()

        // `git init` of the scratch workspace runs inside the launched run
        assertTrue(shell.calls.isNotEmpty())
        assertEquals(setOf(userA.userId), shell.calls.map { it.userId }.toSet())
    }

    @Test
    fun `models cache is per user`() = runTest {
        val a = withContext(userA) { service.models("claude") }
        val b = withContext(userB) { service.models("claude") }

        // The fake agent names its model after its HOME and cwd: both must be the user's home
        assertEquals(Either.Right(listOf("home-1-cwd-1")), a)
        assertEquals(Either.Right(listOf("home-2-cwd-2")), b)
    }

    @Test
    fun `login status cache is per user`() = runTest {
        val a = withContext(userA) { service.status("claude") }
        val b = withContext(userB) { service.status("claude") }

        assertEquals("ayse", a.getOrNull()?.output)
        assertEquals("bora", b.getOrNull()?.output)
    }

    @Test
    fun `cursor session clear runs as the user`() = runTest {
        withContext(userA) { service.clear() }
        awaitRuns()

        assertEquals(listOf<Int?>(userA.userId), agentCli.clearedBy)
    }

    @Test
    fun `project dir is under user home`() = runTest {
        withContext(userA) { assertEquals("${userA.home}/projects/c1", Folders.getProjectDir("c1")) }
    }

    @Test
    fun `same repo for two users gives two clones`() = runTest {
        val a = withContext(userA) { Folders.getRepoDir("owner/name") }
        val b = withContext(userB) { Folders.getRepoDir("owner/name") }
        assertEquals("${userA.home}/.agentspawn/repos/owner_name", a)
        assertEquals("${userB.home}/.agentspawn/repos/owner_name", b)

        // A already has its clone and only fetches; B gets a clone of its own
        File(a, ".git").mkdirs()
        withContext(userA) { githubService.createWorktree(id = "c1", repoUrl = "owner/name") }
        withContext(userB) { githubService.createWorktree(id = "c2", repoUrl = "owner/name") }
        assertTrue(shell.commandsOf(userA).none { "repo clone" in it })
        assertTrue(shell.commandsOf(userB).any { "repo clone" in it })
    }

    @Test
    fun `github branch cache is per user`() = runTest {
        shell.output = { "${currentUser().username}-main" }

        val a = withContext(userA) { githubService.searchBranches(key = "", repo = "owner/name") }
        val b = withContext(userB) { githubService.searchBranches(key = "", repo = "owner/name") }

        assertEquals(Either.Right(listOf("ayse-main")), a)
        assertEquals(Either.Right(listOf("bora-main")), b)
    }

    @Test
    fun `claude sessions are listed under the user home`() = runTest {
        val claude = ClaudeCli(shell, FileCli(shell), launcher)

        withContext(userA) { claude.listChats() }

        // Claude names a session folder after its cwd: <home>/projects/<chatId> -> -<home>-projects-<chatId>
        val key = "${userA.home}/projects".replace(Regex("[^A-Za-z0-9]"), "-")
        assertTrue(shell.calls.single().command.contains(".claude/projects/$key-*/*.jsonl"), shell.calls.single().command)
    }

    @Test
    fun `claude reads the mcp config as the user`() = runTest {
        // Read by the server (root), a link the user planted at ~/.agentspawn/mcp.json would hand them
        // another user's MCP tokens; the user's own process can only open what the user can
        shell.output = { """{"mcpServers":{"docs":{"command":"npx","env":{"TOKEN":"t"}}}}""" }
        val claude = ClaudeCli(shell, FileCli(shell), launcher)

        val servers = withContext(userA) { claude.mcpServers() }

        assertEquals(listOf("cat ~/.agentspawn/mcp.json"), shell.commandsOf(userA).map { it.trim() })
        assertEquals("docs", servers.single().jsonObject["name"]?.jsonPrimitive?.content)
    }

    @Test
    fun `claude hands sse endpoints to the agent as sse and others as http`() = runTest {
        shell.output = {
            """{"mcpServers":{"jira":{"url":"https://jira.example.com/sse"},"docs":{"url":"https://docs.example.com/mcp"}}}"""
        }
        val claude = ClaudeCli(shell, FileCli(shell), launcher)

        val servers = withContext(userA) { claude.mcpServers() }

        val types = servers.associate { server ->
            val fields = server.jsonObject
            fields.getValue("name").jsonPrimitive.content to fields.getValue("type").jsonPrimitive.content
        }
        assertEquals(mapOf("jira" to "sse", "docs" to "http"), types)
    }

    @Test
    fun `login runs in the user home`() = runTest {
        // An isolated uid may not be able to read the server's working directory
        val login = InteractiveLogin("sh -c 'pwd; sleep 0.5'", launcher)

        val result = login.start(userA, waitSeconds = 5)

        assertEquals(userA.home, result.getOrNull()?.output)
    }

    @Test
    fun `cancelled login no longer waits for a code`() = runTest {
        // Deleting a user cancels their pending login, so its CLI does not outlive the account
        val login = InteractiveLogin("sleep 30", launcher)
        login.start(userA, waitSeconds = 0)

        login.cancel()

        assertIs<AppError.Internal>(login.submitCode("code", waitSeconds = 1).leftOrNull())
    }

    private suspend fun awaitRuns() = scope.coroutineContext.job.children.toList().joinAll()

    private fun user(id: Int, name: String): UserContext =
        contexts.of(User(id, name, passwordHash = "", isAdmin = false)).also { File(it.home).mkdirs() }

    private fun scratchRequest() = CreateAgentRequest(
        prompt = "hello",
        repository = "",
        ref = "",
        branchName = "",
        provider = "claude",
        model = "",
    )

    /** Minimal ACP agent: answers every request; `session/new` offers one model named after its HOME and cwd. */
    private fun fakeAcpAgent(): String {
        val script = Files.createTempFile("fake-acp", ".sh").toFile().apply { deleteOnExit() }
        script.writeText(
            """
            model="home-$(basename "${'$'}HOME")-cwd-$(basename "$(pwd -P)")"
            while IFS= read -r line; do
              id=$(printf '%s' "${'$'}line" | sed -n 's/.*"id":\([0-9]*\).*/\1/p')
              case "${'$'}line" in
                *'"session/new"'*) result="{\"sessionId\":\"s1\",\"models\":{\"availableModels\":[{\"modelId\":\"m\",\"name\":\"${'$'}model\"}]}}" ;;
                *) result='{}' ;;
              esac
              printf '{"jsonrpc":"2.0","id":%s,"result":%s}\n' "${'$'}id" "${'$'}result"
            done
            """.trimIndent()
        )
        return script.path
    }
}

