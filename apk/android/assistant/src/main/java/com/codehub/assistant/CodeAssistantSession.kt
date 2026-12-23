package com.codehub.assistant

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.service.voice.VoiceInteractionSession
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import java.util.Locale

internal class CodeAssistantSession(service: CodeAssistantSessionService) : VoiceInteractionSession(service) {
    private var phase = androidx.compose.runtime.mutableStateOf(AssistantPhase.READY)
    private var transcript = androidx.compose.runtime.mutableStateOf("")
    private var message = androidx.compose.runtime.mutableStateOf("")
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var remoteRecognitionAllowed = false

    override fun onCreateContentView(): View {
        val view = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                CodeAssistantTheme {
                    AssistantPanel(
                        phase = phase.value,
                        transcript = transcript.value,
                        message = message.value,
                        onTranscriptChange = { transcript.value = it },
                        onListen = ::startListening,
                        onRun = ::executeCommand,
                        onSpeak = ::speakMessage,
                    )
                }
            }
        }
        window?.window?.let { panelWindow ->
            panelWindow.setGravity(Gravity.BOTTOM)
            panelWindow.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            panelWindow.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            panelWindow.attributes = panelWindow.attributes.apply { dimAmount = 0.38f }
        }
        if (tts == null) {
            tts = TextToSpeech(context) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) tts?.language = Locale("es", "GT")
            }
        }
        return view
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        phase.value = AssistantPhase.READY
    }

    override fun onHide() {
        stopListening()
        phase.value = AssistantPhase.READY
        super.onHide()
    }

    override fun onDestroy() {
        stopListening()
        tts?.stop()
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    private fun startListening() {
        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            phase.value = AssistantPhase.ERROR
            message.value = "Para escuchar, toca Continuar y concede el micrófono. No se activa hasta que lo invoques."
            startVoiceActivity(Intent(context, MicrophonePermissionActivity::class.java))
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            phase.value = AssistantPhase.ERROR
            message.value = "No hay un servicio de reconocimiento de voz disponible en este dispositivo."
            return
        }

        val localAvailable = android.os.Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        if (!localAvailable && !remoteRecognitionAllowed) {
            remoteRecognitionAllowed = true
            phase.value = AssistantPhase.CONFIRMING
            message.value = "El reconocimiento local no está disponible. Al tocar el micrófono otra vez, Android puede enviar el audio al proveedor de voz del sistema para transcribirlo."
            return
        }

        stopListening()
        recognizer = if (localAvailable) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }.also { speechRecognizer ->
            speechRecognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { phase.value = AssistantPhase.LISTENING }
                override fun onBeginningOfSpeech() { phase.value = AssistantPhase.LISTENING }
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() { phase.value = AssistantPhase.THINKING }
                override fun onError(error: Int) {
                    phase.value = AssistantPhase.ERROR
                    message.value = "No pude reconocer la voz (código $error). Puedes escribir la orden."
                    releaseRecognizer()
                }
                override fun onResults(results: Bundle?) {
                    val result = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    transcript.value = result
                    phase.value = AssistantPhase.THINKING
                    if (result.isNotBlank()) executeCommand() else {
                        phase.value = AssistantPhase.ERROR
                        message.value = "No recibí una orden. Intenta de nuevo o escríbela."
                    }
                    releaseRecognizer()
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { transcript.value = it }
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            phase.value = AssistantPhase.LISTENING
            message.value = "Habla ahora. La transcripción aparece aquí."
            speechRecognizer.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-GT")
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3),
            )
        }
    }

    private fun stopListening() {
        recognizer?.let {
            runCatching { it.cancel() }
            runCatching { it.destroy() }
        }
        recognizer = null
    }

    private fun releaseRecognizer() {
        recognizer?.let { runCatching { it.destroy() } }
        recognizer = null
    }

    private fun executeCommand() {
        val raw = transcript.value.trim()
        if (raw.isBlank()) return
        phase.value = AssistantPhase.THINKING
        when (val command = AssistantCommandParser.parse(raw)) {
            is AssistantCommand.OpenApp -> openApp(command.requestedName)
            is AssistantCommand.Unknown -> {
                phase.value = AssistantPhase.READY
                message.value = "En esta primera fase puedo abrir apps. Prueba: “abre YouTube”."
            }
        }
    }

    private fun openApp(requestedName: String) {
        val candidates = context.packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
            .mapNotNull { app ->
                val launchIntent = context.packageManager.getLaunchIntentForPackage(app.packageName) ?: return@mapNotNull null
                val label = context.packageManager.getApplicationLabel(app).toString()
                Triple(label, app.packageName, launchIntent)
            }
            .filter { (label, packageName, _) ->
                label.equals(requestedName, ignoreCase = true) || packageName.equals(requestedName, ignoreCase = true)
            }

        when (candidates.size) {
            0 -> {
                phase.value = AssistantPhase.ERROR
                message.value = "No encontré una app instalada llamada “$requestedName”."
            }
            1 -> {
                val (label, _, launchIntent) = candidates.single()
                phase.value = AssistantPhase.EXECUTING
                runCatching { startVoiceActivity(launchIntent) }
                    .onSuccess {
                        phase.value = AssistantPhase.READY
                        message.value = "Abrí $label."
                    }
                    .onFailure {
                        phase.value = AssistantPhase.ERROR
                        message.value = "Android no permitió abrir $label."
                    }
            }
            else -> {
                phase.value = AssistantPhase.CONFIRMING
                message.value = "Encontré varias coincidencias: ${candidates.joinToString { it.first }}. Escribe el nombre exacto."
            }
        }
    }

    private fun speakMessage() {
        if (ttsReady && message.value.isNotBlank()) {
            tts?.speak(message.value, TextToSpeech.QUEUE_FLUSH, null, "code-assistant-response")
        } else {
            message.value = "La voz de salida todavía no está disponible."
        }
    }
}
