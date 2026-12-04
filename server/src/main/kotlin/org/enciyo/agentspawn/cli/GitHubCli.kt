package org.enciyo.agentspawn.cli

class GitHubCli(
    shellRunner: ShellRunner,
) : Cli(shellRunner) {
    override val program: Command get() = Command.default("gh")

    object Json {
        const val FULL_NAME = "fullName"
        const val NAME_WITH_OWNER = "nameWithOwner"
    }

    private object GHCommand {
        data class Clone(
            val url: String,
            val name: String,
        ) :
            // Shared clone only feeds worktrees, so its own working tree is skipped.
            // blob:none downloads file contents lazily, only for commits a worktree actually checks out.
            Command("repo clone $url $name -- --no-checkout --filter=blob:none")

        // JSON has the same shape whether the token comes from GH_TOKEN or hosts.yml; it always exits 0
        data object Status :
            Command("auth status --json hosts")

        data object Login :
            Command("auth login --hostname github.com --git-protocol https --web --insecure-storage")

        data class PullRequest(
            val repoPath: String,
            val title: String,
            val body: String,
            val baseBranch: String = "main",
            val headBranch: String = "feature-branch",
        ) :
            Command("pr create --repo $repoPath --title ${title.shellEscape()} --body ${body.shellEscape()} --base $baseBranch --head $headBranch")

        // gh revokes the OAuth token on logout by default, which also kills any copy of it (e.g. the one in the secret store)
        data class Logout(val user: String, val revoke: Boolean) :
            Command("auth logout --hostname github.com --user $user" + if (revoke) "" else " --no-revoke")

        data object Repositories :
            Command("repo list --json ${Json.NAME_WITH_OWNER} --limit 200")

        data class SearchRepository(
            val search: String,
            val limit: Int,
            val owners: String,
        ) :
            Command("search repos \"$search\" $owners --json ${Json.FULL_NAME} --limit $limit")

        data object UserLogin : Command("api user --template '{{.login}}'")
        // Tab separated "login name", e.g. "octo\tOcto Cat"; the name may be empty
        data object UserIdentity : Command("""api user --jq '[.login, .name // ""] | @tsv'""")
        data object OrgQualifiers : Command("api user/orgs --template '{{range .}}org:{{.login}} {{end}}'")

        //Branches
        data class SearchBranch(val search: String, val repository: String) :
            Command("api repos/$repository/branches --paginate -q '.[] | select(.name | contains(\"$search\")) | .name' ")

        data object Token :
            Command("auth token --hostname github.com")

        // Writes the gh credential helper to the user's ~/.gitconfig; works without a login (the helper reads GH_TOKEN at use time)
        data object SetupGit :
            Command("auth setup-git --hostname github.com --force")
    }

    /**
     * Lets plain `git push` run by an agent in a worktree authenticate through gh.
     * `gh auth login` only does this when it has a terminal, which the server never has.
     */
    suspend fun setupGit() = run(GHCommand.SetupGit, timeout = 5)

    /** Device flow login; gh writes the new token to hosts.yml, even when the user already has a stored token. */
    suspend fun login() =
        run(
            GHCommand.Login,
            timeout = 8,
            interruptible = false,
            env = mapOf(
                "BROWSER" to "true",
                "GH_BROWSER" to "true",
            ) + WITHOUT_ENV_TOKEN,
        )

    /**
     * Removes [user]'s login from hosts.yml; a token given through GH_TOKEN stays untouched.
     * With [revoke] false the token stays valid on GitHub, so a copy moved to the secret store keeps working.
     */
    suspend fun logout(user: String, revoke: Boolean) =
        run(GHCommand.Logout(user, revoke), env = WITHOUT_ENV_TOKEN)

    suspend fun status() = run(GHCommand.Status)

    suspend fun clone(repoUrl: String, path: String) =
        run(GHCommand.Clone(repoUrl, path))

    suspend fun createPullRequest(
        repoUrl: String,
        title: String,
        body: String,
        baseBranch: String,
        headBranch: String,
    ) =
        run(GHCommand.PullRequest(repoUrl, title, body, baseBranch, headBranch))

    suspend fun repositories() =
        run(GHCommand.Repositories)

    /** [owners] is a qualifier such as "user:me org:acme" that limits the search to the account's repos. */
    suspend fun searchRepos(search: String, limit: Int, owners: String) =
        run(GHCommand.SearchRepository(search, limit, owners))

    suspend fun userLogin() = run(GHCommand.UserLogin)

    suspend fun userIdentity() = run(GHCommand.UserIdentity)

    suspend fun orgQualifiers() = run(GHCommand.OrgQualifiers)


    suspend fun searchBranch(
        search: String,
        repo: String,
    ) =
        run(GHCommand.SearchBranch(search, repo))

    /** The token `gh auth login` saved in hosts.yml; fails with "no oauth token found" when there is none. */
    suspend fun fileToken() =
        run(GHCommand.Token, timeout = 5, interruptible = true, env = WITHOUT_ENV_TOKEN)

    private companion object {
        /**
         * Replaces the stored token the launcher would inject. gh treats an empty value as unset, so it
         * falls back to hosts.yml; with GH_TOKEN set, `gh auth login/logout` refuse to run and
         * `gh auth token` prints the env token instead of the file's.
         */
        val WITHOUT_ENV_TOKEN = mapOf("GH_TOKEN" to "", "GITHUB_TOKEN" to "")
    }
}
