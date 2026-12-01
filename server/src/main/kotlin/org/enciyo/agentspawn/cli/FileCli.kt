package org.enciyo.agentspawn.cli

import arrow.core.Either
import org.enciyo.agentspawn.AppError
import org.enciyo.agentspawn.api.ShellResult

class FileCli(shellRunner: ShellRunner) : Cli(shellRunner) {

    override val program: Command get() = Command.default("")

    private object FileCommand {
        data class List(val path: String? = null) : Command("ls $path")
        data class MakeDirectory(val path: String) : Command("mkdir -p $path")
        data class Delete(val path: String) : Command("rm -rf $path")
        data class Read(val path: String) : Command("cat $path")
        data class HasContent(val path: String) : Command("test -s $path")
        /** The content goes on stdin: argv is readable by every user in /proc/<pid>/cmdline. */
        data class Write(val path: String) : Command("cat > $path")
    }

    suspend fun list(
        path: String,
    ): Either<AppError, List<String>> =
        run(FileCommand.List(path))
            .map { it.output.trim().lines() }

    suspend fun make(path: String): Either<AppError, Boolean> =
        run(FileCommand.MakeDirectory(path))
            .map { it.output.trim().lines() }
            .map { it.isEmpty() }

    suspend fun delete(string: String): Either<AppError, ShellResult> =
        run(FileCommand.Delete(string))

    suspend fun read(string: String): Either<AppError, ShellResult> =
        run(FileCommand.Read(string))

    /**
     * Whether [path] exists and is not empty, from the exit code of `test -s`, which a lost output cannot hide.
     * An unknown answer (timeout, error) counts as content, so a caller never overwrites a file it could not check.
     */
    suspend fun hasContent(path: String): Either<AppError, Boolean> =
        run(FileCommand.HasContent(path)).map { it.exitCode != 1 }

    suspend fun write(path: String, content: String): Either<AppError, ShellResult> =
        run(FileCommand.Write(path), stdin = content)

}