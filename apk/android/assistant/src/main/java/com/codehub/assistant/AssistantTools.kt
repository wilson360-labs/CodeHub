package com.codehub.assistant

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** An allowlisted function proposal. Arguments are validated again at execution time. */
data class AssistantToolCall(val name: String, val arguments: JSONObject)

data class AssistantTool(
    val name: String,
    val description: String,
    val parameters: JSONObject,
    val requiresConfirmation: Boolean = false,
    val isEcosystem: Boolean = false,
) {
    fun asJson(): JSONObject = JSONObject()
        .put("type", "function")
        .put("function", JSONObject().put("name", name).put("description", description).put("parameters", parameters))
}

/** Contracts implemented by the host app. :assistant does not depend on :codesu. */
interface AssistantActionGateway {
    suspend fun executeSystem(call: AssistantToolCall): AssistantExecutionResult
    suspend fun executeEcosystem(call: AssistantToolCall): AssistantExecutionResult
    fun isCodeSuAuthorized(): Boolean = false
}

data class AssistantExecutionResult(val success: Boolean, val message: String, val needsFollowUp: Boolean = false)

object AssistantToolRegistry {
    private fun stringArg(description: String, max: Int = 240) = JSONObject()
        .put("type", "string").put("description", description).put("maxLength", max)
    private fun objectSchema(vararg args: Pair<String, JSONObject>) = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject().apply { args.forEach { put(it.first, it.second) } })
        .put("required", JSONArray(args.map { it.first }))
        .put("additionalProperties", false)

    // This catalog is descriptive only. Never accept arbitrary function names or shell text.
    val tools: List<AssistantTool> = listOf(
        AssistantTool("set_brightness", "Set display brightness from 0 to 255", objectSchema("value" to JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 255))),
        AssistantTool("set_volume", "Set media volume from 0 to 100 percent", objectSchema("percent" to JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 100))),
        AssistantTool("open_wifi_panel", "Open Android Wi-Fi controls", objectSchema()),
        AssistantTool("open_bluetooth_panel", "Open Android Bluetooth controls", objectSchema()),
        AssistantTool("open_wifi_settings", "Open Android Wi-Fi settings", objectSchema()),
        AssistantTool("open_bluetooth_settings", "Open Android Bluetooth settings", objectSchema()),
        AssistantTool("open_app", "Open an installed application by visible name", objectSchema("app_name" to stringArg("Installed app label", 80))),
        AssistantTool("call_number", "Prepare a call after explicit user confirmation", objectSchema("target" to stringArg("Contact name or phone number", 100)), true),
        AssistantTool("prepare_sms", "Prepare a message draft; user sends it", objectSchema("target" to stringArg("Phone number or contact", 100), "body" to stringArg("Message body", 1000)), true),
        AssistantTool("set_timer", "Open the Android timer UI", JSONObject().put("type", "object").put("properties", JSONObject().put("seconds", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 86400)).put("label", stringArg("Timer label", 80))).put("required", JSONArray(listOf("seconds"))).put("additionalProperties", false)),
        AssistantTool("set_alarm", "Open the Android alarm UI", JSONObject().put("type", "object").put("properties", JSONObject().put("hour", JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 23)).put("minute", JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 59)).put("label", stringArg("Alarm label", 80))).put("required", JSONArray(listOf("hour", "minute"))).put("additionalProperties", false)),
        AssistantTool("navigate", "Open a map destination for review", objectSchema("destination" to stringArg("Destination", 300))),
        AssistantTool("calendar_event", "Prepare an event for user review", objectSchema("title" to stringArg("Event title", 200)), true),
        AssistantTool("open_camera", "Open the system camera", objectSchema()),
        AssistantTool("open_flashlight", "Open the flashlight control", objectSchema()),
        AssistantTool("volume_up", "Increase media volume by one step", objectSchema()),
        AssistantTool("volume_down", "Decrease media volume by one step", objectSchema()),
        AssistantTool("ui_click", "Click a visible control by label or resource id", objectSchema("target" to stringArg("Exact visible label or resource id", 160)), true),
        AssistantTool("ui_set_text", "Fill the focused non-password field", objectSchema("text" to stringArg("Text to enter", 1000)), true),
        AssistantTool("ui_scroll", "Scroll the current screen", objectSchema("direction" to JSONObject().put("type", "string").put("enum", JSONArray(listOf("up", "down"))))),
        AssistantTool("ui_back", "Navigate back", objectSchema()),
        AssistantTool("ui_home", "Return to the home screen", objectSchema()),
        AssistantTool("codebeat_play", "Open CodeBeat playback", objectSchema(), isEcosystem = true),
        AssistantTool("codestream_search", "Search CodeStream videos", objectSchema("query" to stringArg("Search terms", 200)), isEcosystem = true),
        AssistantTool("open_weather", "Open CodeHub weather", objectSchema(), isEcosystem = true),
        AssistantTool("open_store", "Open CodeHub Store", objectSchema(), isEcosystem = true),
        AssistantTool("open_my_apps", "Open CodeHub My Apps", objectSchema(), isEcosystem = true),
        AssistantTool("open_profile", "Open CodeHub profile", objectSchema(), isEcosystem = true),
        AssistantTool("open_code_su", "Open CodeSu screen", objectSchema(), isEcosystem = true),
        AssistantTool("open_downloads", "Open CodeHub downloads", objectSchema(), isEcosystem = true),
        AssistantTool("open_privacy", "Open CodeHub privacy and VPN controls", objectSchema(), isEcosystem = true),
        AssistantTool("open_assistant_settings", "Open Code Assistant settings", objectSchema(), isEcosystem = true),
        AssistantTool("web_search", "Open a web search", objectSchema("query" to stringArg("Search terms", 240)), isEcosystem = true),
    )
    private val byName = tools.associateBy(AssistantTool::name)
    fun schemaJson(): JSONArray = JSONArray(tools.map(AssistantTool::asJson))
    fun isEcosystemTool(name: String): Boolean = byName[name]?.isEcosystem == true
    fun validate(call: AssistantToolCall): AssistantTool? {
        val schema = byName[call.name] ?: return null
        if (call.arguments.length() > 8) return null
        val properties = schema.parameters.getJSONObject("properties")
        if (call.arguments.keys().asSequence().any { key -> !properties.has(key) }) return null
        val required = schema.parameters.optJSONArray("required")
        if (required != null && (0 until required.length()).any { !call.arguments.has(required.getString(it)) }) return null
        for (key in call.arguments.keys()) {
            val rule = properties.optJSONObject(key) ?: continue
            val value = call.arguments.opt(key)
            when (rule.optString("type")) {
                "string" -> if (value !is String || value.length > rule.optInt("maxLength", 1000)) return null
                "integer" -> {
                    if (value !is Number) return null
                    if (value.toDouble() % 1.0 != 0.0 || value.toInt() < rule.optInt("minimum", Int.MIN_VALUE) || value.toInt() > rule.optInt("maximum", Int.MAX_VALUE)) return null
                }
            }
            val enum = rule.optJSONArray("enum")
            if (enum != null && (0 until enum.length()).none { enum.optString(it) == value }) return null
        }
        return schema
    }
}

object AssistantGatewayRegistry {
    @Volatile var gateway: AssistantActionGateway? = null
}

internal object AssistantToolExecutor {
    suspend fun execute(call: AssistantToolCall, userConfirmed: Boolean = false): AssistantExecutionResult {
        val definition = AssistantToolRegistry.validate(call)
            ?: return AssistantExecutionResult(false, "La herramienta o sus argumentos no están permitidos.")
        if (definition.requiresConfirmation && !userConfirmed) return AssistantExecutionResult(false, "La acción necesita una confirmación explícita. Escribe de nuevo la orden y pulsa Ejecutar orden.", true)
        if (call.name.startsWith("ui_")) return AssistantAutomationService.perform(call)
        val gateway = AssistantGatewayRegistry.gateway
        if (gateway != null) {
            val result = if (AssistantToolRegistry.isEcosystemTool(call.name)) {
                withContext(Dispatchers.Main.immediate) { gateway.executeEcosystem(call) }
            } else withContext(Dispatchers.IO) { gateway.executeSystem(call) }
            if (result.success || result.needsFollowUp) return result
        }
        return AssistantExecutionResult(false, "No hay un motor autorizado que confirme esta acción. Android no ejecutó nada.")
    }

    suspend fun cascade(call: AssistantToolCall, userConfirmed: Boolean = false, standardIntentFallback: suspend () -> AssistantExecutionResult): AssistantExecutionResult {
        val definition = AssistantToolRegistry.validate(call)
            ?: return AssistantExecutionResult(false, "La acción solicitada no está registrada.")
        if (definition.requiresConfirmation && !userConfirmed) return AssistantExecutionResult(false, "Esta acción requiere confirmación visible.", true)
        val system = AssistantGatewayRegistry.gateway?.let { gateway ->
            if (AssistantToolRegistry.isEcosystemTool(call.name)) {
                withContext(Dispatchers.Main.immediate) { gateway.executeEcosystem(call) }
            } else withContext(Dispatchers.IO) { gateway.executeSystem(call) }
        }
        if (system?.success == true) return system
        val ui = if (call.name.startsWith("ui_")) AssistantAutomationService.perform(call) else null
        if (ui?.success == true) return ui
        val intent = standardIntentFallback()
        if (intent.success) return intent
        return AssistantExecutionResult(false, listOfNotNull(system?.message, ui?.message, intent.message).joinToString(" ").ifBlank { "Android no confirmó la acción." })
    }
}
