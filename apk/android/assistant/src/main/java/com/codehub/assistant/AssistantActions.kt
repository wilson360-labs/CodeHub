package com.codehub.assistant

import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import java.text.Normalizer
import java.util.Locale

internal sealed interface AssistantCommand {
    data class OpenApp(val requestedName: String) : AssistantCommand
    data class Dial(val target: String) : AssistantCommand
    data class PrepareMessage(val target: String, val body: String) : AssistantCommand
    data class SendSms(val target: String, val body: String) : AssistantCommand
    data class SendWhatsApp(val target: String, val body: String) : AssistantCommand
    data class SetTimer(val seconds: Int, val label: String) : AssistantCommand
    data class SetAlarm(val hour: Int, val minute: Int, val label: String) : AssistantCommand
    data class Navigate(val destination: String) : AssistantCommand
    data class CalendarEvent(val title: String) : AssistantCommand
    data object Camera : AssistantCommand
    data object FlashlightSettings : AssistantCommand
    data class SetTorch(val enabled: Boolean) : AssistantCommand
    data object ToggleTorch : AssistantCommand
    data object WifiSettings : AssistantCommand
    data object BluetoothSettings : AssistantCommand
    data class SetWifi(val enabled: Boolean) : AssistantCommand
    data class SetBluetooth(val enabled: Boolean) : AssistantCommand
    data class SetMobileData(val enabled: Boolean) : AssistantCommand
    data class SetAirplaneMode(val enabled: Boolean) : AssistantCommand
    data class SetHotspot(val enabled: Boolean) : AssistantCommand
    data class SetLocation(val enabled: Boolean) : AssistantCommand
    data class SetNfc(val enabled: Boolean) : AssistantCommand
    data object VolumeUp : AssistantCommand
    data object VolumeDown : AssistantCommand
    data class SetVolume(val percent: Int) : AssistantCommand
    data object MuteVolume : AssistantCommand
    data object VibrateMode : AssistantCommand
    data object SoundMode : AssistantCommand
    data class SetBrightness(val percent: Int) : AssistantCommand
    data object BrightnessUp : AssistantCommand
    data object BrightnessDown : AssistantCommand
    data object AutoBrightness : AssistantCommand
    data class SetDarkMode(val enabled: Boolean) : AssistantCommand
    data class SetBatterySaver(val enabled: Boolean) : AssistantCommand
    data object LockScreen : AssistantCommand
    data object Screenshot : AssistantCommand
    data object CleanRam : AssistantCommand
    data class SearchCodeStream(val query: String) : AssistantCommand
    data class UiClick(val target: String) : AssistantCommand
    data class UiSetText(val text: String) : AssistantCommand
    data class UiScroll(val direction: String) : AssistantCommand
    data object UiBack : AssistantCommand
    data object UiHome : AssistantCommand
    data object PlayPause : AssistantCommand
    data object MediaNext : AssistantCommand
    data object MediaPrevious : AssistantCommand
    data object CurrentTime : AssistantCommand
    data object CurrentDate : AssistantCommand
    data object BatteryStatus : AssistantCommand
    data object ScreenHelp : AssistantCommand
    data class OpenEcosystem(val target: String) : AssistantCommand
    data class WebSearch(val query: String) : AssistantCommand
    data object Help : AssistantCommand
    data object Repeat : AssistantCommand
    data object StopListening : AssistantCommand
    data class Unknown(val original: String) : AssistantCommand
}

internal object AssistantCommandParser {
    private val ecosystemPattern = Regex("^(?:abre|abrir|inicia|iniciar|lanza|ejecuta|ve a|ir a|muestra|show|open)\\s+(?:la\\s+|el\\s+|las\\s+|los\\s+)?(codebeat|codestream|code stream|clima|weather|tienda|store|codehub store|mis apps|mis aplicaciones|mi perfil|perfil|codesu|code su|descargas|privacidad|ajustes del asistente|asistente)$", RegexOption.IGNORE_CASE)
    private val openAppPattern = Regex("^(?:abre|abrir|inicia|iniciar|lanza|ejecuta|open|launch)\\s+(?:(?:la|el)\\s+)?(?:(?:app|aplicacion)(?:\\s+de)?\\s+)?(.+)$", RegexOption.IGNORE_CASE)
    private val dialPattern = Regex("^(?:llama|llamar|marca|marcar|telefonea|telefonear)(?:\\s+(?:(?:a|al)\\s+)?(.+))?$", RegexOption.IGNORE_CASE)
    private val smsPattern = Regex("^(?:prepara|escribe|redacta)\\s+(?:un\\s+)?(?:sms|mensaje)\\s+(?:a\\s+)?(.+?)\\s+(?:diciendo|que diga)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val sendSmsPattern = Regex("^(?:envia|manda|mandar|enviar)\\s+(?:un\\s+)?(?:sms|mensaje)\\s+(?:a\\s+)?(.+?)\\s+(?:diciendo|que diga)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val waPattern = Regex("^(?:envia|manda|mandar|enviar)\\s+(?:un\\s+)?(?:whatsapp|wasap|watsap)\\s+(?:a\\s+)?(.+?)\\s+(?:diciendo|que diga)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val timerPattern = Regex("^(?:pon|inicia|crea|programa)?\\s*(?:un\\s+)?temporizador\\s+(?:de\\s+)?(\\d+)\\s*(s|segundos?|m|minutos?|h|horas?)?(?:\\s+(?:para|llamado)\\s+(.+))?$", RegexOption.IGNORE_CASE)
    private val alarmPattern = Regex("^(?:pon|crea|programa)\\s+(?:una\\s+)?alarma\\s+(?:a\\s+)?(\\d{1,2})(?::(\\d{2}))?(?:\\s+(?:para|llamada|llamado)\\s+(.+))?$", RegexOption.IGNORE_CASE)
    private val navigatePattern = Regex("^(?:navega|navegar|ve|ir|llevame)\\s+(?:a\\s+)?(.+)$", RegexOption.IGNORE_CASE)
    private val percentPattern = Regex("^(?:(?:pon|ajusta|establece|sube|baja)\\s+)?(?:el\\s+)?(volumen|brillo)\\s+(?:a\\s+|al\\s+)?(\\d{1,3})\\s*%?$", RegexOption.IGNORE_CASE)
    private val streamSearchPattern = Regex("^(?:busca|buscar)\\s+(.+?)\\s+(?:en\\s+)?(?:codestream|code stream)$", RegexOption.IGNORE_CASE)
    private val webSearchPattern = Regex("^(?:busca|buscar)\\s+(.+?)\\s+(?:en\\s+(?:la\\s+)?web|en\\s+google|en\\s+internet)$", RegexOption.IGNORE_CASE)
    private val webSearchPrefixPattern = Regex("^(?:busca|buscar)\\s+en\\s+(?:la\\s+)?web\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val clickPattern = Regex("^(?:toca|pulsa|presiona|haz clic en)\\s+(?:el\\s+)?(?:boton\\s+)?(.+)$", RegexOption.IGNORE_CASE)
    private val textEntryPattern = Regex("^(?:escribe|introduce|ingresa)\\s+(.+)$", RegexOption.IGNORE_CASE)

    fun routineSteps(text: String): List<String> = text.split(Regex("[;\\n]+|\\s+y\\s+(?:luego|después|despues)\\s+", RegexOption.IGNORE_CASE))
        .map { it.trim() }.filter { it.isNotBlank() }

    fun normalize(raw: String): String {
        val noAccents = Normalizer.normalize(raw, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        return noAccents.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9%:\\s]"), " ")
            .replace(Regex("^(?:(?:por favor|porfa|oye|hey|ok|okay|puedes|podrias|quiero que|hazme el favor de|porfis)\\s+)+"), "")
            .replace(Regex("\\s+por favor$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('.', '!', '?')
    }

    private fun ecosystemTool(name: String): String = when (name.lowercase(Locale.ROOT).trim()) {
        "codebeat" -> "codebeat_play"
        "codestream", "code stream" -> "codestream_search"
        "clima", "weather" -> "open_weather"
        "tienda", "store", "codehub store" -> "open_store"
        "mis apps", "mis aplicaciones" -> "open_my_apps"
        "mi perfil", "perfil" -> "open_profile"
        "codesu", "code su" -> "open_code_su"
        "descargas" -> "open_downloads"
        "privacidad" -> "open_privacy"
        "ajustes del asistente", "asistente" -> "open_assistant_settings"
        else -> "open_app"
    }

    private fun hasAny(t: String, vararg keys: String): Boolean = keys.any { t.contains(it) }
    private fun isOn(t: String): Boolean = !isOff(t) && hasAny(t, "enciende", "encender", "prende", "prender", "activa", "activar", "habilita", "habilitar", "pon ", "poner ", "conecta", "conectar")
    private fun isOff(t: String): Boolean = hasAny(t, "apaga", "apagar", "desactiva", "desactivar", "deshabilita", "deshabilitar", "quita", "quitar", "desconecta", "desconectar")
    private fun toggle(t: String): Boolean = hasAny(t, "alterna", "alternar", "cambia", "cambiar", "toggle")

    fun parse(text: String): AssistantCommand {
        val clean = normalize(text)
        if (clean.isBlank()) return AssistantCommand.Unknown(text)
        if (clean in setOf("gracias", "listo", "cerrar", "eso es todo", "nada mas", "salir")) return AssistantCommand.StopListening
        if (clean in setOf("que puedes hacer", "que sabes hacer", "ayuda", "comandos")) return AssistantCommand.Help
        if (clean in setOf("repite", "repitelo", "di eso otra vez")) return AssistantCommand.Repeat

        ecosystemPattern.matchEntire(clean)?.let { return AssistantCommand.OpenEcosystem(ecosystemTool(it.groupValues[1])) }
        // Conserva mayúsculas, tildes y puntuación en los datos dictados.
        val original = text.trim()
        fun matchPayload(pattern: Regex): MatchResult? =
            if (pattern.matches(clean)) pattern.matchEntire(original) ?: pattern.matchEntire(clean) else null
        matchPayload(waPattern)?.let { return AssistantCommand.SendWhatsApp(it.groupValues[1].trim(), it.groupValues[2].trim()) }
        matchPayload(smsPattern)?.let { return AssistantCommand.PrepareMessage(it.groupValues[1].trim(), it.groupValues[2].trim()) }
        matchPayload(sendSmsPattern)?.let { return AssistantCommand.SendSms(it.groupValues[1].trim(), it.groupValues[2].trim()) }
        matchPayload(dialPattern)?.let { val t = it.groupValues[1].trim(); if (t.isNotBlank()) return AssistantCommand.Dial(t) }
        matchPayload(openAppPattern)?.let { return AssistantCommand.OpenApp(it.groupValues[1].trim()) }
        timerPattern.matchEntire(clean)?.let {
            val value = it.groupValues[1].toLongOrNull()?.coerceAtMost(86400L) ?: 0L
            val unit = it.groupValues[2].lowercase(Locale.ROOT)
            val multiplier = when { unit.startsWith("h") -> 3600L; unit.startsWith("m") -> 60L; else -> 1L }
            return AssistantCommand.SetTimer((value * multiplier).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), it.groupValues[3].ifBlank { "Code Assistant" })
        }
        alarmPattern.matchEntire(clean)?.let {
            val hour = it.groupValues[1].toIntOrNull() ?: -1
            val minute = it.groupValues[2].ifBlank { "0" }.toIntOrNull() ?: -1
            if (hour in 0..23 && minute in 0..59) return AssistantCommand.SetAlarm(hour, minute, it.groupValues[3].ifBlank { "Code Assistant" })
        }
        navigatePattern.matchEntire(clean)?.let { return AssistantCommand.Navigate(it.groupValues[1].trim()) }
        percentPattern.matchEntire(clean)?.let {
            val value = it.groupValues[2].toIntOrNull() ?: -1
            if (value in 0..100) return if (it.groupValues[1] == "brillo") AssistantCommand.SetBrightness(value) else AssistantCommand.SetVolume(value)
        }
        streamSearchPattern.matchEntire(clean)?.let { return AssistantCommand.SearchCodeStream(it.groupValues[1].trim()) }
        webSearchPattern.matchEntire(clean)?.let { return AssistantCommand.WebSearch(it.groupValues[1].trim()) }
        webSearchPrefixPattern.matchEntire(clean)?.let { return AssistantCommand.WebSearch(it.groupValues[1].trim()) }
        clickPattern.matchEntire(clean)?.let { return AssistantCommand.UiClick(it.groupValues[1].trim()) }
        matchPayload(textEntryPattern)?.let {
            val payload = it.groupValues[1].trim()
            if (payload.isNotBlank()) return AssistantCommand.UiSetText(payload)
        }

        val t = clean
        return when {
            hasAny(t, "que hora es", "hora actual", "dime la hora") -> AssistantCommand.CurrentTime
            hasAny(t, "que dia es", "fecha actual", "que fecha es", "dime la fecha") -> AssistantCommand.CurrentDate
            hasAny(t, "limpia ram", "limpiar ram", "libera ram", "liberar memoria", "cerrar apps", "cierra apps") -> AssistantCommand.CleanRam
            hasAny(t, "captura de pantalla", "screenshot", "tomar captura", "haz una captura") -> AssistantCommand.Screenshot
            hasAny(t, "bloquea pantalla", "bloquear pantalla", "bloquea el telefono", "bloquear telefono") -> AssistantCommand.LockScreen
            hasAny(t, "ahorro de bateria") && isOn(t) -> AssistantCommand.SetBatterySaver(true)
            hasAny(t, "ahorro de bateria") && isOff(t) -> AssistantCommand.SetBatterySaver(false)
            hasAny(t, "bateria", "porcentaje de bateria", "temperatura de bateria") -> AssistantCommand.BatteryStatus
            hasAny(t, "modo oscuro", "tema oscuro") && isOn(t) -> AssistantCommand.SetDarkMode(true)
            hasAny(t, "modo oscuro", "tema oscuro") && isOff(t) -> AssistantCommand.SetDarkMode(false)
            hasAny(t, "brillo automatico") -> AssistantCommand.AutoBrightness
            hasAny(t, "sube el brillo", "subir brillo", "aumenta brillo") -> AssistantCommand.BrightnessUp
            hasAny(t, "baja el brillo", "bajar brillo", "disminuye brillo") -> AssistantCommand.BrightnessDown

            hasAny(t, "linterna", "flashlight", "lampara") && toggle(t) -> AssistantCommand.ToggleTorch
            hasAny(t, "linterna", "flashlight", "lampara") && isOn(t) -> AssistantCommand.SetTorch(true)
            hasAny(t, "linterna", "flashlight", "lampara") && isOff(t) -> AssistantCommand.SetTorch(false)
            hasAny(t, "linterna", "flashlight") -> AssistantCommand.FlashlightSettings

            hasAny(t, "wifi", "wi fi") && isOn(t) -> AssistantCommand.SetWifi(true)
            hasAny(t, "wifi", "wi fi") && isOff(t) -> AssistantCommand.SetWifi(false)
            hasAny(t, "wifi", "wi fi") -> AssistantCommand.WifiSettings

            hasAny(t, "bluetooth") && isOn(t) -> AssistantCommand.SetBluetooth(true)
            hasAny(t, "bluetooth") && isOff(t) -> AssistantCommand.SetBluetooth(false)
            hasAny(t, "bluetooth") -> AssistantCommand.BluetoothSettings

            hasAny(t, "datos moviles", "datos mobiles", "mobile data") && isOn(t) -> AssistantCommand.SetMobileData(true)
            hasAny(t, "datos moviles", "datos mobiles", "mobile data") && isOff(t) -> AssistantCommand.SetMobileData(false)

            hasAny(t, "modo avion") && isOn(t) -> AssistantCommand.SetAirplaneMode(true)
            hasAny(t, "modo avion") && isOff(t) -> AssistantCommand.SetAirplaneMode(false)

            hasAny(t, "hotspot", "punto de acceso", "anclaje") && isOn(t) -> AssistantCommand.SetHotspot(true)
            hasAny(t, "hotspot", "punto de acceso", "anclaje") && isOff(t) -> AssistantCommand.SetHotspot(false)

            hasAny(t, "ubicacion", "gps", "localizacion") && isOn(t) -> AssistantCommand.SetLocation(true)
            hasAny(t, "ubicacion", "gps", "localizacion") && isOff(t) -> AssistantCommand.SetLocation(false)

            hasAny(t, "nfc") && isOn(t) -> AssistantCommand.SetNfc(true)
            hasAny(t, "nfc") && isOff(t) -> AssistantCommand.SetNfc(false)

            hasAny(t, "silencio", "mute", "silencia") -> AssistantCommand.MuteVolume
            hasAny(t, "vibracion", "vibrar") && !hasAny(t, "sonido") -> AssistantCommand.VibrateMode
            hasAny(t, "sonido", "timbre") && isOn(t) -> AssistantCommand.SoundMode
            hasAny(t, "sube el volumen", "subir volumen", "aumenta el volumen", "volumen arriba") -> AssistantCommand.VolumeUp
            hasAny(t, "baja el volumen", "bajar volumen", "disminuye el volumen", "volumen abajo") -> AssistantCommand.VolumeDown

            t == "pausa" || t == "reanuda" || hasAny(t, "reproduce", "pausa la musica", "play pause") -> AssistantCommand.PlayPause
            hasAny(t, "siguiente cancion", "siguiente pista", "salta la cancion", "siguiente") && !hasAny(t, "pagina") -> AssistantCommand.MediaNext
            hasAny(t, "cancion anterior", "pista anterior", "anterior") -> AssistantCommand.MediaPrevious

            hasAny(t, "camara", "camera") -> AssistantCommand.Camera
            t == "desplaza hacia abajo" || t == "scroll abajo" -> AssistantCommand.UiScroll("down")
            t == "desplaza hacia arriba" || t == "scroll arriba" -> AssistantCommand.UiScroll("up")
            t == "regresa" || t == "vuelve atras" || t == "volver atras" || t == "atras" -> AssistantCommand.UiBack
            t == "ve al inicio" || t == "ir al inicio" || t == "inicio" || t == "home" -> AssistantCommand.UiHome
            t.startsWith("resume la pantalla") || t.startsWith("resume lo que veo") || t.startsWith("explica la pantalla") || t.startsWith("traduce la pantalla") || t.startsWith("traduce esto") || t.startsWith("que estoy viendo") -> AssistantCommand.ScreenHelp
            t.startsWith("crea evento ") || t.startsWith("anade evento ") -> AssistantCommand.CalendarEvent(clean.substringAfter(' ', "").substringAfter(' ', ""))
            else -> AssistantCommand.Unknown(text.trim())
        }
    }
}

internal object AssistantIntentFactory {
    fun dial(target: String) = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(target)}"))
    fun message(target: String, body: String) = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(target)}")).putExtra("sms_body", body)
    fun whatsapp(target: String, body: String): Intent {
        val digits = target.filter { it.isDigit() || it == '+' }.replace("+", "")
        val uri = if (digits.isNotBlank()) Uri.parse("https://wa.me/$digits?text=${Uri.encode(body)}") else Uri.parse("https://wa.me/?text=${Uri.encode(body)}")
        return Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp")
    }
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
    fun wifiSettings() = Intent(Settings.Panel.ACTION_WIFI)
    fun bluetoothSettings() = Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
    fun mobileDataSettings() = Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
    fun nfcSettings() = Intent(Settings.Panel.ACTION_NFC)
    fun locationSettings() = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
    fun hotspotSettings() = Intent("android.settings.TETHER_SETTINGS")
    fun airplaneSettings() = Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
    fun displaySettings() = Intent(Settings.ACTION_DISPLAY_SETTINGS)
    fun batterySaverSettings() = Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
    fun darkModeSettings() = Intent(Settings.ACTION_DISPLAY_SETTINGS)
}
