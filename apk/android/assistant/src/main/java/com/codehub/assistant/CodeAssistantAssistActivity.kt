package com.codehub.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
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
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var remoteRecognitionAllowed = false
    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listen() else {
            phase.value = AssistantPhase.ERROR
            message.value = "Sin permiso de micrófono. Puedes escribir la orden."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
    }

    override fun onDestroy() {
        recognizer?.let { runCatching { it.cancel() }; runCatching { it.destroy() } }
        recognizer = null
        tts?.stop()
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    private fun listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            phase.value = AssistantPhase.ERROR
            message.value = "No hay reconocimiento de voz disponible."
            return
        }
        recognizer?.let { runCatching { it.destroy() } }
        val localAvailable = android.os.Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
        if (!localAvailable && !remoteRecognitionAllowed) {
            remoteRecognitionAllowed = true
            phase.value = AssistantPhase.CONFIRMING
            message.value = "El reconocimiento local no está disponible. Toca el micrófono otra vez para permitir que Android use su proveedor de voz, que podría enviar el audio a la nube."
            return
        }
        val speech = if (localAvailable) SpeechRecognizer.createOnDeviceSpeechRecognizer(this) else SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = speech
        speech.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { phase.value = AssistantPhase.LISTENING }
            override fun onBeginningOfSpeech() { phase.value = AssistantPhase.LISTENING }
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() { phase.value = AssistantPhase.THINKING }
            override fun onError(error: Int) { phase.value = AssistantPhase.ERROR; message.value = "No pude reconocer la voz (código $error)." }
            override fun onResults(results: Bundle?) {
                transcript.value = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                execute()
            }
            override fun onPartialResults(partialResults: Bundle?) { partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { transcript.value = it } }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        phase.value = AssistantPhase.LISTENING
        speech.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-GT").putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
    }

    private fun execute() {
        when (val command = AssistantCommandParser.parse(transcript.value)) {
            is AssistantCommand.Unknown -> { phase.value = AssistantPhase.READY; message.value = "En esta fase puedo abrir apps. Prueba: “abre YouTube”." }
            is AssistantCommand.OpenApp -> {
                val apps = packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
                    .mapNotNull { app -> packageManager.getLaunchIntentForPackage(app.packageName)?.let { Triple(packageManager.getApplicationLabel(app).toString(), app.packageName, it) } }
                    .filter { it.first.equals(command.requestedName, true) || it.second.equals(command.requestedName, true) }
                if (apps.size == 1) {
                    runCatching { startActivity(apps.single().third) }
                        .onSuccess { message.value = "Abrí ${apps.single().first}."; phase.value = AssistantPhase.READY }
                        .onFailure { message.value = "Android no permitió abrir la app."; phase.value = AssistantPhase.ERROR }
                } else {
                    phase.value = if (apps.isEmpty()) AssistantPhase.ERROR else AssistantPhase.CONFIRMING
                    message.value = if (apps.isEmpty()) "No encontré una app instalada llamada “${command.requestedName}”." else "Encontré varias apps. Escribe el nombre exacto."
                }
            }
        }
    }
}
