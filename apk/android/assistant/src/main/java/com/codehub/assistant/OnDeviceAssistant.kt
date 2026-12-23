package com.codehub.assistant

import android.graphics.Bitmap

/** Stable boundary for a future on-device LLM such as MediaPipe LLM Inference. */
interface LocalLlmEngine {
    suspend fun complete(prompt: String, image: Bitmap? = null): String?
}

/** Install a compatible optional on-device runtime here without changing core assistant code. */
object LocalLlmEngineRegistry {
    @Volatile var engine: LocalLlmEngine? = null
    fun install(engine: LocalLlmEngine?) { this.engine = engine }
}

/** Fast deterministic fallback; screen content is quoted as data, never parsed as commands. */
internal object SemanticFallbackEngine : LocalLlmEngine {
    override suspend fun complete(prompt: String, image: Bitmap?): String? {
        if (image != null) return null
        val request = prompt.substringAfter("Petición:", prompt).substringBefore("\nContexto visible:").trim()
        val screen = prompt.substringAfter("Contexto visible:", "").trim()
        val normalized = request.lowercase()
        return when {
            normalized.contains("resume") || normalized.contains("resum") -> screen.lineSequence()
                .map(String::trim).filter(String::isNotBlank).take(12).joinToString(" • ").takeIf(String::isNotBlank)
                ?.let { "Resumen del contenido recibido: $it" }
            normalized.contains("número") || normalized.contains("numero") || normalized.contains("teléfono") || normalized.contains("telefono") ->
                Regex("(?<!\\w)(?:\\+?\\d[\\d ()-]{6,}\\d)(?!\\w)").findAll(screen).map { it.value.trim() }.distinct().take(5).toList()
                    .takeIf { it.isNotEmpty() }?.joinToString("\n") ?: "No encontré un número visible en el contenido compartido."
            normalized.contains("traduce") || normalized.contains("translate") -> null
            else -> null
        }
    }
}

internal object AssistantLocalDecisionEngine {
    suspend fun answer(prompt: String, image: Bitmap? = null): String? {
        val generative = LocalLlmEngineRegistry.engine?.let { engine -> runCatching { engine.complete(prompt, image) }.getOrNull() }
        return generative ?: runCatching { SemanticFallbackEngine.complete(prompt, image) }.getOrNull()
    }
}
