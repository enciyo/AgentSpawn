package org.enciyo.agentspawn.features.github

import arrow.core.Either
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.api.GithubStatus
import org.enciyo.agentspawn.api.ShellResult
import org.enciyo.agentspawn.cli.Command
import org.enciyo.agentspawn.cli.Folders
import org.enciyo.agentspawn.cli.GitCli
import org.enciyo.agentspawn.cli.GitHubCli
import org.enciyo.agentspawn.cli.ShellRunner
import org.enciyo.agentspawn.features.auth.UserContext
import org.enciyo.agentspawn.features.secrets.FakeSecretStore
import org.enciyo.agentspawn.features.secrets.SecretKind.GITHUB
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The GitHub token lives in the secret store; hosts.yml only holds it between `gh auth login` and the next status.
 * Example: Ayşe finishes the device login, her next status moves `gho_...` into the store and logs gh out of hosts.yml.
 */
class GithubServiceTest {

    private val log = mutableListOf<String>()
    private val shell = FakeGhShell(log)
    private val store = FakeSecretStore(log)
    private val service = GithubService(GitCli(shell), GitHubCli(shell), store)
    private val ayse = UserContext(
        userId = 7, username = "ayse", isAdmin = false, linuxUser = "as_u7", uid = 10_007, home = "/data/users/7",
    )

    @Test
    fun `status moves the hosts yml token into the store, then logs gh out of hosts yml`(): Unit = runBlocking {
        shell.answers["gh auth token"] = ok("gho_fromFile123\n")
        shell.answers["gh auth status"] = ok(statusJson(account("octo", "GH_TOKEN", active = true), account("octo", HOSTS_YML)))

        val accounts = withContext(ayse) { service.status() }

        assertEquals(Either.Right(listOf(GithubStatus("octo", active = true, scopes = SCOPES))), accounts)
        assertEquals("gho_fromFile123", store.get(7, GITHUB))
        assertEquals(
            listOf(
                "gh auth token --hostname github.com",
                "put GITHUB",
                "gh auth status --json hosts",
                // --no-revoke: the stored token is the same token, revoking it would end this login
                "gh auth logout --hostname github.com --user octo --no-revoke",
            ),
            log,
        )
        // An empty GH_TOKEN hides the stored token: gh refuses to log out while it is set
        assertEquals("", shell.envOf("gh auth token")["GH_TOKEN"])
        assertEquals("", shell.envOf("gh auth logout")["GH_TOKEN"])
    }

    @Test
    fun `a new worktree first sets up the gh git credential helper, before cloning`(): Unit = runBlocking {
        withContext(ayse) { service.createWorktree(id = "c1", repoUrl = "owner/name") }

        val setupGit = log.indexOfFirst { it == "gh auth setup-git --hostname github.com --force" }
        val clone = log.indexOfFirst { it.startsWith("gh repo clone") }
        assertTrue(setupGit in 0 until clone, log.toString())
    }

    @Test
    fun `a failed setup-git stops the worktree before cloning`(): Unit = runBlocking {
        shell.answers["gh auth setup-git"] = failed("setup-git failed")

        val result = withContext(ayse) { service.createWorktree(id = "c1", repoUrl = "owner/name") }

        assertTrue(result.isLeft())
        assertTrue(log.none { it.startsWith("gh repo clone") }, log.toString())
    }

    @Test
    fun `a failed store leaves the login in hosts yml`(): Unit = runBlocking {
        store.failPut = true
        shell.answers["gh auth token"] = ok("gho_fromFile123")
        shell.answers["gh auth status"] = ok(statusJson(account("octo", HOSTS_YML, active = true)))

        assertFailsWith<IllegalStateException> { withContext(ayse) { service.status() } }

        assertTrue(log.none { it.startsWith("gh auth logout") })
    }

    @Test
    fun `with a stored token and nothing in hosts yml, status stores nothing and logs nothing out`(): Unit =
        runBlocking {
            store.put(7, GITHUB, "gho_stored")
            log.clear()
            shell.answers["gh auth token"] = failed("no oauth token found for github.com")
            shell.answers["gh auth status"] = ok(statusJson(account("octo", "GH_TOKEN", active = true)))

            val accounts = withContext(ayse) { service.status() }

            assertEquals(Either.Right(listOf(GithubStatus("octo", active = true, scopes = SCOPES))), accounts)
            assertEquals(listOf("gh auth token --hostname github.com", "gh auth status --json hosts"), log)
            assertEquals("gho_stored", store.get(7, GITHUB))
        }

    @Test
    fun `a new device login replaces the stored token`(): Unit = runBlocking {
        store.put(7, GITHUB, "gho_revoked")
        shell.answers["gh auth token"] = ok("gho_new")
        shell.answers["gh auth status"] = ok(statusJson(account("octo", "GH_TOKEN", active = true), account("octo", HOSTS_YML)))

        withContext(ayse) { service.status() }

        assertEquals("gho_new", store.get(7, GITHUB))
        assertTrue("gh auth logout --hostname github.com --user octo --no-revoke" in log, log.toString())
    }

    @Test
    fun `without a stored token, hosts yml logins are listed as gh reports them`(): Unit = runBlocking {
        // e.g. gh keeps the token in a keyring `gh auth token` can't read
        shell.answers["gh auth token"] = failed("no oauth token found for github.com")
        shell.answers["gh auth status"] = ok(
            statusJson(
                account("octo", HOSTS_YML, active = true, scopes = ""),
                account("old", HOSTS_YML, state = "error"),
            )
        )

        val accounts = withContext(ayse) { service.status() }

        // Fine-grained tokens have no scopes; accounts GitHub rejected are not logged in
        assertEquals(Either.Right(listOf(GithubStatus("octo", active = true, scopes = emptyList()))), accounts)
        assertTrue(log.none { it.startsWith("gh auth logout") })
    }

    @Test
    fun `status fails when gh auth status fails`(): Unit = runBlocking {
        shell.answers["gh auth token"] = failed("no oauth token found for github.com")
        shell.answers["gh auth status"] = failed("unknown flag: --json")

        val accounts = withContext(ayse) { service.status() }

        assertTrue(accounts.leftOrNull() is AppError.Internal)
    }

    @Test
    fun `logout deletes the stored token and the logins left in hosts yml`(): Unit = runBlocking {
        store.put(7, GITHUB, "gho_stored")
        log.clear()
        shell.answers["gh auth status"] = ok(statusJson(account("octo", HOSTS_YML, active = true)))

        val result = withContext(ayse) { service.logout() }

        assertEquals(Either.Right(true), result)
        assertNull(store.get(7, GITHUB))
        // No `gh auth token`: logging out must not move the hosts.yml token back into the store
        assertEquals(
            listOf("delete GITHUB", "gh auth status --json hosts", "gh auth logout --hostname github.com --user octo"),
            log,
        )
    }

    @Test
    fun `login hides the stored token from gh`(): Unit = runBlocking {
        store.put(7, GITHUB, "gho_stored")
        shell.answers["gh auth login"] = ok("! First copy your one-time code: ABCD-1234\nOpen this URL to continue")

        val login = withContext(ayse) { service.login() }

        assertEquals("ABCD-1234", login.getOrNull()?.code)
        val env = shell.envOf("gh auth login")
        assertEquals("", env["GH_TOKEN"])
        assertEquals("", env["GITHUB_TOKEN"])
        assertEquals("true", env["BROWSER"])
    }

    @Test
    fun `token is masked and read from the store`(): Unit = runBlocking {
        store.put(7, GITHUB, "gho_abcdef12")

        assertEquals(Either.Right("gho_...12"), withContext(ayse) { service.token() })
        assertTrue(shell.calls.isEmpty())
    }

    @Test
    fun `token moves the hosts yml login into the store`(): Unit = runBlocking {
        shell.answers["gh auth token"] = ok("gho_file9876\n")
        shell.answers["gh auth status"] = ok(statusJson(account("octo", "GH_TOKEN", active = true), account("octo", HOSTS_YML)))

        assertEquals(Either.Right("gho_...76"), withContext(ayse) { service.token() })
        assertEquals("", shell.envOf("gh auth token")["GH_TOKEN"])
        assertEquals("gho_file9876", store.get(7, GITHUB))
        assertTrue("gh auth logout --hostname github.com --user octo --no-revoke" in log, log.toString())
    }

    @Test
    fun `token without any login is not found`(): Unit = runBlocking {
        shell.answers["gh auth token"] = failed("no oauth token found for github.com")

        val token = withContext(ayse) { service.token() }

        assertEquals(Either.Left(AppError.NotFound("no oauth token found for github.com")), token)
    }

    @Test
    fun `push commits with the account's name and login at agentspawn com, since the server's users have no git identity`(): Unit =
        runBlocking {
            val git = "git -C ${Folders.getProjectFolder("c1")}"
            shell.answers["$git status --porcelain"] = ok("1")
            shell.answers["gh api user --jq"] = ok("octo\tOcto Cat\n")

            val result = withContext(ayse) { service.push(id = "c1", message = "feat: x", branch = "feature") }

            assertTrue(result.isRight(), result.toString())
            assertTrue("$git -c user.name='Octo Cat' -c user.email='octo@agentspawn.com' commit -m 'feat: x'" in log, log.toString())
        }

    @Test
    fun `without a name the commit uses the login, from output trimmed of the empty name`(): Unit = runBlocking {
        val git = "git -C ${Folders.getProjectFolder("c1")}"
        shell.answers["$git status --porcelain"] = ok("1")
        // What the shell runner returns for "octo\t\n" after trimming
        shell.answers["gh api user --jq"] = ok("octo")

        val result = withContext(ayse) { service.push(id = "c1", message = "feat: x", branch = "feature") }

        assertTrue(result.isRight(), result.toString())
        assertTrue("$git -c user.name='octo' -c user.email='octo@agentspawn.com' commit -m 'feat: x'" in log, log.toString())
    }

    @Test
    fun `a failed commit stops the push, so no PR is opened without the changes`(): Unit = runBlocking {
        val git = "git -C ${Folders.getProjectFolder("c1")}"
        shell.answers["$git status --porcelain"] = ok("1")
        shell.answers["gh api user --jq"] = ok("octo")
        shell.answers["$git -c user.name"] = failed("Author identity unknown")

        val result = withContext(ayse) { service.push(id = "c1", message = "feat: x", branch = "feature") }

        assertTrue(result.leftOrNull() is AppError.Internal, result.toString())
        assertTrue(log.none { it.contains(" push origin ") }, log.toString())
    }

    @Test
    fun `push without uncommitted changes skips the commit, as when the agent committed itself`(): Unit = runBlocking {
        val git = "git -C ${Folders.getProjectFolder("c1")}"
        shell.answers["$git status --porcelain"] = ok("0")

        val result = withContext(ayse) { service.push(id = "c1", message = "feat: x", branch = "feature") }

        assertTrue(result.isRight(), result.toString())
        assertTrue(log.none { it.contains(" commit -m ") }, log.toString())
        assertTrue(log.any { it.contains(" push origin feature") }, log.toString())
    }

    private companion object {
        const val HOSTS_YML = "/data/users/7/.config/gh/hosts.yml"
        val SCOPES = listOf("gist", "read:org", "repo")

        /** One account as `gh auth status --json hosts` prints it (gh 2.98). */
        fun account(
            login: String,
            tokenSource: String,
            active: Boolean = false,
            state: String = "success",
            scopes: String = "gist, read:org, repo",
        ) = """{"state":"$state","active":$active,"host":"github.com","login":"$login",""" +
            """"tokenSource":"$tokenSource","scopes":"$scopes","gitProtocol":"https"}"""

        fun statusJson(vararg accounts: String) = """{"hosts":{"github.com":[${accounts.joinToString(",")}]}}"""

        fun ok(output: String) = ShellResult(output = output, error = "", exitCode = 0, isTimeout = false)
        fun failed(error: String) = ShellResult(output = "", error = error, exitCode = 1, isTimeout = false)
    }
}

/** Answers each command with the first of [answers] it starts with (else empty output); records commands and env. */
private class FakeGhShell(private val log: MutableList<String>) : ShellRunner {
    class Call(val command: String, val env: Map<String, String>)

    val calls = mutableListOf<Call>()
    val answers = mutableMapOf<String, ShellResult>()

    fun envOf(commandStart: String) = calls.first { it.command.startsWith(commandStart) }.env

    override suspend fun runSync(
        vararg args: Command,
        timeoutSeconds: Long,
        workingDir: String,
        interruptible: Boolean,
        env: Map<String, String>,
        stdin: String?,
    ): Either<AppError, ShellResult> {
        val command = args.joinToString(" ") { it.str }
        calls += Call(command, env)
        log += command
        val answer = answers.entries.firstOrNull { command.startsWith(it.key) }?.value
        return Either.Right(answer ?: ShellResult(output = "", error = "", exitCode = 0, isTimeout = false))
    }

    override suspend fun runSyncCommand(command: String, timeoutSeconds: Long, workingDir: String) =
        error("not used: $command")
}
