package org.enciyo.agentspawn.features.agent

import arrow.core.Either
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.api.AgentProvider
import org.enciyo.agentspawn.api.CreateAgentRequest
import org.enciyo.agentspawn.api.ShellResult
import org.enciyo.agentspawn.cli.Command
import org.enciyo.agentspawn.cli.FileCli
import org.enciyo.agentspawn.cli.Folders
import org.enciyo.agentspawn.cli.GitCli
import org.enciyo.agentspawn.cli.GitHubCli
import org.enciyo.agentspawn.cli.InteractiveLogin
import org.enciyo.agentspawn.cli.ProcessLauncher
import org.enciyo.agentspawn.cli.ShellRunner
import org.enciyo.agentspawn.cli.acp.AcpAgent
import org.enciyo.agentspawn.cli.agent.AgentCli
import org.enciyo.agentspawn.cli.agent.AgentProviderFactory
import org.enciyo.agentspawn.cli.providers.ClaudeCli
import org.enciyo.agentspawn.connectTestDatabase
import org.enciyo.agentspawn.features.auth.User
import org.enciyo.agentspawn.features.auth.UserContext
import org.enciyo.agentspawn.features.auth.UserContextFactory
import org.enciyo.agentspawn.features.auth.currentUser
import org.enciyo.agentspawn.features.auth.currentUserOrNull
import org.enciyo.agentspawn.features.github.GithubService
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
    fun setUp() = connectTestDatabase()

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
    fun `login runs in the user home`() = runTest {
        // An isolated uid may not be able to read the server's working directory
        val login = InteractiveLogin("sh -c 'pwd; sleep 0.5'", launcher)

        val result = login.start(userA, waitSeconds = 5)

        assertEquals(userA.home, result.getOrNull()?.output)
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

/** Records who ran each command; [output] decides what the command printed. */
private class RecordingShell : ShellRunner {
    class Call(val userId: Int?, val command: String)

    val calls = mutableListOf<Call>()
    var output: suspend () -> String = { "" }

    fun commandsOf(user: UserContext) = calls.filter { it.userId == user.userId }.map { it.command }

    override suspend fun runSync(
        vararg args: Command,
        timeoutSeconds: Long,
        workingDir: String,
        interruptible: Boolean,
        env: Map<String, String>,
    ) = record(args.joinToString(" ") { it.str })

    override suspend fun runSyncCommand(command: String, timeoutSeconds: Long, workingDir: String) = record(command)

    private suspend fun record(command: String): Either<AppError, ShellResult> {
        calls += Call(currentUserOrNull()?.userId, command)
        return Either.Right(ShellResult(output = output(), error = "", exitCode = 0, isTimeout = false))
    }
}

/** Provider whose account calls answer for the current user; [clearedBy] records who cleared sessions. */
private class FakeAgentCli(override val acp: AcpAgent) : AgentCli {
    val clearedBy = mutableListOf<Int?>()

    override suspend fun login() = ok()
    override suspend fun logout() = ok()
    override suspend fun status() = ok("Logged in as ${currentUser().username}")
    override suspend fun listChats(): Either<AppError, List<String>> = Either.Right(emptyList())
    override suspend fun clear() {
        clearedBy += currentUserOrNull()?.userId
    }

    private fun ok(output: String = ""): Either<AppError, ShellResult> =
        Either.Right(ShellResult(output = output, error = "", exitCode = 0, isTimeout = false))
}
