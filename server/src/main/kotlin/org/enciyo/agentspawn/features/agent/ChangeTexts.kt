package org.enciyo.agentspawn.features.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Commit message and PR texts produced for one push. */
@Serializable
data class ChangeTexts(
    val commitMessage: String = "",
    val prTitle: String = "",
    val prBody: String = "",
) {
    val isComplete: Boolean
        get() = commitMessage.isNotBlank() && prTitle.isNotBlank() && prBody.isNotBlank()

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Agents sometimes wrap the JSON in prose or ``` fences, so only the outermost object is parsed. */
        fun parse(answer: String): ChangeTexts? {
            val start = answer.indexOf('{')
            val end = answer.lastIndexOf('}')
            if (start !in 0..<end) return null
            return runCatching { json.decodeFromString<ChangeTexts>(answer.substring(start, end + 1)) }.getOrNull()
        }
    }
}
