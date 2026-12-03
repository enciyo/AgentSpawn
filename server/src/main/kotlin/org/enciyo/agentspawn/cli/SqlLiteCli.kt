package org.enciyo.agentspawn.cli

class SqlLiteCli(shellRunner: ShellRunner) : Cli(shellRunner) {

    companion object {
        const val TAG = "sqlite3"
    }


    override val program get() = Command.default(TAG)

}
