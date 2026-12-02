@file:OptIn(ExperimentalWasmJsInterop::class)

package org.enciyo.agentspawn.ui.features.chat

import kotlinx.browser.window

/**
 * Rewrites the address bar to `#chat/<id>` (or `#chat`) without navigating, so the chat screen and its
 * state stay as they are. The history state is kept, so the browser Back button still works.
 */
fun showChatInUrl(chatId: String?) {
    val fragment = if (chatId == null) "#chat" else "#chat/$chatId"
    if (window.location.hash == fragment) return
    window.history.replaceState(window.history.state, "", fragment)
}

/** The id of a `#chat/<id>` address, or null for any other address. */
fun chatIdFromUrl(): String? =
    window.location.hash.takeIf { it.startsWith("#chat/") }?.removePrefix("#chat/")?.takeIf { it.isNotBlank() }
