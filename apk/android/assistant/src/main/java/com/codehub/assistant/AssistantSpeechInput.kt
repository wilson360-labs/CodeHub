package com.codehub.assistant

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/** Spanish dictation with local preference, real system service binding and explicit offline-language checks. */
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
        fun onRetry(attempt: Int) = Unit
        fun onError(code: Int, explanation: String)
    }

    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var languages: List<String> = buildLanguageCandidates(Locale.getDefault(), null)
    private var recognizer: SpeechRecognizer? = null
    private var useOnDevice = false
    private var languageIndex = 0
    private var stopped = false
    private var retriedWithoutOffline = false
    private var transientRetries = 0
    private var retryRunnable: Runnable? = null
    private var currentLanguage: String = languages.first()
    private var activeLanguage: String? = null

    fun start(onDevice: Boolean) {
        stop()
        stopped = false
        useOnDevice = onDevice
        languageIndex = 0
        retriedWithoutOffline = false
        transientRetries = 0
        languages = buildLanguageCandidates(Locale.getDefault(), null)
        OfflineSpeechModels.checkOfflineLanguageSupport(appContext) { support ->
            if (stopped) return@checkOfflineLanguageSupport
            activeLanguage = support.activeLanguage
            languages = buildLanguageCandidates(Locale.getDefault(), support.activeLanguage)
            currentLanguage = languages.first()
            listener.onLanguageRetry("${currentLanguage}${if (support.activeLanguage != null) " (offline)" else ""}")
            startAttempt()
        }
    }

    fun stop() {
        stopped = true
        retryRunnable?.let(handler::removeCallbacks)
        retryRunnable = null
        recognizer?.let {
            runCatching { it.cancel() }
            runCatching { it.destroy() }
        }
        recognizer = null
    }

    private fun startAttempt() {
        if (stopped) return
        val speech = runCatching { OfflineSpeechModels.createSpeechRecognizer(appContext, useOnDevice) }
            .getOrElse {
                listener.onError(SpeechRecognizer.ERROR_CLIENT, it.message ?: "No se pudo iniciar el reconocedor del sistema.")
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
                if (stopped) return
                if ((error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) && languageIndex < languages.lastIndex) {
                    languageIndex++
                    currentLanguage = languages[languageIndex]
                    listener.onLanguageRetry(currentLanguage)
                    startAttempt()
                    return
                }
                if ((error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || error == SpeechRecognizer.ERROR_CLIENT) && !retriedWithoutOffline) {
                    retriedWithoutOffline = true
                    listener.onLanguageRetry("$currentLanguage (sin forzar offline)")
                    startAttempt()
                    return
                }
                if (error in TRANSIENT_ERRORS && transientRetries < 2) {
                    transientRetries++
                    listener.onRetry(transientRetries)
                    retryRunnable = Runnable {
                        retryRunnable = null
                        startAttempt()
                    }.also { handler.postDelayed(it, 400L * transientRetries) }
                    return
                }
                if (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) {
                    OfflineSpeechModels.checkOfflineLanguageSupport(appContext) { support ->
                        val extra = if (support.installed.isNotEmpty()) " Instalados: ${support.installed.joinToString()}. " else " "
                        val active = support.activeLanguage?.let { "Activo: $it. " } ?: ""
                        listener.onError(error, explainError(error) + extra + active + support.message)
                    }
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
        val intent = buildIntent(currentLanguage, preferOffline = useOnDevice && !retriedWithoutOffline)
        runCatching { speech.startListening(intent) }
            .onFailure { release(speech); listener.onError(SpeechRecognizer.ERROR_CLIENT, it.message ?: "Android no pudo abrir el micrófono del reconocedor.") }
    }

    private fun buildIntent(language: String, preferOffline: Boolean): Intent {
        val locale = Locale.forLanguageTag(language)
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language)
            .putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, arrayListOf(language, locale.language, "es-ES", "es-US", "es-MX"))
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3_000L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2_500L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1_500L)
            .apply {
                if (preferOffline) {
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", arrayOf(language))
                }
            }
    }

    private fun release(speech: SpeechRecognizer) {
        if (recognizer === speech) recognizer = null
        runCatching { speech.destroy() }
    }

    private fun explainError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "El proveedor no soporta el idioma offline solicitado."
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "El paquete de idioma offline no está disponible en este proveedor."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Android no concedió permiso para usar el micrófono."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "El proveedor de voz no pudo conectarse. Comprueba la conexión o elige reconocimiento sin conexión."
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No detecté una frase clara. Habla después del tono o escribe la orden."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "El servicio de voz está ocupado. Espera un momento y vuelve a intentarlo."
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "El servicio de voz se cerró antes de transcribir. Revisa proveedor y paquete Español sin conexión."
        else -> "El servicio de voz falló (código $code). Puedes escribir la orden o cambiar el proveedor en Ajustes."
    }

    companion object {
        private val TRANSIENT_ERRORS = setOf(
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        )

        fun buildLanguageCandidates(desired: Locale, installedMatch: String?): List<String> {
            val base = desired.language.lowercase(Locale.ROOT).ifBlank { "es" }
            val regional = desired.toLanguageTag().replace('_', '-')
            val common = when (base) {
                "es" -> listOf("es-ES", "es-US", "es-MX", "es-419", "es")
                else -> listOf(regional, "$base-${desired.country.ifBlank { "US" }}", base)
            }
            return linkedSetOf<String>().apply {
                installedMatch?.let { add(it.replace('_', '-')) }
                add(regional)
                add(base)
                addAll(common)
            }.filter { it.isNotBlank() }.toList()
        }
    }
}
