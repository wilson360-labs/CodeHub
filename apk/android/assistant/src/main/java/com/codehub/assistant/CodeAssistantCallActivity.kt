package com.codehub.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.SpeechRecognizer
import android.os.Handler
import android.os.Looper
import android.os.Build
import java.text.Normalizer
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

/** Contacts are read only after grant; voice-confirmed calls use the system ACTION_CALL path. */
class CodeAssistantCallActivity : ComponentActivity() {
    private val target = mutableStateOf("")
    private val options = mutableStateOf<List<Pair<String, String>>>(emptyList())
    private val status = mutableStateOf("")
    private val showConfirm = mutableStateOf(false)
    private var handsFree = false
    private var choosingContact = false
    private var speechRetries = 0
    private var speechInput: AssistantSpeechInput? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val contactsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) resolveContact() else {
            status.value = "No se concedió Contactos. Di el número o abre el marcador."
            if (handsFree) speakAndListen(status.value)
        }
    }
    private val callPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) placeConfirmedCall() else openDialer()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handsFree = intent.getBooleanExtra(EXTRA_HANDS_FREE, false)
        target.value = intent.getStringExtra(EXTRA_TARGET).orEmpty()
        tts = TextToSpeech(this) { result ->
            ttsReady = result == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = java.util.Locale("es", "GT")
                tts?.voices.orEmpty().firstOrNull { it.locale.language == "es" && !it.isNetworkConnectionRequired }?.let { tts?.voice = it }
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onError(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) {
                        when (utteranceId) {
                            "call-follow-up" -> Handler(Looper.getMainLooper()).post { listenForContactChoice() }
                            "call-start" -> Handler(Looper.getMainLooper()).post { launchCall() }
                        }
                    }
                })
            }
        }
        if (target.value.any(Char::isLetter)) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) resolveContact()
            else if (!handsFree) contactsPermission.launch(Manifest.permission.READ_CONTACTS)
            else {
                status.value = "Para buscar contactos, concede Contactos. Si no quieres concederlo, di un número."
                speakAndListen(status.value)
            }
        } else {
            options.value = listOf(target.value to target.value)
            showConfirm.value = true
            if (handsFree && target.value.isNotBlank()) dispatchHandsFreeCall(target.value)
        }
        setContent {
            CodeAssistantTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Confirmar llamada", style = MaterialTheme.typography.headlineSmall)
                        Text("El modo manos libres confirma por voz antes de llamar. Si faltan permisos, Android puede mostrar su diálogo o abrir el marcador.")
                        if (status.value.isNotBlank()) Text(status.value)
                        OutlinedTextField(value = target.value, onValueChange = { target.value = it }, label = { Text("Contacto o número") }, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(onClick = { if (target.value.isNotBlank()) showConfirm.value = true }, modifier = Modifier.fillMaxWidth()) { Text("Usar este contacto o número") }
                        options.value.forEach { (name, number) ->
                            OutlinedButton(onClick = { target.value = number; showConfirm.value = true }, modifier = Modifier.fillMaxWidth()) { Text("$name · $number") }
                        }
                        if (showConfirm.value) {
                            Text("¿Llamar a ${target.value}?")
                            Button(onClick = ::confirmCall, modifier = Modifier.fillMaxWidth()) { Text("Sí, llamar") }
                            OutlinedButton(onClick = ::openDialer, modifier = Modifier.fillMaxWidth()) { Text("Abrir marcador") }
                        }
                    }
                }
            }
        }
    }

    private fun resolveContact() {
        val uri = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(target.value))
        val found = mutableListOf<Pair<String, String>>()
        contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext() && found.size < 25) found += cursor.getString(nameIndex).orEmpty() to cursor.getString(numberIndex).orEmpty()
        }
        val normalizedTarget = normalize(target.value)
        val precise = found.filter { (name, _) ->
            val normalizedName = normalize(name)
            normalizedName.contains(normalizedTarget) || normalizedTarget.contains(normalizedName) || distance(normalizedName, normalizedTarget) <= 1
        }
        options.value = (if (precise.isNotEmpty()) precise else found).distinctBy { it.second }
        status.value = when (options.value.size) {
            0 -> "No encontré ese contacto. Escribe un número para abrir el marcador."
            1 -> "Encontré un contacto. Revisa el número y confirma la llamada."
            else -> "Encontré varias coincidencias. Elige a cuál quieres llamar."
        }
        if (options.value.size == 1) {
            target.value = options.value.single().second
            showConfirm.value = !handsFree
            if (handsFree) dispatchHandsFreeCall(target.value)
        } else if (handsFree) {
            val question = if (options.value.isEmpty()) "No encontré el contacto. Di el número al que deseas llamar." else "Encontré varias opciones. Di el nombre del contacto o los últimos cuatro dígitos del número."
            if (options.value.isEmpty()) options.value = emptyList()
            speakAndListen(question)
        }
    }

    private fun dispatchHandsFreeCall(number: String) {
        target.value = number
        if (PhoneNumberUtils.isEmergencyNumber(number)) { openDialer(); return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) placeConfirmedCall()
        else callPermission.launch(Manifest.permission.CALL_PHONE)
    }

    private fun speakAndListen(text: String) {
        if (ttsReady && tts?.voice?.isNetworkConnectionRequired == false) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "call-follow-up")
        else listenForContactChoice()
    }

    private fun listenForContactChoice() {
        if (isFinishing || isDestroyed || speechInput != null) return
        val local = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { status.value = "No hay un reconocedor disponible; usa el selector en pantalla."; return }
        speechInput = AssistantSpeechInput(this, object : AssistantSpeechInput.Listener {
            override fun onReady() = Unit
            override fun onLevel(level: Float) = Unit
            override fun onPartial(text: String) { status.value = text }
            override fun onLanguageRetry(language: String) = Unit
            override fun onResult(text: String) {
                speechInput = null
                speechRetries = 0
                val clean = normalize(text)
                if (options.value.isEmpty()) {
                    target.value = text.trim()
                    if (target.value.any(Char::isLetter) && ContextCompat.checkSelfPermission(this@CodeAssistantCallActivity, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) resolveContact()
                    else if (target.value.any(Char::isLetter)) speakAndListen("No puedo buscar ese contacto sin permiso. Di un número o cancela.")
                    else dispatchHandsFreeCall(target.value)
                    return
                }
                val digits = text.filter(Char::isDigit)
                val matches = options.value.filter { (name, number) -> normalize(name).contains(clean) || clean.contains(normalize(name)) || (digits.length >= 4 && number.filter(Char::isDigit).endsWith(digits.takeLast(4))) }
                if (matches.size == 1) dispatchHandsFreeCall(matches.single().second)
                else speakAndListen(if (matches.isEmpty()) "No identifiqué la opción. Di el nombre o los últimos cuatro dígitos." else "Hay más de una coincidencia. Di los últimos cuatro dígitos del número.")
            }
            override fun onError(code: Int, explanation: String) {
                speechInput = null
                if (code in setOf(SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT) && speechRetries++ < 2) {
                    Handler(Looper.getMainLooper()).postDelayed({ listenForContactChoice() }, 450)
                } else status.value = explanation
            }
        }).also { it.start(local) }
    }

    private fun normalize(value: String): String = Normalizer.normalize(value.lowercase().trim(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").replace(Regex("[^a-z0-9]+"), " ").trim()

    private fun distance(left: String, right: String): Int {
        if (left.isBlank() || right.isBlank() || kotlin.math.abs(left.length - right.length) > 1) return 99
        var previous = IntArray(right.length + 1) { it }
        for (i in left.indices) {
            val current = IntArray(right.length + 1); current[0] = i + 1
            for (j in right.indices) current[j + 1] = minOf(current[j] + 1, previous[j + 1] + 1, previous[j] + if (left[i] == right[j]) 0 else 1)
            previous = current
        }
        return previous[right.length]
    }

    private fun confirmCall() {
        if (target.value.isBlank() || PhoneNumberUtils.isEmergencyNumber(target.value)) { openDialer(); return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) placeConfirmedCall()
        else callPermission.launch(Manifest.permission.CALL_PHONE)
    }

    private fun placeConfirmedCall() {
        if (PhoneNumberUtils.isEmergencyNumber(target.value)) { openDialer(); return }
        if (handsFree && ttsReady && tts?.voice?.isNetworkConnectionRequired == false) {
            tts?.speak("Llamando", TextToSpeech.QUEUE_FLUSH, null, "call-start")
        } else launchCall()
    }

    private fun launchCall() {
        val call = Intent(Intent.ACTION_CALL, Uri.parse("tel:${Uri.encode(target.value)}"))
        if (intent.getBooleanExtra(EXTRA_SPEAKERPHONE, false)) call.putExtra("android.telecom.extra.START_CALL_WITH_SPEAKERPHONE", true)
        runCatching { startActivity(call) }.onFailure { openDialer() }
        finish()
    }

    private fun openDialer() {
        runCatching { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(target.value)}"))) }
        finish()
    }

    override fun onDestroy() {
        speechInput?.stop(); speechInput = null
        tts?.stop(); tts?.shutdown(); tts = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_TARGET = "com.codehub.assistant.call_target"
        const val EXTRA_HANDS_FREE = "com.codehub.assistant.call_hands_free"
        const val EXTRA_SPEAKERPHONE = "com.codehub.assistant.call_speakerphone"
    }
}
