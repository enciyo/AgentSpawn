package org.enciyo.agentspawn.cli.providers

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClaudeSetupTokenTest {

    private val token = "sk-ant-oat01-" + "Ab3_-x".repeat(16)

    @Test
    fun `finds the token on a line of its own`() {
        val output = "Your OAuth token (valid for 1 year):\n\n$token\n\nStore this token securely."

        assertEquals(token, ClaudeSetupToken.find(output))
    }

    @Test
    fun `finds a token the terminal UI colored and wrapped at 80 columns`() {
        val output = terminalOutput(token)

        assertEquals(token, ClaudeSetupToken.find(output))
    }

    @Test
    fun `no token is null`() {
        val output = "\u001B[2mPaste code here if prompted >\u001B[22m ****\r\nOAuth error: Invalid code\r\n"

        assertNull(ClaudeSetupToken.find(output))
    }

    @Test
    fun `a short sk-ant mention is not a token`() {
        assertNull(ClaudeSetupToken.find("Tokens look like sk-ant-oat01-..., keep them secret"))
    }

    @Test
    fun `hide removes every part of a wrapped token`() {
        val hidden = ClaudeSetupToken.hide(terminalOutput(token))

        assertTrue(ClaudeSetupToken.HIDDEN in hidden, hidden)
        assertFalse(token.substring(20, 40) in hidden, hidden)
        assertFalse(token.takeLast(15) in hidden, hidden)
        assertTrue("Store this token securely." in hidden, hidden)
        assertFalse('\u001B' in hidden, hidden)
    }

    @Test
    fun `hide keeps output without a token`() {
        assertEquals("Login failed\nTry again", ClaudeSetupToken.hide("Login failed\r\nTry again"))
    }

    /** Roughly what `claude setup-token` prints into a pipe: colors, a link, CRLF, the token cut at 80 columns. */
    private fun terminalOutput(token: String): String {
        val esc = "\u001B"
        return listOf(
            "$esc]8;;https://claude.ai/oauth/authorize?code=true$esc\\https://claude.ai/oauth/authorize?code=true$esc]8;;$esc\\",
            "Paste code here if prompted > ****",
            "$esc[32m✓$esc[39m Long-lived authentication token created",
            "",
            "Your OAuth token (valid for 1 year):",
            "",
            "$esc[33m${token.take(80)}",
            "${token.drop(80)}$esc[39m   ",
            "",
            "${esc}7$esc[2mStore this token securely. You won't be able to see it again.$esc[22m${esc}8",
        ).joinToString("\r\n")
    }
}
