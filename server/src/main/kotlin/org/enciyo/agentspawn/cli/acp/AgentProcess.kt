package org.enciyo.agentspawn.cli.acp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * An agent's OS process: line-based stdio, a tail of its stderr for error messages, and stopping its process tree.
 * Reading stderr starts right away in [scope]; the caller cancels [scope] after [close].
 */
internal class AgentProcess(
    private val process: Process,
    scope: CoroutineScope,
) : AutoCloseable {

    private val writer = process.outputStream.bufferedWriter()
    private val stderrTail = ArrayDeque<String>()

    init {
        scope.launch { readStderr() }
    }

    val pid: Long get() = process.pid()

    fun stdoutLines(): Flow<String> = flow {
        val reader = process.inputStream.bufferedReader()
        while (true) {
            val line = runInterruptible { reader.readLine() } ?: break
            emit(line)
        }
    }

    suspend fun writeLine(line: String) = withContext(Dispatchers.IO) {
        writer.write(line)
        writer.newLine()
        writer.flush()
    }

    /** True when the process has exited, or exits within [millis]. */
    suspend fun exitsWithin(millis: Long): Boolean = runInterruptible { process.waitFor(millis, TimeUnit.MILLISECONDS) }

    /** The last [STDERR_TAIL] stderr lines. */
    fun stderr(): String = synchronized(stderrTail) { stderrTail.joinToString("\n") }

    /**
     * Stops the whole process tree, not just the `sh -c` wrapper: the agent runs as its child (with node and
     * language servers under it) and would otherwise be orphaned and keep running after every request.
     */
    override fun close() {
        runCatching { writer.close() }
        // Snapshot first: once the wrapper dies its children are re-parented and no longer its descendants
        val tree = process.descendants().toList() + process.toHandle()
        tree.forEach { it.destroy() }
        // Give them a moment to exit cleanly, then force whatever is left
        CompletableFuture.runAsync(
            { tree.filter { it.isAlive }.forEach { it.destroyForcibly() } },
            CompletableFuture.delayedExecutor(FORCE_KILL_DELAY_SECONDS, TimeUnit.SECONDS),
        )
    }

    private suspend fun readStderr() = runInterruptible {
        process.errorStream.bufferedReader().forEachLine { line ->
            synchronized(stderrTail) {
                stderrTail.addLast(line)
                if (stderrTail.size > STDERR_TAIL) stderrTail.removeFirst()
            }
        }
    }

    private companion object {
        const val STDERR_TAIL = 20
        const val FORCE_KILL_DELAY_SECONDS = 2L
    }
}
