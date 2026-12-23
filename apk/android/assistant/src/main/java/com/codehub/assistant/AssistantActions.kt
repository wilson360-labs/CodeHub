package com.codehub.assistant

import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings

internal sealed interface AssistantCommand {
    data class OpenApp(val requestedName: String) : AssistantCommand
    data class Dial(val target: String) : AssistantCommand
    data class PrepareMessage(val target: String, val body: String) : AssistantCommand
    data class SendSms(val target: String, val body: String) : AssistantCommand
    data class SetTimer(val seconds: Int, val label: String) : AssistantCommand
    data class SetAlarm(val hour: Int, val minute: Int, val label: String) : AssistantCommand
    data class Navigate(val destination: String) : AssistantCommand
    data class CalendarEvent(val title: String) : AssistantCommand
    data object Camera : AssistantCommand
    data object FlashlightSettings : AssistantCommand
    data class SetTorch(val enabled: Boolean) : AssistantCommand
    data object WifiSettings : AssistantCommand
    data object BluetoothSettings : AssistantCommand
    data object VolumeUp : AssistantCommand
    data object VolumeDown : AssistantCommand
    data class SetVolume(val percent: Int) : AssistantCommand
    data class SetBrightness(val percent: Int) : AssistantCommand
    data class SearchCodeStream(val query: String) : AssistantCommand
    data class UiClick(val target: String) : AssistantCommand
    data class UiSetText(val text: String) : AssistantCommand
    data class UiScroll(val direction: String) : AssistantCommand
    data object UiBack : AssistantCommand
    data object UiHome : AssistantCommand
    data object PlayPause : AssistantCommand
    data object MediaNext : AssistantCommand
    data object MediaPrevious : AssistantCommand
    data object ScreenHelp : AssistantCommand
    data class Unknown(val original: String) : AssistantCommand
}

internal object AssistantCommandParser {
    private val openAppPattern = Regex("^(?:por favor\\s+)?(?:abre|abrir|inicia|iniciar|lanza|ejecuta|open|launch)\\s+(?:(?:la|el)\\s+)?(?:(?:app|aplicación|aplicacion)(?:\\s+de)?\\s+)?(.+)$", RegexOption.IGNORE_CASE)
    private val dialPattern = Regex("^(?:por favor\\s+)?(?:llama|llamar|marca|marcar|telefonea|telefonear)(?:\\s+(?:(?:a|al)\\s+)?(.+))?$", RegexOption.IGNORE_CASE)
    private val smsPattern = Regex("^(?:prepara|escribe|redacta)\\s+(?:un\\s+)?(?:sms|mensaje)\\s+(?:a\\s+)?(.+?)\\s+(?:diciendo|que diga)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val sendSmsPattern = Regex("^(?:envía|envia|manda)\\s+(?:un\\s+)?(?:sms|mensaje)\\s+(?:a\\s+)?(.+?)\\s+(?:diciendo|que diga)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val timerPattern = Regex("^(?:pon|inicia|crea|programa)?\\s*(?:un\\s+)?temporizador\\s+(?:de\\s+)?(\\d+)\\s*(s|segundos?|m|minutos?|h|horas?)?(?:\\s+(?:para|llamado)\\s+(.+))?$", RegexOption.IGNORE_CASE)
    private val alarmPattern = Regex("^(?:pon|crea|programa)\\s+(?:una\\s+)?alarma\\s+(?:a\\s+)?(\\d{1,2})(?::(\\d{2}))?(?:\\s+(?:para|llamada|llamado)\\s+(.+))?$", RegexOption.IGNORE_CASE)
    private val navigatePattern = Regex("^(?:navega|navegar|ve|ir)\\s+(?:a\\s+)?(.+)$", RegexOption.IGNORE_CASE)
    private val percentPattern = Regex("^(?:pon|ajusta|establece|sube|baja)?\\s*(?:el\\s+)?(volumen|brillo)\\s+(?:a\\s+)?(\\d{1,3})\\s*%?$", RegexOption.IGNORE_CASE)
    private val streamSearchPattern = Regex("^(?:busca|buscar)\\s+(.+?)\\s+(?:en\\s+)?(?:codestream|code stream)$", RegexOption.IGNORE_CASE)
    private val clickPattern = Regex("^(?:toca|pulsa|presiona|haz clic en)\\s+(?:el\\s+)?(?:botón\\s+)?(.+)$", RegexOption.IGNORE_CASE)
    private val textEntryPattern = Regex("^(?:escribe|introduce|ingresa)\\s+(.+)$", RegexOption.IGNORE_CASE)

    fun routineSteps(text: String): List<String> = text.split(Regex("[;\\n]+"))
        .map { it.trim() }.filter { it.isNotBlank() }.take(12)

    fun parse(text: String): AssistantCommand {
        val clean = text.trim().trimEnd('.', '!', '?')
            .replace(Regex("^(?:(?:oye\\s+)?codehub\\s*,?\\s*|oye\\s+|por favor\\s+|puedes\\s+|podrías\\s+)+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
        smsPattern.matchEntire(clean)?.let { return AssistantCommand.PrepareMessage(it.groupValues[1], it.groupValues[2]) }
        sendSmsPattern.matchEntire(clean)?.let { return AssistantCommand.SendSms(it.groupValues[1], it.groupValues[2]) }
        dialPattern.matchEntire(clean)?.let { return AssistantCommand.Dial(it.groupValues[1].trim().trim('"', '\'')) }
        openAppPattern.matchEntire(clean)?.let { return AssistantCommand.OpenApp(it.groupValues[1].trim().trim('"', '\'')) }
        timerPattern.matchEntire(clean)?.let {
            val value = it.groupValues[1].toLongOrNull()?.coerceAtMost(86400L) ?: 0L
            val unit = it.groupValues[2].lowercase()
            val multiplier = when { unit.startsWith("h") -> 3600L; unit.startsWith("m") -> 60L; else -> 1L }
            return AssistantCommand.SetTimer((value * multiplier).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), it.groupValues[3].ifBlank { "Code Assistant" })
        }
        alarmPattern.matchEntire(clean)?.let {
            val hour = it.groupValues[1].toIntOrNull() ?: -1
            val minute = it.groupValues[2].ifBlank { "0" }.toIntOrNull() ?: -1
            if (hour in 0..23 && minute in 0..59) return AssistantCommand.SetAlarm(hour, minute, it.groupValues[3].ifBlank { "Code Assistant" })
        }
        navigatePattern.matchEntire(clean)?.let { return AssistantCommand.Navigate(it.groupValues[1]) }
        percentPattern.matchEntire(clean)?.let {
            val value = it.groupValues[2].toIntOrNull() ?: -1
            if (value in 0..100) return if (it.groupValues[1].equals("brillo", true)) AssistantCommand.SetBrightness(value) else AssistantCommand.SetVolume(value)
        }
        streamSearchPattern.matchEntire(clean)?.let { return AssistantCommand.SearchCodeStream(it.groupValues[1].trim()) }
        clickPattern.matchEntire(clean)?.let { return AssistantCommand.UiClick(it.groupValues[1].trim().trim('"', '\'')) }
        textEntryPattern.matchEntire(clean)?.let { return AssistantCommand.UiSetText(it.groupValues[1].trim().trim('"', '\'')) }
        val lower = clean.lowercase()
        return when {
            lower.contains("enciende la linterna") || lower.contains("prende la linterna") || lower.contains("activa la linterna") -> AssistantCommand.SetTorch(true)
            lower.contains("apaga la linterna") || lower.contains("desactiva la linterna") -> AssistantCommand.SetTorch(false)
            lower.contains("cámara") || lower.contains("camara") || lower == "camera" -> AssistantCommand.Camera
            lower.contains("linterna") || lower.contains("flashlight") -> AssistantCommand.FlashlightSettings
            lower.contains("wifi") || lower.contains("wi-fi") -> AssistantCommand.WifiSettings
            lower.contains("bluetooth") -> AssistantCommand.BluetoothSettings
            lower == "desplaza hacia abajo" || lower == "scroll abajo" -> AssistantCommand.UiScroll("down")
            lower == "desplaza hacia arriba" || lower == "scroll arriba" -> AssistantCommand.UiScroll("up")
            lower == "regresa" || lower == "vuelve atrás" || lower == "volver atrás" -> AssistantCommand.UiBack
            lower == "ve al inicio" || lower == "ir al inicio" || lower == "inicio" -> AssistantCommand.UiHome
            lower.contains("sube el volumen") || lower.contains("sube volumen") || lower.contains("aumenta el volumen") || lower == "volumen arriba" -> AssistantCommand.VolumeUp
            lower.contains("baja el volumen") || lower.contains("baja volumen") || lower.contains("disminuye el volumen") || lower == "volumen abajo" -> AssistantCommand.VolumeDown
            lower == "pausa" || lower == "reanuda" || lower.contains("reproduce") || lower.contains("pausa la música") -> AssistantCommand.PlayPause
            lower.contains("siguiente canción") || lower.contains("siguiente pista") || lower.contains("salta la canción") || lower == "siguiente" -> AssistantCommand.MediaNext
            lower.contains("canción anterior") || lower.contains("pista anterior") || lower == "anterior" -> AssistantCommand.MediaPrevious
            lower.startsWith("resume la pantalla") || lower.startsWith("resume lo que veo") || lower.startsWith("resume lo que estoy viendo") ||
                lower.startsWith("explica la pantalla") || lower.startsWith("traduce la pantalla") || lower.startsWith("traduce esto") ||
                lower.startsWith("extrae el número") || lower.startsWith("extrae el numero") || lower.startsWith("busca el teléfono") || lower.startsWith("busca el telefono") ||
                lower.startsWith("qué estoy viendo") || lower.startsWith("que estoy viendo") -> AssistantCommand.ScreenHelp
            lower.startsWith("crea evento ") || lower.startsWith("añade evento ") -> AssistantCommand.CalendarEvent(clean.substringAfter(' ' , "").substringAfter(' ', ""))
            else -> AssistantCommand.Unknown(clean)
        }
    }
}

internal object AssistantIntentFactory {
    fun dial(target: String) = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(target)}"))
    fun message(target: String, body: String) = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(target)}")).putExtra("sms_body", body)
    fun timer(seconds: Int, label: String) = Intent(AlarmClock.ACTION_SET_TIMER)
        .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
        .putExtra(AlarmClock.EXTRA_MESSAGE, label)
        .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
    fun alarm(hour: Int, minute: Int, label: String) = Intent(AlarmClock.ACTION_SET_ALARM)
        .putExtra(AlarmClock.EXTRA_HOUR, hour)
        .putExtra(AlarmClock.EXTRA_MINUTES, minute)
        .putExtra(AlarmClock.EXTRA_MESSAGE, label)
        .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
    fun navigate(destination: String): Intent {
        val query = Uri.encode(destination)
        return Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$query")).addCategory(Intent.CATEGORY_DEFAULT)
    }
    fun calendar(title: String) = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.Events.TITLE, title)
    fun camera() = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
    fun wifiSettings() = Intent(Settings.ACTION_WIFI_SETTINGS)
    fun bluetoothSettings() = Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
}
