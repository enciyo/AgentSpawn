package org.enciyo.agentspawn.features.agent

import org.enciyo.agentspawn.api.AgentProvider

/**
 * Adds a note at the end of a PR body naming the provider and model that wrote the change, e.g.
 * `_Written by **Cursor** · `composer-2.5` via AgentSpawn_`. An empty model (the agent's default) is left out.
 */
internal fun withPrAttribution(body: String, provider: String, model: String): String {
    // Stored as text (e.g. "cursor"); shown with the enum's spelling when known
    val providerName = AgentProvider.entries.firstOrNull { it.name.equals(provider, ignoreCase = true) }?.name ?: provider
    val writer = if (model.isBlank()) "**$providerName**" else "**$providerName** · `$model`"
    return "${body.trimEnd()}\n\n---\n_Written by $writer via AgentSpawn_"
}
