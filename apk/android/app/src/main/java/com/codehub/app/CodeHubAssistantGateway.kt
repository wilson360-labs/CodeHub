package com.codehub.app

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings
import android.os.Build
import com.codehub.app.codesu.App as CodeSuApp
import com.codehub.app.codesu.util.ShizukuPlusUtils
import com.codehub.assistant.AssistantActionGateway
import com.codehub.assistant.AssistantExecutionResult
import com.codehub.assistant.AssistantGatewayRegistry
import com.codehub.assistant.AssistantToolCall

/** Host adapter; privileged writes go only through CodeSu's existing AIDL allowlist. */
internal class CodeHubAssistantGateway(private val context: Context) : AssistantActionGateway {
    override fun isCodeSuAuthorized(): Boolean = runCatching { ShizukuPlusUtils.checkShizuku() }.getOrDefault(false)

    override suspend fun executeSystem(call: AssistantToolCall): AssistantExecutionResult {
        return when (call.name) {
        "set_brightness" -> {
            val value = call.arguments.optInt("value", -1)
            if (value !in 0..255) AssistantExecutionResult(false, "El brillo solicitado está fuera del rango 0–255.")
            else {
                val connected = runCatching { ShizukuPlusUtils.startCodeSuService() }.getOrDefault(false)
                if (!connected) AssistantExecutionResult(false, "CodeService no está autorizado. No cambié el brillo.")
                else {
                    val mode = ShizukuPlusUtils.setSystemSetting("system", "screen_brightness_mode", "0")
                    if (mode.isNotBlank()) AssistantExecutionResult(false, "CodeService rechazó el modo de brillo: $mode")
                    else {
                        val result = ShizukuPlusUtils.setSystemSetting("system", "screen_brightness", value.toString())
                        if (result.isNotBlank()) AssistantExecutionResult(false, "CodeService no confirmó el brillo: $result")
                        else {
                            val actual = ShizukuPlusUtils.getSystemSetting("system", "screen_brightness").toIntOrNull()
                            AssistantExecutionResult(actual == value, if (actual == value) "Brillo verificado en $actual de 255." else "El sistema no confirmó el valor solicitado.")
                        }
                    }
                }
            }
        }
        "set_volume" -> {
            val percent = call.arguments.optInt("percent", -1)
            if (percent !in 0..100) AssistantExecutionResult(false, "El volumen solicitado está fuera del rango 0–100.")
            else {
                val audio = context.getSystemService(AudioManager::class.java)
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val level = (max * percent / 100f).toInt().coerceIn(0, max)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0)
                val actual = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                AssistantExecutionResult(actual == level, "Volumen multimedia ${actual * 100 / max}% verificado.")
            }
        }
        "open_wifi_panel" -> open(
            Intent(if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS),
            "Abrí los controles de Wi-Fi de Android.",
        )
        "open_bluetooth_panel" -> open(
            Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
            "Abrí los controles de Bluetooth de Android.",
        )
        else -> AssistantExecutionResult(false, "CodeSu no ofrece esta operación como una acción autorizada.")
        }
    }

    override suspend fun executeEcosystem(call: AssistantToolCall): AssistantExecutionResult {
        val query = call.arguments.optString("query").trim()
        val intent = when (call.name) {
            "codebeat_play" -> {
                runCatching { MusicSessionBridge.onPlayerOpened() }
                runCatching { dev.brahmkshatriya.echo.EchoBoot.start(context) }
                if (dev.brahmkshatriya.echo.EchoBoot.isReady()) {
                    Intent(context, dev.brahmkshatriya.echo.EchoBoot.mainActivity(context))
                } else {
                    Intent(context, com.codehub.app.music.ui.MusicPlayerActivity::class.java)
                }
            }
            "open_weather" -> Intent(context, NativeWeatherActivity::class.java)
            "open_store" -> Intent(context, NativeStoreActivity::class.java)
            "open_my_apps" -> Intent(context, MainActivity::class.java).putExtra("open_native", "myapps")
            "open_profile" -> Intent(context, MainActivity::class.java).putExtra("open_native", "profile")
            "open_code_su" -> Intent(context, MainActivity::class.java).putExtra("open_native", "codesu")
            "open_downloads" -> Intent(context, DownloadsActivity::class.java)
            "open_privacy" -> Intent(context, CodeHubPrivacyActivity::class.java)
            "open_assistant_settings" -> Intent(context, com.codehub.assistant.CodeAssistantSettingsActivity::class.java)
            "codestream_search" -> Intent(context, com.tensei.ytxtube.MainActivity::class.java)
                .putExtra("codehub_search_query", query)
                .putExtra(Intent.EXTRA_TEXT, query)
            "web_search" -> Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=${Uri.encode(query)}"))
            else -> return AssistantExecutionResult(false, "No existe una acción CodeHub registrada con ese nombre.")
        }
        return open(intent, when (call.name) {
            "codebeat_play" -> "Abrí CodeBeat; no inicié audio hasta que el reproductor lo confirme."
            "open_weather" -> "Abrí el clima de CodeHub."
            "open_store" -> "Abrí CodeHub Store."
            "open_my_apps" -> "Abrí Mis Apps."
            "open_profile" -> "Abrí tu perfil de CodeHub."
            "open_code_su" -> "Abrí CodeSu."
            "open_downloads" -> "Abrí Descargas."
            "open_privacy" -> "Abrí Privacidad y VPN."
            "open_assistant_settings" -> "Abrí los ajustes de Code Assistant."
            "codestream_search" -> if (query.isBlank()) "Abrí CodeStream." else "Abrí CodeStream buscando $query."
            else -> "Abrí la búsqueda web en el navegador."
        })
    }

    private fun open(intent: Intent, success: String): AssistantExecutionResult = try {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (context.packageManager.resolveActivity(intent, 0) == null) AssistantExecutionResult(false, "No hay una pantalla Android compatible.")
        else { context.startActivity(intent); AssistantExecutionResult(true, success) }
    } catch (_: Exception) { AssistantExecutionResult(false, "Android bloqueó la apertura de esta pantalla.") }

    companion object {
        fun install(context: Context) { AssistantGatewayRegistry.gateway = CodeHubAssistantGateway(context.applicationContext) }
        /** Only publishes the application context; it does not initialize AutoKill or start CodeSu. */
        fun prepareCodeSuContext(context: Context) { CodeSuApp.context = context.applicationContext }
    }
}
