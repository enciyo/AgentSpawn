package org.enciyo.agentspawn.cli

import org.enciyo.agentspawn.features.auth.currentUserOrNull

object Folders {
    const val ROOT_PROJECTS = "~/projects"
    const val AGENTSPAWN_ROOT = "~/.agentspawn"
    const val MCP_CONFIG = "$AGENTSPAWN_ROOT/mcp.json"
    const val CURSOR_MCP_CONFIG = "~/.cursor/mcp.json"

    /** One shared clone per repository; chat workspaces are git worktrees of it. */
    const val ROOT_REPOS = "$AGENTSPAWN_ROOT/repos"

    /** `HOME` of processes started without a user (startup and system jobs); their shell expands `~` to it. */
    private val SERVER_HOME: String = System.getenv("HOME") ?: "/"

    private val UNSAFE_PATH_CHARS = Regex("[^A-Za-z0-9._-]")

    fun getProjectFolder(chatId: String) = "$ROOT_PROJECTS/$chatId"

    /** "owner/name" → "~/.agentspawn/repos/owner_name"; the name is also used unquoted in shell commands. */
    fun getRepoFolder(repository: String) = "$ROOT_REPOS/${repository.replace(UNSAFE_PATH_CHARS, "_")}"

    /**
     * What `~` means to the current user's processes: their `HOME`. Without a user (e.g. WorktreeCleanup)
     * processes run as the server user, so this is the server's home.
     */
    suspend fun home(): String = currentUserOrNull()?.home ?: SERVER_HOME

    /** "~/x" → "<home>/x" for Kotlin-side uses (`File`, ACP `cwd`); shell commands expand `~` themselves. */
    suspend fun expandHome(path: String) = path.replaceFirst("~", home())

    /** Example: user 3, "owner/name" → "/data/users/3/.agentspawn/repos/owner_name". */
    suspend fun getRepoDir(repository: String) = expandHome(getRepoFolder(repository))

    /** Absolute projects path; non-shell uses such as ACP `cwd` don't expand `~`. */
    suspend fun getProjectDir(chatId: String) = expandHome(getProjectFolder(chatId))
}


object Prompt {

    /** One request for commit message, PR title and PR body; saves two agent round trips per PR. */
    val generateChangeTextsPrompt = """
        You are a senior software engineer. Analyze the uncommitted code changes in this repository (run git diff / git status if needed).
        Return ONLY a single JSON object, no markdown fences and no other text, with exactly these string fields:
        "commitMessage": a short Conventional Commits message, <type>(<scope>): <description>, in English.
        "prTitle": a single punchy English sentence describing the technical change.
        "prBody": raw Markdown in English with the headings ## Summary, ## Changes (bullet points), ## Impact and optionally ## Testing.
    """.trimIndent()

    val generateCommitMessagePrompt = """
        You are a senior software engineer. Your task is to analyze the code changes you are given (changelist/diff) and write a short, concise commit message that follows the Conventional Commits standard.
        Rules:
        Format: Use the <type>(<scope>): <description> structure (e.g. feat(ui): add logout button or fix(api): resolve null pointer exception).
        Message only: Never include an introductory sentence, explanation, phrases like "Here is your message:" or markdown code blocks in your response. Return only the commit message itself.
        Language: Write the commit message in English.
        Content: Reflect "what" the change does and its technical purpose.
    """.trimIndent()

    val generatePullRequestBodyPrompt = """
        You are a professional software documentation specialist. Analyze the code changes you are given (changelist/diff) and write a clean, professional Pull Request (PR) body that follows GitHub/GitLab conventions.
        Rules:
        Structure: Use these headings: ## Summary, ## Changes, ## Impact. (Optional: ## Testing).
        Language: Write the PR content in English.
        Format: List the changes as bullet points.
        Content only: Do not include any introductory sentence, remarks like "Here is the PR description" or Markdown code blocks (triple backticks) in your response. Return only the raw Markdown text.
        Focus: Focus on technical details, but explain the functional change clearly.
    """.trimIndent()

    val generatePullRequestTitlePrompt = """
        You are a professional software documentation specialist. Analyze the code changes you are given (changelist/diff) and write a clean, professional Pull Request (PR) title that follows GitHub/GitLab conventions.
        Rules:
        Language: Write the PR title in English.
        Format: A single, punchy sentence.
        Content only: Do not include any introductory sentence, remarks like "Here is the PR title" or Markdown code blocks (triple backticks) in your response. Return only the raw text.
        Focus: Focus on technical details, but explain the functional change clearly.
    """.trimIndent()
}