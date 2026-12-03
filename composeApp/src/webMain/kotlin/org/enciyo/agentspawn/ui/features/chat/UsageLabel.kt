package org.enciyo.agentspawn.ui.features.chat

import org.enciyo.agentspawn.api.AgentUsage
import kotlin.math.round

/** `12.3k tok · $0.42`; the cost part is left out when the provider reported none. */
internal fun AgentUsage.label(): String {
    val tokens = "${tokenCount(totalTokens)} tok"
    return if (costUsd > 0) "$tokens · \$${twoDecimals(costUsd)}" else tokens
}

private fun tokenCount(count: Long): String = when {
    count >= 1_000_000 -> "${oneDecimal(count / 1_000_000.0)}M"
    count >= 1_000 -> "${oneDecimal(count / 1_000.0)}k"
    else -> count.toString()
}

private fun oneDecimal(value: Double): String = (round(value * 10) / 10).toString()

private fun twoDecimals(value: Double): String {
    val cents = round(value * 100).toLong()
    return "${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
}
