package org.enciyo.agentspawn.api

import kotlinx.serialization.Serializable

/** The code a provider's login page shows, sent back to the CLI login waiting for it. */
@Serializable
data class LoginCodeRequest(
    val code: String,
)
