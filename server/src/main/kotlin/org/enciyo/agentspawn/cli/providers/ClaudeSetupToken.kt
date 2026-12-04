package org.enciyo.agentspawn.cli.providers

/**
 * The long-lived token `claude setup-token` prints, e.g. `sk-ant-oat01-AbCd...` (about 100 characters).
 *
 * The CLI draws a terminal UI, so its output holds ANSI escapes and wraps the token at the terminal width
 * (80 columns without a terminal). One token can then span two lines:
 * ```
 * sk-ant-oat01-AbCd...(80 characters)
 * ...EfGh
 * ```
 */
internal object ClaudeSetupToken {

    /**
     * Cursor moves to the right (`ESC[10G`, `ESC[3C`). In a terminal the CLI puts these between words
     * instead of spaces: `ESC[2GBrowser ESC[10Gdidn't` reads "Browser didn't".
     */
    private val CURSOR_FORWARD = Regex("""\u001B\[[0-9]*[GC]""")

    /** Colors and cursor moves (`ESC[33m`, `ESC7`) and links (`ESC]8;;url BEL`). */
    private val ANSI_ESCAPE = Regex("""\u001B(?:\[[0-?]*[ -/]*[@-~]|][^\u0007\u001B]*(?:\u0007|\u001B\\)|[ -/]*[0-~])""")

    /** Control characters left after the escapes (`\r` of a terminal's `\r\n`, BEL, SI); keeps `\n` and tab. */
    private val CONTROL_CHARACTER = Regex("""[\u0000-\u0008\u000B-\u001F\u007F]""")

    /**
     * Box lines and logo blocks (`╭───╮`, `░▓█`). They fill an error message with characters the web font
     * can't draw; e.g. the input box border pushed "OAuth error: That code wasn't accepted" out of the message.
     */
    private val BOX_DRAWING = Regex("""[─-▟]+""")
    private val SPACES = Regex(""" {2,}""")
    private val TOKEN = Regex("""sk-ant-[A-Za-z0-9_-]+""")
    private val TOKEN_AT_LINE_END = Regex("""sk-ant-[A-Za-z0-9_-]*$""")
    private val TOKEN_PART = Regex("""[A-Za-z0-9_-]+""")

    /** Shorter matches are not a token, e.g. a `sk-ant-oat01-...` example in a message. */
    private const val MIN_TOKEN_LENGTH = 40

    const val HIDDEN = "[token hidden]"

    /** The token in [output], or `null` when it printed none. */
    fun find(output: String): String? =
        TOKEN.findAll(unwrap(output)).map { it.value }.firstOrNull { it.length >= MIN_TOKEN_LENGTH }

    /** [output] without escapes and with every token replaced by [HIDDEN], so it can be shown or logged. */
    fun hide(output: String): String =
        unwrap(output).replace(TOKEN, HIDDEN).lines().filter { it.isNotBlank() }.joinToString("\n")

    /** Strips the escapes and joins a token wrapped over several lines back into one line. */
    private fun unwrap(output: String): String {
        val lines = mutableListOf<String>()
        var tokenContinues = false
        val text = output.replace(CURSOR_FORWARD, " ").replace(ANSI_ESCAPE, "").replace(CONTROL_CHARACTER, "")
            .replace(BOX_DRAWING, "").replace(SPACES, " ")
        for (line in text.lines()) {
            val trimmed = line.trim()
            // A wrapped token goes on in the next lines, which hold nothing but token characters
            if (tokenContinues && TOKEN_PART.matches(trimmed)) {
                lines[lines.lastIndex] += trimmed
                continue
            }
            lines += line.trimEnd()
            tokenContinues = TOKEN_AT_LINE_END.containsMatchIn(lines.last())
        }
        return lines.joinToString("\n")
    }
}
