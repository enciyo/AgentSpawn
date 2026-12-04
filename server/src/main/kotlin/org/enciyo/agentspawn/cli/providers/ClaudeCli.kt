package org.enciyo.agentspawn.cli.providers

import arrow.core.Either
import arrow.core.flatMap
import arrow.core.raise.either
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.api.McpConfigDto
import org.enciyo.agentspawn.api.ShellResult
import org.enciyo.agentspawn.cli.Cli
import org.enciyo.agentspawn.cli.Command
import org.enciyo.agentspawn.cli.FileCli
import org.enciyo.agentspawn.cli.InteractiveLogin
import org.enciyo.agentspawn.cli.Folders
import org.enciyo.agentspawn.cli.isLegacySseEndpoint
import org.enciyo.agentspawn.cli.ProcessLauncher
import org.enciyo.agentspawn.cli.ShellRunner
import org.enciyo.agentspawn.cli.acp.AcpAgent
import org.enciyo.agentspawn.cli.agent.AgentCli
import org.enciyo.agentspawn.features.auth.PendingLogins
import org.enciyo.agentspawn.features.auth.currentUser
import org.enciyo.agentspawn.features.secrets.SecretKind
import org.enciyo.agentspawn.features.secrets.SecretStore
import java.util.concurrent.ConcurrentHashMap


private val json = Json { ignoreUnknownKeys = true }


/**
 * Claude logs in with `claude setup-token`: the long-lived token it prints goes to the [secretStore], and every
 * process of the user gets it as `CLAUDE_CODE_OAUTH_TOKEN`. Users who logged in before that keep their
 * `~/.claude/.credentials.json` login until they log out.
 */
class ClaudeCli(
    shellRunner: ShellRunner,
    val fileCli: FileCli,
    private val launcher: ProcessLauncher,
    private val secretStore: SecretStore,
) : Cli(shellRunner), AgentCli, PendingLogins {

    override val program = Command.default("claude")

    // Claude Code has no built-in ACP mode; the official adapter uses the same session files as the Claude Agent SDK
    override val acp = AcpAgent(command = ACP_COMMAND, launcher = launcher, mcpServers = ::mcpServers)

    private object Commands {
        object Auth : Command("auth")
        object Login : Command("login")
        object Logout : Command("logout")
        object Status : Command("status")
        object JsonOutput : Command("--json")
    }

    companion object {
        const val ACP_COMMAND = "npx -y @agentclientprotocol/claude-agent-acp@0.93.0"
        private const val LOGIN_URL_WAIT_SECONDS = 8L
        private const val LOGIN_CODE_WAIT_SECONDS = 30L
        private const val LOGIN_COMMAND = "claude setup-token"

        /** What status shows for a token login: `claude auth status` knows no email for it. */
        private const val TOKEN_ACCOUNT = "Claude token"

        // Claude: ~/.claude/projects/{cwd with non-alphanumeric characters replaced by '-'}/{sessionId}.jsonl
        private fun projectKey(path: String) = path.replace(Regex("[^A-Za-z0-9]"), "-")

        // Only sessions opened by AgentSpawn (~/projects/*) of the current user.
        // Example: user 3 → ~/.claude/projects/-data-users-3-projects-*
        private suspend fun agentspawnSessions() =
            "~/.claude/projects/${projectKey(Folders.expandHome(Folders.ROOT_PROJECTS))}-*"
    }

    // Without a browser (Docker) `claude setup-token` prints an OAuth URL and waits for the code from that page.
    // One pending login per user, so a code one user pastes never reaches another user's login.
    private val interactiveLogins = ConcurrentHashMap<Int, InteractiveLogin>()

    private suspend fun interactiveLogin(): InteractiveLogin =
        interactiveLogins.computeIfAbsent(currentUser().userId) {
            InteractiveLogin(
                LOGIN_COMMAND,
                launcher,
                // The CLI treats an empty token as none: a stored, maybe revoked, token stays out of the new login
                env = mapOf(SecretKind.CLAUDE.envVar to ""),
                hideSecrets = ClaudeSetupToken::hide,
                // `claude setup-token` prints no login URL without a terminal
                terminal = true,
            )
        }

    override fun forget(userId: Int) {
        interactiveLogins.remove(userId)?.cancel()
    }

    override suspend fun login(): Either<AppError, ShellResult> =
        interactiveLogin().start(currentUser(), waitSeconds = LOGIN_URL_WAIT_SECONDS)
            // A browser on this machine can finish the login right away; its token is then already printed
            // Otherwise the output holds the URL in terminal escapes (`ESC]8;;url BEL`); the client finds it in plain text
            .flatMap { if (it.exitCode == 0) saveSetupToken(it) else Either.Right(it.copy(output = ClaudeSetupToken.hide(it.output))) }

    override suspend fun submitLoginCode(code: String): Either<AppError, ShellResult> =
        interactiveLogin().submitCode(code, waitSeconds = LOGIN_CODE_WAIT_SECONDS)
            .flatMap { saveSetupToken(it) }

    /** Stores the token the finished login printed; the result shows the output with the token hidden. */
    internal suspend fun saveSetupToken(login: ShellResult): Either<AppError, ShellResult> = either {
        val token = ClaudeSetupToken.find(login.output)
            ?: raise(AppError.Internal("Claude login finished without printing a token. Start the login again."))
        Either.catch { secretStore.put(currentUser().userId, SecretKind.CLAUDE, token) }
            .mapLeft { AppError.Internal("The Claude token could not be saved. Start the login again.") }
            .bind()
        login.copy(output = ClaudeSetupToken.hide(login.output))
    }

    override suspend fun logout(): Either<AppError, ShellResult> {
        // The token first, so the CLI logout below already runs without it
        secretStore.delete(currentUser().userId, SecretKind.CLAUDE)
        // A login from before tokens were stored lives in ~/.claude/.credentials.json
        return run(
            Commands.Auth,
            Commands.Logout,
        )
    }

    override suspend fun status(): Either<AppError, ShellResult> =
        run(
            Commands.Auth,
            Commands.Status,
            Commands.JsonOutput,
            timeout = 10,
        ).map { result ->
            val status = runCatching { Json.parseToJsonElement(result.output).jsonObject }.getOrNull()
                ?.takeIf { it["loggedIn"]?.jsonPrimitive?.booleanOrNull == true }
                ?: return@map result
            // A `CLAUDE_CODE_OAUTH_TOKEN` login reports no email, e.g. {"loggedIn":true,"authMethod":"oauth_token"}
            val account = status["email"]?.jsonPrimitive?.contentOrNull ?: TOKEN_ACCOUNT
            // AgentService expects Cursor's "Logged in as <user>" format
            result.copy(output = "Logged in as $account")
        }

    override suspend fun clear() {
        fileCli.delete(agentspawnSessions())
    }

    /**
     * Converts the current user's ~/.agentspawn/mcp.json into an ACP McpServer list (stdio or http).
     * Read by a process of the user, not the server: the server (root) would follow a link the user planted
     * there into another user's home and hand them that user's MCP tokens.
     */
    internal suspend fun mcpServers(): JsonArray {
        val text = fileCli.read(Folders.MCP_CONFIG).getOrNull()?.takeIf { it.exitCode == 0 }?.output
            ?: return JsonArray(emptyList())
        val config = runCatching { json.decodeFromString<McpConfigDto>(text) }
            .getOrNull() ?: return JsonArray(emptyList())
        return buildJsonArray {
            config.mcpServers.forEach { (name, server) ->
                addJsonObject {
                    put("name", name)
                    val url = server.url
                    if (url != null) {
                        put("type", if (url.isLegacySseEndpoint()) "sse" else "http")
                        put("url", url)
                        putJsonArray("headers") {
                            server.headers.forEach { (key, value) ->
                                addJsonObject {
                                    put("name", key)
                                    put("value", value)
                                }
                            }
                        }
                    } else {
                        put("command", server.command.orEmpty())
                        putJsonArray("args") { server.args.forEach { add(it) } }
                        putJsonArray("env") {
                            server.env.forEach { (key, value) ->
                                addJsonObject {
                                    put("name", key)
                                    put("value", value)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
