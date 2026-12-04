package org.enciyo.agentspawn.cli.acp

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.client.Client
import com.agentclientprotocol.client.ClientInfo
import com.agentclientprotocol.client.ClientOperationsFactory
import com.agentclientprotocol.client.ClientSession
import com.agentclientprotocol.common.ClientSessionOperations
import com.agentclientprotocol.common.SessionCreationParameters
import com.agentclientprotocol.model.ClientCapabilities
import com.agentclientprotocol.model.FileSystemCapability
import com.agentclientprotocol.model.SessionId
import com.agentclientprotocol.model.SessionUpdate
import com.agentclientprotocol.protocol.Protocol
import com.agentclientprotocol.transport.StdioTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.enciyo.agentspawn.cli.ProcessLauncher
import org.enciyo.agentspawn.features.auth.UserContext

class AcpException(message: String) : Exception(message)

/**
 * ACP session with one agent process. The ACP SDK ([Client]) speaks JSON-RPC over the process's stdio;
 * [AgentProcess] owns the process itself.
 */
@OptIn(UnstableApi::class)
class AcpConnection private constructor(
    osProcess: Process,
    onUpdate: suspend (SessionUpdate) -> Unit,
) : AutoCloseable {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val process = AgentProcess(osProcess, scope)
    private val protocol = Protocol(
        scope,
        StdioTransport(scope, Dispatchers.IO, input = process.stdoutLines(), output = process::writeLine),
    )
    private val client = Client(protocol)

    /** Handles the agent's calls back to us in every session this connection opens. */
    private val operations: ClientSessionOperations = AutoApprovingOperations(onUpdate)

    /**
     * Runs [block] against the agent. If the agent process died, the SDK's error is replaced with the agent's
     * stderr, which says why (e.g. not logged in).
     */
    suspend fun <T> run(block: suspend (Client) -> T): T =
        try {
            block(client)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (process.exitsWithin(EXIT_GRACE_MILLIS)) {
                throw AcpException("ACP agent exited: ${process.stderr().ifBlank { "no output" }}")
            }
            throw e
        }

    suspend fun newSession(parameters: SessionCreationParameters): ClientSession =
        run { it.newSession(parameters, ClientOperationsFactory { _, _ -> operations }) }

    /** Resumes [sessionId]; the agent replays its history as updates to `onUpdate`. */
    suspend fun loadSession(sessionId: String, parameters: SessionCreationParameters): ClientSession =
        run { it.loadSession(SessionId(sessionId), parameters, operations) }

    private suspend fun initialize() {
        protocol.start()
        run { it.initialize(CLIENT_INFO) }
    }

    override fun close() {
        runCatching { protocol.close() }
        process.close()
        scope.cancel()
    }

    companion object {
        private const val EXIT_GRACE_MILLIS = 500L

        /** The agent reads no files and runs no terminals through us; it uses its own tools for that. */
        private val CLIENT_INFO = ClientInfo(
            capabilities = ClientCapabilities(
                fs = FileSystemCapability(readTextFile = false, writeTextFile = false),
                terminal = false,
            ),
        )

        /**
         * Starts [command] for [user] and runs the ACP `initialize` handshake.
         * The caller resolves [user] because the SDK's coroutines run outside its context.
         */
        suspend fun start(
            launcher: ProcessLauncher,
            user: UserContext?,
            command: String,
            workingDir: String,
            onUpdate: suspend (SessionUpdate) -> Unit = {},
        ): AcpConnection {
            val connection = AcpConnection(launcher.start(user, command, workingDir), onUpdate)
            println("[ACP] started: $command (cwd=$workingDir, pid=${connection.process.pid})")
            try {
                connection.initialize()
            } catch (e: Throwable) {
                connection.close()
                throw e
            }
            return connection
        }
    }
}
