package com.codehub.assistant

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import java.util.concurrent.ConcurrentHashMap

/** RecognitionService facade for platform versions that require a recognizer in assistant metadata. */
class CodeAssistantRecognitionService : RecognitionService() {
    private val active = ConcurrentHashMap<Callback, SpeechRecognizer>()

    override fun onStartListening(recognizerIntent: Intent?, callback: Callback) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            callback.error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
            return
        }
        val provider = findSystemProvider()
        if (provider == null) {
            callback.error(SpeechRecognizer.ERROR_CLIENT)
            return
        }
        val speechRecognizer = runCatching { SpeechRecognizer.createSpeechRecognizer(this, provider) }
            .getOrElse { callback.error(SpeechRecognizer.ERROR_CLIENT); return }
        active[callback] = speechRecognizer
        speechRecognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = callback.readyForSpeech(params)
            override fun onBeginningOfSpeech() = callback.beginningOfSpeech()
            override fun onRmsChanged(rmsdB: Float) = callback.rmsChanged(rmsdB)
            override fun onBufferReceived(buffer: ByteArray?) = callback.bufferReceived(buffer)
            override fun onEndOfSpeech() = callback.endOfSpeech()
            override fun onError(error: Int) { callback.error(error); release(callback) }
            override fun onResults(results: Bundle?) { callback.results(results); release(callback) }
            override fun onPartialResults(partialResults: Bundle?) = callback.partialResults(partialResults)
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        runCatching { speechRecognizer.startListening(recognizerIntent ?: Intent()) }
            .onFailure {
                release(callback, cancel = true)
                callback.error(SpeechRecognizer.ERROR_CLIENT)
            }
    }

    override fun onStopListening(callback: Callback) {
        active[callback]?.stopListening() ?: callback.error(SpeechRecognizer.ERROR_CLIENT)
    }

    override fun onCancel(callback: Callback) {
        release(callback, cancel = true)
    }

    override fun onDestroy() {
        active.keys.toList().forEach { release(it, cancel = true) }
        super.onDestroy()
    }

    private fun findSystemProvider(): ComponentName? {
        val query = Intent(RecognitionService.SERVICE_INTERFACE)
        return packageManager.queryIntentServices(query, PackageManager.MATCH_DEFAULT_ONLY)
            .asSequence()
            .filter { it.serviceInfo.packageName != packageName }
            .sortedByDescending { it.isDefault }
            .firstOrNull()
            ?.serviceInfo
            ?.let { ComponentName(it.packageName, it.name) }
    }

    private fun release(callback: Callback, cancel: Boolean = false) {
        active.remove(callback)?.let { recognizer ->
            if (cancel) runCatching { recognizer.cancel() }
            runCatching { recognizer.destroy() }
        }
    }
}
