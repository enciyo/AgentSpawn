package org.enciyo.agentspawn.cli.acp

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.client.ClientSession
import com.agentclientprotocol.model.SessionConfigId
import com.agentclientprotocol.model.SessionConfigOption
import com.agentclientprotocol.model.SessionConfigOptionCategory
import com.agentclientprotocol.model.SessionConfigOptionValue
import com.agentclientprotocol.model.SessionConfigSelectOptions

// An agent offers its models either through `session/set_model` (ClientSession.availableModels) or as select
// options of a "model" config (ClientSession.configOptions); these helpers cover both.

/** Model names the agent offers; empty when it offers none. */
@OptIn(UnstableApi::class)
internal fun ClientSession.modelNames(): List<String> =
    availableModels.map { it.name }.ifEmpty { modelOptions().map { it.value } }

/** Switches to [model] when the agent offers it. Best effort: a missing model or a failure is only logged. */
@OptIn(UnstableApi::class)
internal suspend fun ClientSession.selectModel(model: String) {
    if (model.isBlank()) return
    val selection = runCatching {
        availableModels.firstOrNull { matchesModel(it.modelId.value, it.name, model) }?.let {
            setModel(it.modelId)
            return@runCatching
        }
        modelOptions().firstOrNull { it.matches(model) }?.let {
            setConfigOption(it.configId, SessionConfigOptionValue.StringValue(it.value))
            return@runCatching
        }
        println("[ACP] model not offered by agent: $model")
    }
    selection.onFailure { println("[ACP] model selection failed ($model): ${it.message}") }
}

/** Ids may carry a variant suffix: `opus[1m]` matches a request for `opus`. */
internal fun matchesModel(modelId: String, name: String, model: String) = modelId == model ||
    name.equals(model, ignoreCase = true) ||
    modelId.substringBefore('[').equals(model, ignoreCase = true)

/** Select options of the agent's "model" config; used when it doesn't support `session/set_model`. */
@OptIn(UnstableApi::class)
private fun ClientSession.modelOptions(): List<ModelOption> {
    if (!configOptionsSupported) return emptyList()
    return configOptions.value
        .filterIsInstance<SessionConfigOption.Select>()
        .filter { it.category == SessionConfigOptionCategory.MODEL }
        .flatMap { config ->
            val options = when (val choices = config.options) {
                is SessionConfigSelectOptions.Flat -> choices.options
                is SessionConfigSelectOptions.Grouped -> choices.groups.flatMap { it.options }
            }
            options.map { ModelOption(configId = config.id, value = it.value.value, name = it.name) }
        }
}

private data class ModelOption(
    val configId: SessionConfigId,
    val value: String,
    val name: String,
) {
    fun matches(model: String) = value.equals(model, ignoreCase = true) || name.equals(model, ignoreCase = true)
}
