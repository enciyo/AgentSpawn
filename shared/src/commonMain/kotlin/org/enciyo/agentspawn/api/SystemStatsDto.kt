package org.enciyo.agentspawn.api

import kotlinx.serialization.Serializable

/** Machine usage where the server runs (inside Docker: the container's view). */
@Serializable
data class SystemStatsDto(
    /** 0–100; null until the OS has a first sample. */
    val cpuPercent: Double?,
    val cpuCores: Int,
    val memoryUsedBytes: Long,
    val memoryTotalBytes: Long,
    val diskUsedBytes: Long,
    val diskTotalBytes: Long,
)
