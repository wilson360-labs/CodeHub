package com.codehub.assistant

internal sealed interface AssistantCommand {
    data class OpenApp(val requestedName: String) : AssistantCommand
    data class Unknown(val original: String) : AssistantCommand
}

internal object AssistantCommandParser {
    private val openAppPattern = Regex("^(?:abre|abrir|open|launch)\\s+(.+)$", RegexOption.IGNORE_CASE)

    fun parse(text: String): AssistantCommand {
        val clean = text.trim().replace(Regex("\\s+"), " ")
        val match = openAppPattern.matchEntire(clean)
        val appName = match?.groupValues?.getOrNull(1)?.trim()?.trim('"', '\'').orEmpty()
        return if (appName.isNotBlank()) AssistantCommand.OpenApp(appName)
        else AssistantCommand.Unknown(clean)
    }
}
