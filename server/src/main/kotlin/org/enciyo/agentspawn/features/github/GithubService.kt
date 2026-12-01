package org.enciyo.agentspawn.features.github

import arrow.core.raise.context.bind
import arrow.core.raise.either
import arrow.core.raise.Raise
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.minutes


class GithubService(
    private val gitCli: GitCli,
    private val gitHubCli: GitHubCli,
) {

    // Each user has its own GitHub account, so caches are keyed by user id (or by the user's absolute repo dir)
    private val repoSearchCache = TtlCache<Triple<Int, String, Int>, List<String>>(2.minutes)
    private val branchCache = TtlCache<Pair<Int, String>, List<String>>(2.minutes)
    private val repoLocks = ConcurrentHashMap<String, Mutex>()

    // Chats opened back to back on the same repo reuse one fetch
    private val fetchCache = TtlCache<String, Unit>(1.minutes)

    // "user:<login> org:<a> org:<b>" search qualifier per user id; the account rarely changes
    private val searchOwnersCache = TtlCache<Int, String>(30.minutes)

    companion object {
        private val ONE_TIME_CODE_REGEX = Regex("""one-time code:\s*([A-Z0-9-]+)""", RegexOption.IGNORE_CASE)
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
        gitCli.add(workSpace = folder).bind()
        gitCli.commit(message, workSpace = folder).bind()
        gitCli.push(branch = branch, workSpace = folder).bind()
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

    suspend fun status() = either {
        val status = gitHubCli.status().bind()
        status.output.split("\n\n")
            .mapNotNull { account ->
                val lines = account.lines()
                val nameLine = lines.firstOrNull { it.contains("Logged in to") } ?: return@mapNotNull null
                val name = nameLine.substringAfter("account ").substringBefore(" (").trim()
                val activeLine = lines.firstOrNull { it.contains("Active account") } ?: return@mapNotNull null
                val active = activeLine.substringAfter("Active account: ").trim() == "true"
                val scopeLine = lines.firstOrNull { it.contains("Token scopes") } ?: return@mapNotNull null
                val scopes = scopeLine.substringAfter("Token scopes: ").trim().removeSurrounding("'").split("', '")
                    .map { it.trim() }
                GithubStatus(
                    name = name,
                    active = active,
                    scopes = scopes,
                )
            }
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
        searchOwnersCache.invalidate(currentUser().userId)
        val status = status().bind()
        status.forEach {
            gitHubCli.logout(it.name).bind()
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

    suspend fun token() = either {
        val result = gitHubCli.token().bind()
        val key = "no oauth token found"
        if (result.output.contains(key) || result.output.isEmpty())
            raise(AppError.NotFound(result.output.trim()))
        result.output.substringAfter(key).trim().let {
            "${it.take(4)}...${it.takeLast(2)}"
        }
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


