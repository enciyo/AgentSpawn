package org.enciyo.agentspawn.features.process

import com.sun.management.OperatingSystemMXBean
import org.enciyo.agentspawn.api.SystemStatsDto
import java.io.File
import java.lang.management.ManagementFactory

/**
 * CPU, memory and disk usage of the machine (container-aware on the JDK, so Docker reports its limits).
 * [usersRoot] holds every user's home, and with it all agent workspaces.
 */
class SystemStatsService(private val usersRoot: String) {

    private val os = ManagementFactory.getOperatingSystemMXBean() as OperatingSystemMXBean

    /**
     * Linux: MemAvailable, which counts reclaimable file cache as free (MemFree alone made an idle box look ~3 GB busy).
     * Elsewhere, or when /proc is unreadable: the JDK's free memory.
     */
    private fun availableMemory(): Long = runCatching {
        File("/proc/meminfo").readLines()
            .first { it.startsWith("MemAvailable:") }
            .split(Regex("\\s+"))[1].toLong() * 1024 // value is in kB
    }.getOrDefault(os.freeMemorySize)

    fun stats(): SystemStatsDto {
        // Disk where agent workspaces live; falls back to / before the folder exists
        val disk = File(usersRoot).takeIf { it.exists() } ?: File("/")
        return SystemStatsDto(
            // Negative means "no sample yet" (the very first call)
            cpuPercent = os.cpuLoad.takeIf { it >= 0 }?.times(100),
            cpuCores = os.availableProcessors,
            memoryUsedBytes = os.totalMemorySize - availableMemory(),
            memoryTotalBytes = os.totalMemorySize,
            diskUsedBytes = disk.totalSpace - disk.usableSpace,
            diskTotalBytes = disk.totalSpace,
        )
    }
}
