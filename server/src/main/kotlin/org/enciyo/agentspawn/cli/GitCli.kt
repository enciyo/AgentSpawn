package org.enciyo.agentspawn.cli

import arrow.core.raise.either

class GitCli(shellRunner: ShellRunner) : Cli(shellRunner) {
    override val program: Command get() = Command.default("git")

    companion object {
        const val GIT_TIMEOUT = 60L
    }

    private object GitCommand {
        data class Workspace(val path: String) : Command("-C $path")

        /**
         * Authenticates https remotes on github.com through gh, the way `gh repo clone` does, so fetch/push work
         * with the user's GH_TOKEN alone. The server's `gh auth login` runs without a terminal, so it never
         * writes a credential helper to ~/.gitconfig; the empty value drops any other helper configured there.
         */
        data object GhCredentials : Command(
            "-c credential.https://github.com.helper= -c 'credential.https://github.com.helper=!gh auth git-credential'"
        )

        data class Add(val path: String = ".") : Command("add $path")
        // The server's users have no git identity of their own, so each commit names its author
        data class Commit(val message: String, val authorName: String, val authorEmail: String) : Command(
            "-c user.name=${authorName.shellEscape()} -c user.email=${authorEmail.shellEscape()} commit -m ${message.shellEscape()}"
        )
        // -B resets a leftover local branch (e.g. from a deleted chat sharing the same clone)
        data class Checkout(val branch: String, val startPoint: String) : Command("checkout -B $branch $startPoint")
        data class Push(val branch: String) : Command("push origin $branch ")
        data object HasChangelist : Command("status --porcelain | wc -l")
        data class HasRemoteBranch(val branch: String) :
            Command("rev-parse --verify --quiet refs/remotes/origin/$branch")
        data object CurrentBranch : Command("rev-parse --abbrev-ref HEAD")

        data class Pull(val branch: String) : Command("pull origin $branch")
        data object AddIntent : Command("add -A -N")
        data object Diff : Command("diff")
        data class Init(val path: String) : Command("init $path")
        data object Fetch : Command("fetch origin --prune --no-tags")
        data class WorktreeAdd(val path: String) : Command("worktree add --detach $path origin/HEAD")
        data object WorktreePrune : Command("worktree prune")

    }

    /** Updates remote refs of the shared clone so new worktrees start from the latest commits. */
    suspend fun fetch(workSpace: String) = run(
        GitCommand.Workspace(workSpace),
        GitCommand.GhCredentials,
        GitCommand.Fetch,
    )

    /** Adds a detached worktree at [path] that shares objects and refs with [workSpace]. */
    suspend fun addWorktree(path: String, workSpace: String) = run(
        GitCommand.Workspace(workSpace),
        GitCommand.WorktreeAdd(path),
    )

    /** Drops worktree records whose folders were deleted. */
    suspend fun pruneWorktrees(workSpace: String) = run(
        GitCommand.Workspace(workSpace),
        GitCommand.WorktreePrune,
        timeout = GIT_TIMEOUT
    )

    suspend fun currentBranch(workSpace: String) = run(
        GitCommand.Workspace(workSpace),
        GitCommand.CurrentBranch,
        timeout = GIT_TIMEOUT
    ).map { it.output.trim() }

    /** Creates an empty local repository; git creates the folder when missing. */
    suspend fun init(workSpace: String) = run(
        GitCommand.Init(workSpace),
        timeout = GIT_TIMEOUT
    )

    suspend fun add(
        path: String = ".", workSpace: String
    ) = run(
        GitCommand.Workspace(workSpace),
        GitCommand.Add(path),
        timeout = GIT_TIMEOUT
    )

    suspend fun commit(message: String, authorName: String, authorEmail: String, workSpace: String) = run(
        GitCommand.Workspace(workSpace),
        GitCommand.Commit(message, authorName, authorEmail),
        timeout = GIT_TIMEOUT
    )

    suspend fun checkout(
        branch: String,
        startPoint: String,
        workSpace: String
    ) = run(
        GitCommand.Workspace(workSpace),
        GitCommand.Checkout(branch, startPoint),
        timeout = GIT_TIMEOUT
    )

    suspend fun push(branch: String, workSpace: String) = run(
        GitCommand.Workspace(workSpace),
        GitCommand.GhCredentials,
        GitCommand.Push(branch),
        timeout = GIT_TIMEOUT
    )

    suspend fun hasRemoteBranch(branch: String, workSpace: String) = run(
        GitCommand.Workspace(workSpace),
        GitCommand.HasRemoteBranch(branch),
        timeout = GIT_TIMEOUT
    )
        .map { it.exitCode == 0 }

    suspend fun pull(branch: String, workSpace: String) = run(
        GitCommand.Workspace(workSpace),
        GitCommand.GhCredentials,
        GitCommand.Pull(branch),
        timeout = GIT_TIMEOUT
    )

    suspend fun hasChangeList(workSpace: String) = either {
        val status = run(
            GitCommand.Workspace(workSpace),
            GitCommand.HasChangelist,
            timeout = GIT_TIMEOUT
        ).bind()
        status.output.toIntOrNull()?.let { it > 0 } ?: false
    }

    suspend fun diff(workSpace: String) = either {
        // Mark untracked files as intent-to-add so git diff includes them
        run(
            GitCommand.Workspace(workSpace),
            GitCommand.AddIntent,
            timeout = GIT_TIMEOUT,
        )
        run(
            GitCommand.Workspace(workSpace),
            GitCommand.Diff,
            timeout = GIT_TIMEOUT,
        ).bind()
    }

}