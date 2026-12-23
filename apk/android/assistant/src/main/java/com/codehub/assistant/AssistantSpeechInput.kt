package com.codehub.assistant

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Spanish dictation with local preference, longer silence tolerance and explicit network consent. */
internal class AssistantSpeechInput(
    context: Context,
    private val listener: Listener,
) {
    interface Listener {
        fun onReady()
        fun onLevel(level: Float)
        fun onPartial(text: String)
        fun onResult(text: String)
        fun onLanguageRetry(language: String)
        fun onError(code: Int, explanation: String)
    }

    private val appContext = context.applicationContext
    private val languages = listOf("es", "es-ES", "es-MX", "es-US")
    private var recognizer: SpeechRecognizer? = null
    private var useOnDevice = false
    private var languageIndex = 0
    private var stopped = false

    fun start(onDevice: Boolean) {
        stop()
        stopped = false
        useOnDevice = onDevice
        languageIndex = 0
        startAttempt()
    }

    fun stop() {
        stopped = true
        recognizer?.let {
            runCatching { it.cancel() }
            runCatching { it.destroy() }
        }
        recognizer = null
    }

    private fun startAttempt() {
        if (stopped) return
        val speech = try {
            if (useOnDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
            else SpeechRecognizer.createSpeechRecognizer(appContext)
        } catch (error: Throwable) {
            listener.onError(SpeechRecognizer.ERROR_CLIENT, error.message ?: "No se pudo iniciar el reconocedor.")
            return
        }
        recognizer = speech
        speech.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = listener.onReady()
            override fun onBeginningOfSpeech() = listener.onReady()
            override fun onRmsChanged(rmsdB: Float) = listener.onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onError(error: Int) {
                release(speech)
                if (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED && languageIndex < languages.lastIndex) {
                    languageIndex++
                    listener.onLanguageRetry(languages[languageIndex])
                    startAttempt()
                } else {
                    listener.onError(error, explainError(error))
                }
            }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                release(speech)
                listener.onResult(text)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(listener::onPartial)
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, languages[languageIndex])
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3_500L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3_000L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 5_000L)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        runCatching { speech.startListening(intent) }
            .onFailure { release(speech); listener.onError(SpeechRecognizer.ERROR_CLIENT, it.message ?: "Android no pudo abrir el micrófono.") }
    }

    private fun release(speech: SpeechRecognizer) {
        if (recognizer === speech) recognizer = null
        runCatching { speech.destroy() }
    }

    private fun explainError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "El proveedor no admite ninguno de los paquetes de español disponibles. Abre los ajustes de voz o usa el teclado."
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "El paquete de español aún no está disponible. Descárgalo o actualiza el servicio de voz del teléfono."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Android no concedió permiso para usar el micrófono."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "El proveedor de voz no pudo conectarse. Comprueba la conexión o elige reconocimiento sin conexión."
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No detecté una frase clara. Habla después del tono o escribe la orden."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "El servicio de voz ya está ocupado. Espera un momento y vuelve a intentarlo."
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "El servicio de voz se cerró antes de transcribir. Revisa que el proveedor esté habilitado y que el paquete Español sin conexión esté instalado; puedes hacerlo desde Ajustes de Code Assistant."
        else -> "El servicio de voz falló (código $code). Puedes escribir la orden o cambiar el proveedor en Ajustes."
    }
}
