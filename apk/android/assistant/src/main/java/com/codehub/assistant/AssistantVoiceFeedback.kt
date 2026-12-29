package com.codehub.assistant

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Shared TTS output with audio focus and a guaranteed hands-free resumption.
 * TTS callbacks are never the only path back to the microphone: a fallback timer
 * prevents the loop from dying silently when an engine drops onDone/onError.
 */
internal class AssistantVoiceFeedback(
    context: Context,
    private val onFollowUp: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var offlineSpanishVoice = false
    private var followUp: (() -> Unit)? = null
    private var activeUtteranceId: String? = null
    private var fallback: Runnable? = null
    private var focusHeld = false
    private var focusRequest: AudioFocusRequest? = null
    private val focusListener = AudioManager.OnAudioFocusChangeListener { }

    fun initialize(onReady: (hasOfflineSpanish: Boolean) -> Unit = {}) {
        if (tts != null) return
        tts = TextToSpeech(appContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (!ready) {
                onReady(false)
                return@TextToSpeech
            }
            runCatching {
                tts?.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
            }
            tts?.language = Locale("es", "GT")
            val localSpanish = tts?.voices.orEmpty().firstOrNull {
                it.locale.language == "es" && !it.isNetworkConnectionRequired
            }
            offlineSpanishVoice = localSpanish != null
            if (localSpanish != null) tts?.voice = localSpanish
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) = finished(utteranceId)
                override fun onError(utteranceId: String?) = finished(utteranceId)
            })
            onReady(offlineSpanishVoice)
        }
    }

    fun hasOfflineSpanishVoice(): Boolean = offlineSpanishVoice

    /** Returns false when TTS cannot speak; the caller still shows text and resumes listening. */
    fun speak(text: String, continueListening: Boolean = false, onFinished: (() -> Unit)? = null): Boolean {
        cancelFollowUp()
        val utteranceId = "code-assistant-${System.currentTimeMillis()}"
        activeUtteranceId = utteranceId
        followUp = onFinished ?: (if (continueListening) onFollowUp else null)
        if (ready && text.isNotBlank()) {
            requestFocus()
            val started = runCatching {
                tts?.speak(text.take(1800), TextToSpeech.QUEUE_FLUSH, null, utteranceId) == TextToSpeech.SUCCESS
            }.getOrDefault(false)
            if (!started) releaseFocus()
        }
        scheduleFallback(utteranceId, (3_000L + text.length * 45L).coerceIn(4_000L, 15_000L))
        return ready
    }

    /** Cancel speech and its follow-up, e.g. when hands-free is stopped. */
    fun cancel() {
        cancelFollowUp()
        activeUtteranceId = null
        runCatching { tts?.stop() }
        releaseFocus()
    }

    /** Release ducking before the microphone opens. */
    fun releaseFocus() {
        if (!focusHeld) return
        focusHeld = false
        runCatching {
            if (Build.VERSION.SDK_INT >= 26 && focusRequest != null) {
                audioManager.abandonAudioFocusRequest(focusRequest!!)
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(focusListener)
            }
        }
    }

    fun destroy() {
        cancel()
        runCatching { tts?.shutdown() }
        tts = null
        ready = false
        offlineSpanishVoice = false
    }

    private fun requestFocus() {
        if (focusHeld || audioManager == null) return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val granted = if (Build.VERSION.SDK_INT >= 26) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(focusListener)
                .build()
            focusRequest = request
            audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        focusHeld = granted
    }

    private fun scheduleFallback(utteranceId: String, delayMillis: Long) {
        cancelFallback()
        fallback = Runnable { finished(utteranceId) }.also { handler.postDelayed(it, delayMillis) }
    }

    private fun cancelFallback() {
        fallback?.let(handler::removeCallbacks)
        fallback = null
    }

    private fun cancelFollowUp() {
        cancelFallback()
        followUp = null
    }

    private fun finished(utteranceId: String?) {
        if (utteranceId != activeUtteranceId) return
        val action = followUp
        cancelFollowUp()
        activeUtteranceId = null
        releaseFocus()
        if (action != null) handler.post { action() }
    }
}
