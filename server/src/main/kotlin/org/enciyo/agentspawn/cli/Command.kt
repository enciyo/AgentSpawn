package org.enciyo.agentspawn.cli


abstract class Command(val str: String) {

    companion object {
        fun default(str: String): Command = object : Command(str) {}
        fun empty(): Command = Command.default("")
    }

}

/** One `sh` word with no expansion: `it's $(x)` → `'it'\''s $(x)'`. For text that isn't ours, e.g. a PR body. */
internal fun String.shellEscape(): String = "'${replace("'", "'\\''")}'"

