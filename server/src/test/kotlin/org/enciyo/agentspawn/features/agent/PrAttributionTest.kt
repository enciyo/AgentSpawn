package org.enciyo.agentspawn.features.agent

import org.enciyo.agentspawn.api.AgentProvider
import kotlin.test.Test
import kotlin.test.assertEquals

class PrAttributionTest {

    @Test
    fun `the note at the end names the provider and model`() {
        assertEquals(
            "## Summary\nFix\n\n---\n_Written by **Cursor** · `composer-2.5` via AgentSpawn_",
            withPrAttribution("## Summary\nFix\n\n", "cursor", "composer-2.5"),
        )
    }

    @Test
    fun `an empty model, the agent's default, names only the provider`() {
        assertEquals(
            "Body\n\n---\n_Written by **Claude** via AgentSpawn_",
            withPrAttribution("Body", AgentProvider.Claude.name, ""),
        )
    }
}
