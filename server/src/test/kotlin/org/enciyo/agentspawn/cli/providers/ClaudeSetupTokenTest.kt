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
    fun `hide turns a terminal's login prompt into plain text with a clean URL`() {
        val esc = "\u001B"
        val bel = "\u0007"
        val url = "https://claude.ai/oauth/authorize?code=true&client_id=abc&state=xyz"
        // What `claude setup-token` prints under `script`: cursor moves between words, the URL as a link, CR CR LF
        val output = listOf(
            "$esc]11;?$bel$esc[c$esc[2GBrowser$esc[10Gdidn't$esc[17Gopen?",
            "$esc]8;id=13t1voa;$url$bel$url$esc]8;;$bel",
            "$esc[2GPaste$esc[8Gcode$esc[13Ghere$esc[18Gif$esc[21Gprompted",
            "$esc[3C$esc[2A$esc(B\u000F$esc[?2004h",
        ).joinToString("\r\r\n")

        val text = ClaudeSetupToken.hide(output)

        assertTrue("Browser didn't open?" in text, text)
        assertTrue("Paste code here if prompted" in text, text)
        // The client takes the first `https://\S+`
        assertEquals(url, Regex("""https://\S+""").find(text)?.value)
        assertFalse(text.any { it.isISOControl() && it != '\n' }, text)
    }

    @Test
    fun `hide drops box lines so an OAuth error stays readable`() {
        val esc = "\u001B"
        val border = "─".repeat(990)
        val output = listOf(
            "$esc[2G╭$border╮",
            "$esc[2G│$esc[4G****thhHxA$esc[1000G│",
            "$esc[2G╰$border╯",
            "$esc[2G✘$esc[4GOAuth error: That code wasn't accepted.",
            "$esc[2GPress$esc[8GEnter$esc[14Gto$esc[17Gretry",
        ).joinToString("\r\r\n")

        val text = ClaudeSetupToken.hide(output)

        assertEquals("****thhHxA\n✘ OAuth error: That code wasn't accepted.\nPress Enter to retry", text.lines().joinToString("\n") { it.trim() })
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
