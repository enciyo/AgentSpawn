package org.enciyo.agentspawn.features.github

import arrow.core.Either
import arrow.core.raise.context.bind
import arrow.core.raise.either
import arrow.core.raise.Raise
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.TtlCache
import org.enciyo.agentspawn.api.GithubLogin
import org.enciyo.agentspawn.api.GithubStatus
import org.enciyo.agentspawn.api.ShellResult
import org.enciyo.agentspawn.cli.Folders
import org.enciyo.agentspawn.cli.GitCli
import org.enciyo.agentspawn.cli.GitHubCli
import org.enciyo.agentspawn.features.auth.currentUser
import org.enciyo.agentspawn.features.secrets.SecretKind
import org.enciyo.agentspawn.features.secrets.SecretStore
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.minutes


/**
 * The user's GitHub token lives in [SecretStore] and reaches every gh/git process as `GH_TOKEN`.
 * `gh auth login` still writes it to hosts.yml first; [status] moves it into the store.
 */
class GithubService(
    private val gitCli: GitCli,
    private val gitHubCli: GitHubCli,
    private val secretStore: SecretStore,
) {

    // Each user has its own GitHub account, so caches are keyed by user id (or by the user's absolute repo dir)
    private val repoSearchCache = TtlCache<Triple<Int, String, Int>, List<String>>(2.minutes)
    private val branchCache = TtlCache<Pair<Int, String>, List<String>>(2.minutes)
    private val repoLocks = ConcurrentHashMap<String, Mutex>()

    // `gh auth setup-git` writes the user's one ~/.gitconfig; two runs at once fail on its lock file
    private val setupGitLocks = ConcurrentHashMap<Int, Mutex>()

    // Chats opened back to back on the same repo reuse one fetch
    private val fetchCache = TtlCache<String, Unit>(1.minutes)

    // "user:<login> org:<a> org:<b>" search qualifier per user id; the account rarely changes
    private val searchOwnersCache = TtlCache<Int, String>(30.minutes)

    companion object {
        private val ONE_TIME_CODE_REGEX = Regex("""one-time code:\s*([A-Z0-9-]+)""", RegexOption.IGNORE_CASE)
        private val authStatusJson = Json { ignoreUnknownKeys = true }
        private const val COMMIT_EMAIL_DOMAIN = "agentspawn.com"
    }


    /** Empty workspace for "start from scratch" chats; git keeps diff/changelist working. */
    suspend fun initScratch(id: String) = either {
        gitCli.init(workSpace = Folders.getProjectFolder(id)).bind()
    }

    /**
     * Gives the chat its own worktree of the repository. The repository is cloned once into
     * [Folders.getRepoFolder] and only fetched afterwards, so chats on the same repo share objects.
     */
    suspend fun createWorktree(
        id: String,
        repoUrl: String,
    ) = either {
        val repoFolder = Folders.getRepoFolder(repoUrl)
        // Same folder for the shell, but a different clone per user: "~" is each user's home
        val repoDir = Folders.getRepoDir(repoUrl)
        setupGitLocks.computeIfAbsent(currentUser().userId) { Mutex() }.withLock {
            ensureSuccess(gitHubCli.setupGit().bind(), "gh auth setup-git failed")
        }
        // Concurrent chats on the same repo must not clone/fetch into the same folder at once
        repoLocks.computeIfAbsent(repoDir) { Mutex() }.withLock {
            if (File(repoDir, ".git").exists()) {
                fetchCache.getOrLoad(repoDir) {
                    either { ensureSuccess(gitCli.fetch(workSpace = repoFolder).bind(), "git fetch failed: $repoUrl") }
                        .map { }
                }.bind()
            } else {
                ensureSuccess(gitHubCli.clone(repoUrl, repoFolder).bind(), "Clone failed: $repoUrl")
                fetchCache.put(repoDir, Unit)
            }
            val worktree = gitCli.addWorktree(path = Folders.getProjectFolder(id), workSpace = repoFolder).bind()
            ensureSuccess(worktree, "git worktree add failed: $repoUrl")
        }
    }

    /** Forgets worktrees whose chat folders were deleted, so their branches can be checked out again. */
    suspend fun pruneWorktrees(repoUrl: String) = either {
        if (!File(Folders.getRepoDir(repoUrl), ".git").exists()) return@either
        ensureSuccess(gitCli.pruneWorktrees(workSpace = Folders.getRepoFolder(repoUrl)).bind(), "git worktree prune failed")
        Unit
    }

    suspend fun createPullRequest(
        repoUrl: String,
        title: String,
        body: String,
        head: String,
        base: String
    ) =
        gitHubCli.createPullRequest(
            repoUrl = repoUrl,
            title = title,
            body = body,
            headBranch = head,
            baseBranch = base
        )

    suspend fun push(
        id: String,
        message: String,
        branch: String,
    ) = either {
        val folder = Folders.getProjectFolder(id)
        ensureSuccess(gitCli.add(workSpace = folder).bind(), "git add failed")
        // The agent may have committed its changes itself; then there is nothing left to commit
        if (gitCli.hasChangeList(folder).bind()) {
            val author = commitAuthor().bind()
            val commit = gitCli.commit(message, author.name, author.email, workSpace = folder).bind()
            ensureSuccess(commit, "git commit failed")
        }
        // Stops here on failure, so no PR is opened for a branch without the changes
        ensureSuccess(gitCli.push(branch = branch, workSpace = folder).bind(), "git push failed")
    }

    /**
     * The connected GitHub account as commit author, e.g. `Octo Cat <octo@agentspawn.com>`.
     * The email always follows `<login>@agentspawn.com`; a missing name falls back to the login.
     */
    private suspend fun commitAuthor() = either {
        val identity = ensureSuccess(gitHubCli.userIdentity().bind(), "GitHub user lookup failed").output
        // Shell output is trimmed, so an empty trailing name drops: "octo\t" arrives as "octo"
        val fields = identity.trim().split("\t")
        val login = fields[0].ifBlank { raise(AppError.Internal("Unexpected GitHub user: $identity")) }
        val name = fields.getOrElse(1) { "" }
        CommitAuthor(name = name.ifBlank { login }, email = "$login@$COMMIT_EMAIL_DOMAIN")
    }

    suspend fun hasChangelist(id: String) = either {
        val folder = Folders.getProjectFolder(id)
        gitCli.hasChangeList(workSpace = folder).bind()
    }

    suspend fun diff(id: String) = either {
        val folder = Folders.getProjectFolder(id)
        gitCli.diff(workSpace = folder).bind().output
    }


    suspend fun checkout(id: String, branch: String, ref: String) = either {
        val folder = Folders.getProjectFolder(id)
        // Follow-up prompt on the same chat: stay on the branch and pick up remote commits if any
        if (gitCli.currentBranch(folder).bind() == branch) {
            gitCli.pull(branch = branch, workSpace = folder).bind()
            return@either
        }
        val startPoint = if (gitCli.hasRemoteBranch(branch, folder).bind()) "origin/$branch" else "origin/$ref"
        // Fails when another chat's worktree already has this branch checked out
        val result = gitCli.checkout(branch = branch, startPoint = startPoint, workSpace = folder).bind()
        ensureSuccess(result, "git checkout $branch failed")
        Unit
    }

    /** Shell commands return Right even on a non-zero exit; turn that into an error here. */
    private fun Raise<AppError>.ensureSuccess(result: ShellResult, message: String): ShellResult {
        if (result.exitCode != 0) raise(AppError.Internal("$message\n${result.error.ifBlank { result.output }.take(400)}"))
        return result
    }

    /**
     * The user's logged in GitHub accounts. It also finishes a device login: the token gh left in hosts.yml
     * moves to the secret store, then the hosts.yml logins are removed so no plaintext token stays on disk.
     * Logins made before tokens moved to the DB migrate the same way.
     */
    suspend fun status() = either {
        val userId = currentUser().userId
        val hasStoredToken = storeFileToken(userId).bind()
        val accounts = authAccounts().bind()
        // Only once the store has a token: a failed store must leave the login in hosts.yml
        val fileLogins = if (hasStoredToken) accounts.filter { it.isSavedByGh } else emptyList()
        // A failed logout is retried on the next status call.
        // No revoke: the stored token is the same token, revoking it would end the login it just finished.
        fileLogins.forEach { gitHubCli.logout(it.login, revoke = false) }
        (accounts - fileLogins.toSet())
            .filter { it.state == AuthAccount.SUCCESS }
            .map { GithubStatus(name = it.login, active = it.active, scopes = it.scopeList()) }
    }

    /**
     * Moves the token of the latest `gh auth login` from hosts.yml into the secret store; it replaces a stored
     * token, since hosts.yml only keeps a token until it is moved here. Returns whether the user has a stored token.
     */
    private suspend fun storeFileToken(userId: Int): Either<AppError, Boolean> = either {
        val fileToken = gitHubCli.fileToken().bind()
        if (fileToken.exitCode != 0 || fileToken.output.isBlank()) {
            return@either secretStore.get(userId, SecretKind.GITHUB) != null
        }
        secretStore.put(userId, SecretKind.GITHUB, fileToken.output.trim())
        // The new login may be another account
        searchOwnersCache.invalidate(userId)
        true
    }

    /** Every account gh knows: the `GH_TOKEN` one and the logins in hosts.yml. */
    private suspend fun authAccounts() = either {
        val result = ensureSuccess(gitHubCli.status().bind(), "gh auth status failed")
        runCatching { authStatusJson.decodeFromString<AuthStatus>(result.output).hosts.values.flatten() }
            .getOrElse { raise(AppError.Internal("Unexpected gh auth status output: ${result.output.take(200)}")) }
    }

    suspend fun login() = either {
        searchOwnersCache.invalidate(currentUser().userId)
        val login = gitHubCli.login().bind()
        val output = listOf(login.output, login.error).filter { it.isNotBlank() }.joinToString("\n")
        val code = ONE_TIME_CODE_REGEX.find(output)?.groupValues?.get(1).orEmpty()
            .ifBlank { output.substringAfter("code: ", "").substringBefore("\n").trim() }
        if (code.isBlank()) {
            raise(AppError.Internal("GitHub device code was not printed. Output:\n${output.take(400)}"))
        }
        GithubLogin(
            code = code,
            openUrl = "https://github.com/login/device",
        )
    }

    suspend fun logout() = either {
        val userId = currentUser().userId
        searchOwnersCache.invalidate(userId)
        secretStore.delete(userId, SecretKind.GITHUB)
        // Also logins still in hosts.yml, e.g. a device login whose token was not moved to the store yet
        authAccounts().bind().filter { it.isSavedByGh }.forEach {
            // Disconnecting, so the token may be revoked on GitHub too
            gitHubCli.logout(it.login, revoke = true).bind()
        }
        true
    }

    // If not logged in, the actual gh command already fails; `gh auth status` isn't checked separately
    suspend fun repositories() = either {
        val repositories = gitHubCli.repositories().bind()
        parseJson(repositories.output, GitHubCli.Json.NAME_WITH_OWNER)
    }

    /** Each search makes 3 GitHub API calls (user, orgs, search; search limit is 30/min); results are cached briefly. */
    suspend fun searchRepos(key: String, limit: Int) = repoSearchCache.getOrLoad(Triple(currentUser().userId, key, limit)) {
        either {
            val owners = searchOwners().bind()
            val repositories = gitHubCli.searchRepos(key, limit, owners).bind()
            if (repositories.exitCode != 0) raise(AppError.Internal(repositories.error.ifBlank { "Repository search failed" }))
            parseJson(repositories.output, GitHubCli.Json.FULL_NAME)
        }
    }

    private suspend fun searchOwners() = searchOwnersCache.getOrLoad(currentUser().userId) {
        either {
            val user = ensureSuccess(gitHubCli.userLogin().bind(), "GitHub user lookup failed").output.trim()
            val orgs = ensureSuccess(gitHubCli.orgQualifiers().bind(), "GitHub org lookup failed").output.trim()
            "user:$user $orgs".trim()
        }
    }

    /** All of the repo's branches are fetched once (paginated) and filtered in memory instead of refetching on every keystroke. */
    suspend fun searchBranches(
        key: String,
        repo: String,
    ) = either {
        val branches = branchCache.getOrLoad(currentUser().userId to repo) {
            either {
                val result = gitHubCli.searchBranch(search = "", repo = repo).bind()
                // Don't cache a failed result (e.g. auth/network) as an empty list
                if (result.exitCode != 0) raise(AppError.Internal(result.error.ifBlank { "Failed to list branches: $repo" }))
                result.output.lines().filter { it.isNotBlank() }
            }
        }.bind()
        branches.filter { it.contains(key, ignoreCase = true) }
    }

    /** Masked, e.g. `gho_...x9`; a login still in hosts.yml (a finished device login) is moved into the store first. */
    suspend fun token() = either {
        val token = secretStore.get(currentUser().userId, SecretKind.GITHUB) ?: run {
            val fileToken = gitHubCli.fileToken().bind()
            if (fileToken.exitCode != 0 || fileToken.output.isBlank()) {
                raise(AppError.NotFound(fileToken.error.ifBlank { "No GitHub token" }.trim()))
            }
            // The client polls only this endpoint after a login, so the move happens here too (see status)
            status().bind()
            fileToken.output.trim()
        }
        "${token.take(4)}...${token.takeLast(2)}"
    }


    private fun parseJson(json: String, objectKey: String): List<String> =
        runCatching {
            Json.parseToJsonElement(json).jsonArray.map {
                it.jsonObject[objectKey]?.jsonPrimitive?.content ?: ""
            }
        }
            .onFailure { print(it) }
            .getOrElse { emptyList() }
}

private data class CommitAuthor(val name: String, val email: String)

/** `gh auth status --json hosts`, e.g. `{"hosts":{"github.com":[{"state":"success","login":"octo",...}]}}`. */
@Serializable
private data class AuthStatus(val hosts: Map<String, List<AuthAccount>> = emptyMap())

@Serializable
private data class AuthAccount(
    /** `success`, or `error`/`timeout` when GitHub rejected or didn't answer for the token. */
    val state: String,
    val active: Boolean = false,
    val login: String = "",
    /** `GH_TOKEN` for the stored token, else where gh keeps it: the hosts.yml path, or `keyring`. */
    val tokenSource: String = "",
    /** e.g. `gist, read:org, repo`; empty for fine-grained tokens. */
    val scopes: String = "",
) {
    /** gh's own rule: a token from an env var (`GH_TOKEN`, `GITHUB_TOKEN`) is not gh's to log out. */
    val isSavedByGh get() = !tokenSource.endsWith("_TOKEN")

    fun scopeList() = scopes.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    companion object {
        const val SUCCESS = "success"
    }
}


