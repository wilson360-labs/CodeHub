package com.codehub.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** ACTION_ASSIST fallback used by Android variants that route assist through an activity. */
class CodeAssistantAssistActivity : ComponentActivity() {
    private val phase = androidx.compose.runtime.mutableStateOf(AssistantPhase.READY)
    private val transcript = androidx.compose.runtime.mutableStateOf("")
    private val message = androidx.compose.runtime.mutableStateOf("")
    private val micLevel = androidx.compose.runtime.mutableFloatStateOf(0f)
    private val voiceSetupAvailable = androidx.compose.runtime.mutableStateOf(false)
    private var speechInput: AssistantSpeechInput? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var remoteRecognitionAllowed = false
    private var forceRemoteRecognition = false
    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listen() else {
            phase.value = AssistantPhase.ERROR
            message.value = "Sin permiso de micrófono. Puedes escribir la orden."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val selectedText = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
        if (selectedText.isNotBlank()) {
            message.value = "Texto seleccionado recibido en memoria. No lo guardé ni lo usé como una orden; escribe qué quieres que haga con él."
            transcript.value = ""
        }
        window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        window.setGravity(Gravity.BOTTOM)
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.attributes = window.attributes.apply { dimAmount = .38f }
        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) tts?.language = Locale.getDefault()
        }
        setContent {
            CodeAssistantTheme {
                AssistantPanel(
                    phase = phase.value,
                    inputLevel = micLevel.floatValue,
                    showVoiceSetupAction = voiceSetupAvailable.value,
                    onPrepareOfflineVoice = { startActivity(Intent(this, CodeAssistantSettingsActivity::class.java).putExtra(CodeAssistantSettingsActivity.EXTRA_PREPARE_OFFLINE_VOICE, true)) },
                    transcript = transcript.value,
                    message = message.value,
                    onTranscriptChange = { transcript.value = it },
                    onListen = {
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen()
                        else permissionRequest.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onRun = ::execute,
                    onSpeak = {
                        if (ttsReady && message.value.isNotBlank()) tts?.speak(message.value, TextToSpeech.QUEUE_FLUSH, null, "code-assistant-fallback")
                    },
                )
            }
        }
        val autoStart = intent.getBooleanExtra(EXTRA_AUTO_START_HANDS_FREE, false) ||
            intent.action == Intent.ACTION_ASSIST ||
            intent.action == Intent.ACTION_VOICE_COMMAND
        if (autoStart) {
            window.decorView.post {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen()
                else permissionRequest.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    override fun onDestroy() {
        speechInput?.stop()
        speechInput = null
        tts?.stop()
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    private fun listen() {
        if (phase.value == AssistantPhase.LISTENING) {
            speechInput?.stop()
            speechInput = null
            phase.value = AssistantPhase.READY
            message.value = "Escucha detenida. Puedes revisar o editar la orden."
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            phase.value = AssistantPhase.ERROR
            message.value = "No hay reconocimiento de voz disponible."
            return
        }
        val localAvailable = android.os.Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
        val useOnDevice = localAvailable && !forceRemoteRecognition
        if (!useOnDevice && !remoteRecognitionAllowed) {
            remoteRecognitionAllowed = true
            if (!forceRemoteRecognition) {
                phase.value = AssistantPhase.CONFIRMING
                message.value = "El reconocimiento local no está disponible. Toca Permitir y hablar para usar el proveedor de voz de Android."
                voiceSetupAvailable.value = true
                return
            }
        }
        forceRemoteRecognition = false
        voiceSetupAvailable.value = false
        phase.value = AssistantPhase.LISTENING
        message.value = if (useOnDevice) "Te escucho. La voz se procesa en este teléfono." else "Te escucho con el proveedor de voz de Android."
        speechInput = AssistantSpeechInput(this, object : AssistantSpeechInput.Listener {
            override fun onReady() { phase.value = AssistantPhase.LISTENING }
            override fun onLevel(level: Float) { micLevel.floatValue = level }
            override fun onPartial(text: String) { transcript.value = text }
            override fun onLanguageRetry(language: String) { message.value = "Reintentando dictado en $language…" }
            override fun onResult(text: String) {
                speechInput = null
                micLevel.floatValue = 0f
                transcript.value = text
                if (text.isBlank()) {
                    phase.value = AssistantPhase.ERROR
                    message.value = "No recibí una orden clara. Intenta hablar después del tono o escribe la tarea."
                } else execute()
            }
            override fun onError(code: Int, explanation: String) {
                speechInput = null
                micLevel.floatValue = 0f
                if ((code == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || code == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || code == SpeechRecognizer.ERROR_CLIENT) && useOnDevice) {
                    forceRemoteRecognition = true
                    remoteRecognitionAllowed = false
                    phase.value = AssistantPhase.CONFIRMING
                    message.value = "El dictado local no tuvo paquete compatible. Toca Permitir y hablar para probar el proveedor de Android. $explanation"
                    voiceSetupAvailable.value = true
                } else {
                    phase.value = AssistantPhase.ERROR
                    message.value = explanation
                    voiceSetupAvailable.value = code == SpeechRecognizer.ERROR_SERVER_DISCONNECTED || code == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                }
            }
        }).also { it.start(useOnDevice) }
    }

    private fun execute() {
        val raw = transcript.value.trim()
        if (raw.isBlank()) return
        when (val command = AssistantCommandParser.parse(raw)) {
            AssistantCommand.StopListening -> { phase.value = AssistantPhase.READY; message.value = "Listo."; speak(message.value) }
            is AssistantCommand.Unknown -> {
                phase.value = AssistantPhase.ERROR
                message.value = "No encontré una acción local segura para \"${command.original}\". Prueba abrir app, linterna, Wi-Fi/Bluetooth/datos, volumen/brillo, música, hora/fecha/batería o llamada/SMS."
            }
            is AssistantCommand.OpenApp -> openApp(command.requestedName)
            is AssistantCommand.Dial -> {
                phase.value = AssistantPhase.CONFIRMING
                message.value = "Abre el marcador para ${command.target}. La app Teléfono pedirá confirmar la llamada."
                runCatching { startActivity(AssistantIntentFactory.dial(command.target)) }
                    .onFailure { phase.value = AssistantPhase.ERROR; message.value = "No pude abrir el marcador." }
            }
            is AssistantCommand.PrepareMessage -> runExternal(Intent(this, CodeAssistantMessageActivity::class.java)
                .putExtra(CodeAssistantMessageActivity.EXTRA_TARGET, command.target)
                .putExtra(CodeAssistantMessageActivity.EXTRA_BODY, command.body), "Revisa y envía el mensaje desde tu app.")
            is AssistantCommand.SendSms -> runExternal(Intent(this, CodeAssistantMessageActivity::class.java)
                .putExtra(CodeAssistantMessageActivity.EXTRA_TARGET, command.target)
                .putExtra(CodeAssistantMessageActivity.EXTRA_BODY, command.body), "Para enviar, revisa el destinatario y confirma en Mensajes.")
            is AssistantCommand.SendWhatsApp -> runExternal(AssistantIntentFactory.whatsapp(command.target, command.body), "Abriendo WhatsApp con el mensaje listo.")
            is AssistantCommand.SetTimer -> runExternal(AssistantIntentFactory.timer(command.seconds, command.label), "Confirma el temporizador en Reloj.")
            is AssistantCommand.SetAlarm -> runExternal(AssistantIntentFactory.alarm(command.hour, command.minute, command.label), "Confirma la alarma en Reloj.")
            is AssistantCommand.Navigate -> runExternal(AssistantIntentFactory.navigate(command.destination), "Revisa el destino en la app de mapas.")
            is AssistantCommand.CalendarEvent -> runExternal(AssistantIntentFactory.calendar(command.title), "Revisa y guarda el evento en Calendario.")
            AssistantCommand.Camera -> runExternal(AssistantIntentFactory.camera(), "Abrí la cámara.")
            AssistantCommand.WifiSettings -> runExternal(AssistantIntentFactory.wifiSettings(), "Abriendo panel de Wi-Fi.")
            AssistantCommand.BluetoothSettings -> runExternal(AssistantIntentFactory.bluetoothSettings(), "Abriendo panel de conectividad.")
            AssistantCommand.FlashlightSettings -> runExternal(Intent(this, CodeAssistantTorchActivity::class.java), "Abriendo control de linterna.")
            is AssistantCommand.SetTorch -> applyTorch(command.enabled)
            AssistantCommand.ToggleTorch -> { val r = AssistantTorchController.toggle(this); phase.value = if (r.success) AssistantPhase.READY else AssistantPhase.ERROR; message.value = r.message; speak(r.message) }
            is AssistantCommand.SetWifi, is AssistantCommand.SetBluetooth, is AssistantCommand.SetMobileData, is AssistantCommand.SetAirplaneMode, is AssistantCommand.SetHotspot, is AssistantCommand.SetLocation, is AssistantCommand.SetNfc,
            is AssistantCommand.SetBrightness, AssistantCommand.BrightnessUp, AssistantCommand.BrightnessDown, AssistantCommand.AutoBrightness,
            is AssistantCommand.SetDarkMode, is AssistantCommand.SetBatterySaver, AssistantCommand.LockScreen, AssistantCommand.Screenshot, AssistantCommand.CleanRam,
            is AssistantCommand.SetVolume, AssistantCommand.MuteVolume, AssistantCommand.VibrateMode, AssistantCommand.SoundMode -> executeTool(command)
            AssistantCommand.VolumeUp, AssistantCommand.VolumeDown -> adjustVolume(command == AssistantCommand.VolumeUp)
            AssistantCommand.PlayPause, AssistantCommand.MediaNext, AssistantCommand.MediaPrevious -> executeTool(command)
            is AssistantCommand.SearchCodeStream -> runExternal(Intent().setClassName(this, "com.tensei.ytxtube.MainActivity").putExtra(Intent.EXTRA_TEXT, command.query), "Abrí CodeStream.")
            is AssistantCommand.UiClick, is AssistantCommand.UiSetText, is AssistantCommand.UiScroll, AssistantCommand.UiBack, AssistantCommand.UiHome -> { phase.value = AssistantPhase.ERROR; message.value = "La automatización de pantalla se ejecuta desde la sesión de VoiceInteraction." }
            AssistantCommand.CurrentTime, AssistantCommand.CurrentDate, AssistantCommand.BatteryStatus -> showLocalInfo(command)
            AssistantCommand.ScreenHelp -> { phase.value = AssistantPhase.ERROR; message.value = "Para leer la pantalla, invoca Code Assistant desde el gesto de asistente con contexto de pantalla permitido." }
        }
    }

    private fun executeTool(command: AssistantCommand) {
        when (command) {
            is AssistantCommand.SetWifi -> openPanel("open_wifi_panel", AssistantIntentFactory.wifiSettings(), "Wi-Fi")
            is AssistantCommand.SetBluetooth -> openPanel("open_bluetooth_panel", AssistantIntentFactory.bluetoothSettings(), "Bluetooth")
            is AssistantCommand.SetMobileData -> runExternal(AssistantIntentFactory.mobileDataSettings(), "Abriendo datos móviles.")
            is AssistantCommand.SetAirplaneMode -> runExternal(AssistantIntentFactory.airplaneSettings(), "Abriendo modo avión.")
            is AssistantCommand.SetHotspot -> runExternal(AssistantIntentFactory.hotspotSettings(), "Abriendo hotspot.")
            is AssistantCommand.SetLocation -> runExternal(AssistantIntentFactory.locationSettings(), "Abriendo ubicación.")
            is AssistantCommand.SetNfc -> runExternal(AssistantIntentFactory.nfcSettings(), "Abriendo NFC.")
            is AssistantCommand.SetVolume -> { val audio=getSystemService(android.media.AudioManager::class.java); val max=audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC); val level=(max*command.percent/100f).toInt().coerceIn(0,max); audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC,level,0); phase.value=AssistantPhase.READY; message.value="Volumen " + command.percent + "%."; speak(message.value) }
            AssistantCommand.MuteVolume -> { val audio=getSystemService(android.media.AudioManager::class.java); audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_MUTE,0); phase.value=AssistantPhase.READY; message.value="Volumen silenciado."; speak(message.value) }
            AssistantCommand.VibrateMode -> { val audio=getSystemService(android.media.AudioManager::class.java); audio.ringerMode=android.media.AudioManager.RINGER_MODE_VIBRATE; phase.value=AssistantPhase.READY; message.value="Modo vibración."; speak(message.value) }
            AssistantCommand.SoundMode -> { val audio=getSystemService(android.media.AudioManager::class.java); audio.ringerMode=android.media.AudioManager.RINGER_MODE_NORMAL; phase.value=AssistantPhase.READY; message.value="Modo sonido."; speak(message.value) }
            is AssistantCommand.SetBrightness -> { val v=(command.percent*255/100).coerceIn(0,255); runCatching { android.provider.Settings.System.putInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL); android.provider.Settings.System.putInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, v) }.onSuccess { phase.value=AssistantPhase.READY; message.value="Brillo " + command.percent + "%."; speak(message.value) }.onFailure { runExternal(AssistantIntentFactory.displaySettings(),"Abriendo ajustes de brillo.") } }
            AssistantCommand.BrightnessUp -> adjustBrightness(+25)
            AssistantCommand.BrightnessDown -> adjustBrightness(-25)
            AssistantCommand.AutoBrightness -> runCatching { android.provider.Settings.System.putInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC); phase.value=AssistantPhase.READY; message.value="Brillo automático activado."; speak(message.value) }.onFailure { runExternal(AssistantIntentFactory.displaySettings(),"Abriendo pantalla.") }
            is AssistantCommand.SetDarkMode -> runExternal(AssistantIntentFactory.darkModeSettings(), if (command.enabled) "Abriendo ajustes para modo oscuro." else "Abriendo ajustes para desactivar modo oscuro.")
            is AssistantCommand.SetBatterySaver -> runExternal(AssistantIntentFactory.batterySaverSettings(), "Abriendo ahorro de batería.")
            AssistantCommand.StopListening -> { phase.value=AssistantPhase.READY; message.value="Listo."; speak(message.value) }
            AssistantCommand.LockScreen, AssistantCommand.Screenshot, AssistantCommand.CleanRam -> { phase.value=AssistantPhase.READY; message.value="Esta acción requiere servicio del sistema/accesibilidad; úsala desde la sesión de asistente."; speak(message.value) }
            AssistantCommand.PlayPause, AssistantCommand.MediaNext, AssistantCommand.MediaPrevious -> mediaCommand(command)
            else -> { phase.value=AssistantPhase.ERROR; message.value="Acción no disponible en este modo." }
        }
    }

    private fun openPanel(tool: String, fallback: Intent, label: String) {
        CoroutineScope(Dispatchers.Main).launch {
            val result = AssistantToolExecutor.cascade(AssistantToolCall(tool, org.json.JSONObject())) {
                if (runCatching { startActivity(fallback); true }.getOrDefault(false)) AssistantExecutionResult(true, "Abriendo " + label + ".")
                else AssistantExecutionResult(false, "No pude abrir " + label + ".")
            }
            phase.value = if (result.success) AssistantPhase.READY else AssistantPhase.ERROR
            message.value = result.message
            speak(result.message)
        }
    }

    private fun adjustBrightness(delta: Int) {
        runCatching {
            val current = android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128)
            val next = (current + delta).coerceIn(0,255)
            android.provider.Settings.System.putInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            android.provider.Settings.System.putInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, next)
            phase.value=AssistantPhase.READY; message.value="Brillo " + ((next*100)/255) + "%."; speak(message.value)
        }.onFailure { runExternal(AssistantIntentFactory.displaySettings(), "Abriendo ajustes de pantalla.") }
    }

    private fun mediaCommand(command: AssistantCommand) {
        val key = when (command) { AssistantCommand.MediaNext -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT; AssistantCommand.MediaPrevious -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS; else -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE }
        val audio = getSystemService(android.media.AudioManager::class.java)
        val now = android.os.SystemClock.uptimeMillis()
        runCatching {
            audio.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, key, 0))
            audio.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, key, 0))
        }
        phase.value=AssistantPhase.READY
        message.value = when(command){ AssistantCommand.MediaNext -> "Siguiente pista."; AssistantCommand.MediaPrevious -> "Pista anterior."; else -> "Reproducir/pausar." }
        speak(message.value)
    }

    private fun showLocalInfo(command: AssistantCommand) {
        val now = java.util.Calendar.getInstance()
        message.value = when (command) {
            AssistantCommand.CurrentTime -> "Son las ${android.text.format.DateFormat.format("HH:mm", now)}."
            AssistantCommand.CurrentDate -> "Hoy es ${android.text.format.DateFormat.format("EEEE d 'de' MMMM 'de' yyyy", now)}."
            AssistantCommand.BatteryStatus -> {
                val bm = getSystemService(android.os.BatteryManager::class.java)
                val pct = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
                val intent = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val temp = (intent?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1) / 10f
                if (pct >= 0) "Batería: $pct%${if (temp > 0) ", temperatura ${"%.1f".format(temp)}°C" else ""}." else "No pude leer la batería."
            }
            else -> ""
        }
        phase.value = AssistantPhase.READY
        speak(message.value)
    }

    private fun adjustVolume(up: Boolean) {
        val audio = getSystemService(android.media.AudioManager::class.java)
        val current = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
        val max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
        val next = (current + if (up) 1 else -1).coerceIn(0, max)
        audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, next, 0)
        phase.value = AssistantPhase.READY
        message.value = "Volumen ${((next * 100f) / max).toInt()}%."
        speak(message.value)
    }

    private fun openApp(requestedName: String) {
        val apps = packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
            .mapNotNull { app -> packageManager.getLaunchIntentForPackage(app.packageName)?.let { Triple(packageManager.getApplicationLabel(app).toString(), app.packageName, it) } }
            .filter { it.first.equals(requestedName, true) || it.first.contains(requestedName, true) || it.second.equals(requestedName, true) || it.second.startsWith(requestedName, true) }
        if (apps.size == 1) {
            runCatching { startActivity(apps.single().third) }
                .onSuccess { message.value = "Abrí ${apps.single().first}."; phase.value = AssistantPhase.READY; speak(message.value) }
                .onFailure { message.value = "Android no permitió abrir la app."; phase.value = AssistantPhase.ERROR }
        } else {
            phase.value = if (apps.isEmpty()) AssistantPhase.ERROR else AssistantPhase.CONFIRMING
            message.value = if (apps.isEmpty()) "No encontré una app instalada llamada \"${requestedName}\"." else "Encontré varias apps. Escribe el nombre exacto."
        }
    }

    private fun applyTorch(enabled: Boolean) {
        val result = AssistantTorchController.set(this, enabled)
        if (result.success) { phase.value = AssistantPhase.READY; message.value = result.message; speak(result.message) }
        else runExternal(Intent(this, CodeAssistantTorchActivity::class.java).putExtra(CodeAssistantTorchActivity.EXTRA_TORCH_STATE, enabled), result.message)
    }

    private fun runExternal(action: Intent, success: String) {
        runCatching { startActivity(action) }
            .onSuccess { phase.value = AssistantPhase.READY; message.value = success; speak(success) }
            .onFailure { phase.value = AssistantPhase.ERROR; message.value = "Android no encontró una app compatible. No se completó la acción." }
    }

    private fun speak(text: String) {
        if (ttsReady && text.isNotBlank()) tts?.speak(text.take(500), TextToSpeech.QUEUE_FLUSH, null, "assist-${System.currentTimeMillis()}")
    }

    companion object {
        const val EXTRA_AUTO_START_HANDS_FREE = "com.codehub.assistant.auto_start_hands_free"
    }
}
