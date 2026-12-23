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
            message.value = "Texto seleccionado recibido en memoria. No lo guardaré ni lo usaré como una orden; escribe qué quieres que haga con él."
            transcript.value = ""
        }
        window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        window.setGravity(Gravity.BOTTOM)
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.attributes = window.attributes.apply { dimAmount = .38f }
        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) tts?.language = Locale("es", "GT")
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
        if (intent.action == Intent.ACTION_ASSIST) {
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
                message.value = "El reconocimiento local no está disponible para español. Toca ‘Permitir y hablar’ para usar el proveedor de voz de Android; podría enviar audio fuera del teléfono."
                voiceSetupAvailable.value = true
                return
            }
        }
        forceRemoteRecognition = false
        voiceSetupAvailable.value = false
        phase.value = AssistantPhase.LISTENING
        message.value = if (useOnDevice) "Te escucho. La voz se procesa en este teléfono." else "Te escucho con el proveedor de voz que elegiste en Android."
        speechInput = AssistantSpeechInput(this, object : AssistantSpeechInput.Listener {
            override fun onReady() { phase.value = AssistantPhase.LISTENING }
            override fun onLevel(level: Float) { micLevel.floatValue = level }
            override fun onPartial(text: String) { transcript.value = text }
            override fun onLanguageRetry(language: String) { message.value = "Reintentando el dictado en $language…" }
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
                if (code == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED && useOnDevice) {
                    forceRemoteRecognition = true
                    remoteRecognitionAllowed = false
                    phase.value = AssistantPhase.CONFIRMING
                    message.value = "El dictado local no tiene un paquete de español compatible. Toca ‘Permitir y hablar’ para probar el proveedor de Android; podría enviar el audio a la nube."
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
        when (val command = AssistantCommandParser.parse(transcript.value)) {
            is AssistantCommand.Unknown -> {
                phase.value = AssistantPhase.ERROR
                message.value = "No encontré una acción local segura para ‘${command.original}’. Prueba abrir una app, temporizador, alarma, llamada, SMS, navegación, cámara, Wi‑Fi/Bluetooth, brillo o volumen."
            }
            is AssistantCommand.OpenApp -> {
                val apps = packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
                    .mapNotNull { app -> packageManager.getLaunchIntentForPackage(app.packageName)?.let { Triple(packageManager.getApplicationLabel(app).toString(), app.packageName, it) } }
                    .filter { it.first.equals(command.requestedName, true) || it.first.contains(command.requestedName, true) || it.second.equals(command.requestedName, true) || it.second.startsWith(command.requestedName, true) }
                if (apps.size == 1) {
                    runCatching { startActivity(apps.single().third) }
                        .onSuccess { message.value = "Abrí ${apps.single().first}."; phase.value = AssistantPhase.READY }
                        .onFailure { message.value = "Android no permitió abrir la app."; phase.value = AssistantPhase.ERROR }
                } else {
                    phase.value = if (apps.isEmpty()) AssistantPhase.ERROR else AssistantPhase.CONFIRMING
                    message.value = if (apps.isEmpty()) "No encontré una app instalada llamada “${command.requestedName}”." else "Encontré varias apps. Escribe el nombre exacto."
                }
            }
            is AssistantCommand.Dial -> {
                phase.value = AssistantPhase.CONFIRMING
                message.value = "Abre el marcador para ${command.target}. La app Teléfono te pedirá confirmar la llamada."
                runCatching { startActivity(AssistantIntentFactory.dial(command.target)) }
                    .onFailure { phase.value = AssistantPhase.ERROR; message.value = "No pude abrir el marcador." }
            }
            is AssistantCommand.PrepareMessage -> runExternal(Intent(this, CodeAssistantMessageActivity::class.java)
                .putExtra(CodeAssistantMessageActivity.EXTRA_TARGET, command.target)
                .putExtra(CodeAssistantMessageActivity.EXTRA_BODY, command.body), "Revisa y envía el mensaje desde tu app.")
            is AssistantCommand.SendSms -> runExternal(Intent(this, CodeAssistantMessageActivity::class.java)
                .putExtra(CodeAssistantMessageActivity.EXTRA_TARGET, command.target)
                .putExtra(CodeAssistantMessageActivity.EXTRA_BODY, command.body), "Para enviar, revisa el destinatario y confirma en Mensajes.")
            is AssistantCommand.SetTimer -> runExternal(AssistantIntentFactory.timer(command.seconds, command.label), "Confirma el temporizador en Reloj.")
            is AssistantCommand.SetAlarm -> runExternal(AssistantIntentFactory.alarm(command.hour, command.minute, command.label), "Confirma la alarma en Reloj.")
            is AssistantCommand.Navigate -> runExternal(AssistantIntentFactory.navigate(command.destination), "Revisa el destino en la app de mapas.")
            is AssistantCommand.CalendarEvent -> runExternal(AssistantIntentFactory.calendar(command.title), "Revisa y guarda el evento en Calendario.")
            AssistantCommand.Camera -> runExternal(AssistantIntentFactory.camera(), "Abrí la cámara.")
            AssistantCommand.WifiSettings -> runExternal(AssistantIntentFactory.wifiSettings(), "Android controla el cambio de red desde Ajustes.")
            AssistantCommand.BluetoothSettings -> runExternal(AssistantIntentFactory.bluetoothSettings(), "Android controla Bluetooth desde Ajustes.")
            AssistantCommand.FlashlightSettings -> runExternal(Intent(this, CodeAssistantTorchActivity::class.java), "Revisa el estado de la linterna.")
            is AssistantCommand.SetTorch -> {
                val result = AssistantTorchController.set(this, command.enabled)
                if (result.success) { phase.value = AssistantPhase.READY; message.value = result.message }
                else runExternal(Intent(this, CodeAssistantTorchActivity::class.java).putExtra(CodeAssistantTorchActivity.EXTRA_AUTO_TORCH, command.enabled), result.message)
            }
            AssistantCommand.VolumeUp, AssistantCommand.VolumeDown -> {
                val audio = getSystemService(android.media.AudioManager::class.java)
                val delta = if (command == AssistantCommand.VolumeUp) 1 else -1
                val next = (audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) + delta).coerceIn(0, audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC))
                audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, next, 0)
                phase.value = AssistantPhase.READY
                message.value = "Volumen multimedia ajustado a ${((next * 100f) / audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)).toInt()}%."
            }
            is AssistantCommand.SetVolume -> {
                val audio = getSystemService(android.media.AudioManager::class.java)
                val max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
                val level = (max * command.percent / 100f).toInt().coerceIn(0, max)
                audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, level, 0)
                phase.value = AssistantPhase.READY
                message.value = "Volumen multimedia ${audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) * 100 / max}% verificado."
            }
            is AssistantCommand.SetBrightness -> runExternal(Intent(android.provider.Settings.ACTION_DISPLAY_SETTINGS), "Abrí pantalla y brillo; este acceso directo no tiene CodeService conectado.")
            is AssistantCommand.SearchCodeStream -> runExternal(
                Intent().setClassName(this, "com.tensei.ytxtube.MainActivity")
                    .putExtra(Intent.EXTRA_TEXT, command.query),
                "Abrí CodeStream. Comprueba la consulta en la app."
            )
            is AssistantCommand.UiClick, is AssistantCommand.UiSetText, is AssistantCommand.UiScroll, AssistantCommand.UiBack, AssistantCommand.UiHome -> {
                phase.value = AssistantPhase.ERROR
                message.value = "La automatización de pantalla se ejecuta desde la sesión de VoiceInteraction. Invoca Code Assistant desde el gesto del sistema para usarla."
            }
            AssistantCommand.PlayPause -> {
                val audio = getSystemService(android.media.AudioManager::class.java)
                val now = android.os.SystemClock.uptimeMillis()
                audio.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0))
                audio.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0))
                phase.value = AssistantPhase.READY
                message.value = "Envié la orden multimedia; Android no confirmó el cambio de estado del reproductor."
            }
            AssistantCommand.MediaNext, AssistantCommand.MediaPrevious -> {
                val audio = getSystemService(android.media.AudioManager::class.java)
                val now = android.os.SystemClock.uptimeMillis()
                val key = if (command == AssistantCommand.MediaNext) android.view.KeyEvent.KEYCODE_MEDIA_NEXT else android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
                audio.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, key, 0))
                audio.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, key, 0))
                phase.value = AssistantPhase.READY
                message.value = "Envié el control multimedia; Android no confirmó el cambio final."
            }
            AssistantCommand.ScreenHelp -> { phase.value = AssistantPhase.ERROR; message.value = "Para leer la pantalla, invoca Code Assistant desde el gesto de asistente con el contexto de pantalla permitido." }
        }
    }

    private fun runExternal(action: Intent, success: String) {
        runCatching { startActivity(action) }
            .onSuccess { phase.value = AssistantPhase.READY; message.value = success }
            .onFailure { phase.value = AssistantPhase.ERROR; message.value = "Android no encontró una app compatible. No se completó la acción." }
    }
}
