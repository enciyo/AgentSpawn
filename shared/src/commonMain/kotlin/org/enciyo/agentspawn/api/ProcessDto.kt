package org.enciyo.agentspawn.api

import kotlinx.serialization.Serializable

/** A process started by the server (agent sessions, shells, logins) or by one of its children. */
@Serializable
data class ProcessDto(
    val pid: Long,
    val parentPid: Long?,
    /** Full command line; just the executable when the OS hides arguments. */
    val command: String,
    /** Epoch millis; null when the OS doesn't report it. */
    val startedAt: Long?,
    val cpuMillis: Long?,
)
