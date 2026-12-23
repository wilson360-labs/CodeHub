package com.codehub.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.telephony.SmsManager
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.text.Normalizer
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

/** Voice-confirmed SMS dispatch when authorized; otherwise prepares the system composer. */
class CodeAssistantMessageActivity : ComponentActivity() {
    private val target = mutableStateOf("")
    private val body = mutableStateOf("")
    private val choices = mutableStateOf<List<Pair<String, String>>>(emptyList())
    private val status = mutableStateOf("")
    private var handsFree = false
    private var tts: TextToSpeech? = null
    private var speechInput: AssistantSpeechInput? = null
    private var ttsReady = false
    private var speechRetries = 0
    private val contactsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) resolveContact() else {
            status.value = "Sin permiso de Contactos; di un número para continuar."
            if (handsFree) speakAndListen(status.value)
        }
    }
    private val smsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && handsFree) sendConfirmedSms() else if (!granted) openComposer()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        target.value = intent.getStringExtra(EXTRA_TARGET).orEmpty()
        body.value = intent.getStringExtra(EXTRA_BODY).orEmpty()
        handsFree = intent.getBooleanExtra(EXTRA_HANDS_FREE, false)
        if (handsFree) tts = TextToSpeech(this) { result ->
            ttsReady = result == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = java.util.Locale("es", "GT")
                tts?.voices.orEmpty().firstOrNull { it.locale.language == "es" && !it.isNetworkConnectionRequired }?.let { tts?.voice = it }
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onError(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) { if (utteranceId == "sms-follow-up") Handler(Looper.getMainLooper()).post { listenForNumber() } }
                })
            }
        }
        if (target.value.any(Char::isLetter)) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) resolveContact()
            else if (handsFree) speakAndListen("Di el número del destinatario, o concede Contactos para buscar su nombre.")
            else contactsPermission.launch(Manifest.permission.READ_CONTACTS)
        } else if (handsFree) {
            sendConfirmedSms()
        }
        setContent {
            CodeAssistantTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Preparar mensaje", style = MaterialTheme.typography.headlineSmall)
                        Text("En manos libres se solicita confirmación por voz y se usa SEND_SMS si está concedido; en modo normal queda como borrador.")
                        if (status.value.isNotBlank()) Text(status.value)
                        choices.value.forEach { (name, number) ->
                            OutlinedButton(onClick = { target.value = number }, modifier = Modifier.fillMaxWidth()) { Text("$name · $number") }
                        }
                        OutlinedTextField(value = target.value, onValueChange = { target.value = it }, label = { Text("Contacto o número") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = body.value, onValueChange = { body.value = it }, label = { Text("Mensaje") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                        Button(onClick = ::openComposer, modifier = Modifier.fillMaxWidth(), enabled = target.value.isNotBlank() && body.value.isNotBlank()) { Text("Abrir borrador en Mensajes") }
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
        val targetName = normalize(target.value)
        val precise = found.filter { (name, _) -> normalize(name).contains(targetName) || targetName.contains(normalize(name)) }
        choices.value = (if (precise.isNotEmpty()) precise else found).distinctBy { it.second }
        status.value = if (choices.value.size > 1) "Encontré varias coincidencias; elige el número." else if (choices.value.isEmpty()) "No encontré el contacto. Puedes escribir un número." else "Contacto encontrado. Revisa el número antes de abrir Mensajes."
        if (choices.value.size == 1) {
            target.value = choices.value.single().second
            if (handsFree) sendConfirmedSms()
        } else if (handsFree && choices.value.size > 1) speakAndListen("Encontré varios números. Di el nombre o los últimos cuatro dígitos.")
        else if (handsFree) speakAndListen("No encontré el contacto. Di el número de teléfono.")
    }

    private fun sendConfirmedSms() {
        if (target.value.isBlank() || body.value.isBlank()) { status.value = "Falta el destinatario o el mensaje."; openComposer(); return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            smsPermission.launch(Manifest.permission.SEND_SMS)
            return
        }
        runCatching {
            val manager = SmsManager.getDefault()
            val parts = manager.divideMessage(body.value)
            if (parts.size > 1) manager.sendMultipartTextMessage(target.value, null, parts, null, null)
            else manager.sendTextMessage(target.value, null, body.value, null, null)
        }.onSuccess {
            status.value = "Android aceptó la solicitud de SMS. La red móvil todavía debe confirmar la entrega."
            tts?.speak("Android aceptó el envío del mensaje", TextToSpeech.QUEUE_FLUSH, null, "sms-sent")
            Handler(Looper.getMainLooper()).postDelayed({ finish() }, 1_200)
        }.onFailure {
            status.value = "No se pudo enviar directamente. Abro el borrador para que lo revises."
            openComposer()
        }
    }

    private fun speakAndListen(question: String) {
        status.value = question
        if (ttsReady && tts?.voice?.isNetworkConnectionRequired == false) tts?.speak(question, TextToSpeech.QUEUE_FLUSH, null, "sms-follow-up")
        else listenForNumber()
    }

    private fun listenForNumber() {
        if (isFinishing || isDestroyed || speechInput != null) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { status.value = "No hay un reconocedor de voz disponible; usa el campo de teléfono."; return }
        val local = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
        speechInput = AssistantSpeechInput(this, object : AssistantSpeechInput.Listener {
            override fun onReady() = Unit
            override fun onLevel(level: Float) = Unit
            override fun onPartial(text: String) { status.value = text }
            override fun onLanguageRetry(language: String) = Unit
            override fun onResult(text: String) {
                speechInput = null; speechRetries = 0
                val digits = text.filter(Char::isDigit)
                val matches = choices.value.filter { (name, number) -> normalize(name).contains(normalize(text)) || normalize(text).contains(normalize(name)) || (digits.length >= 4 && number.filter(Char::isDigit).endsWith(digits.takeLast(4))) }
                if (matches.size == 1) { target.value = matches.single().second; sendConfirmedSms() }
                else if (choices.value.isEmpty() && digits.length >= 7) { target.value = digits; sendConfirmedSms() }
                else speakAndListen("No identifiqué un destinatario único. Di el nombre o los últimos cuatro dígitos.")
            }
            override fun onError(code: Int, explanation: String) {
                speechInput = null
                if (code in setOf(SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT) && speechRetries++ < 2) Handler(Looper.getMainLooper()).postDelayed({ listenForNumber() }, 450)
                else status.value = explanation
            }
        }).also { it.start(local) }
    }

    private fun normalize(value: String): String = Normalizer.normalize(value.lowercase().trim(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").replace(Regex("[^a-z0-9]+"), " ").trim()

    private fun openComposer() {
        val action = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(target.value)}")).putExtra("sms_body", body.value)
        runCatching { startActivity(action) }.onFailure { status.value = "No hay una app de mensajes disponible." }
    }

    override fun onDestroy() {
        speechInput?.stop(); speechInput = null
        tts?.stop(); tts?.shutdown(); tts = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_TARGET = "com.codehub.assistant.message_target"
        const val EXTRA_BODY = "com.codehub.assistant.message_body"
        const val EXTRA_HANDS_FREE = "com.codehub.assistant.message_hands_free"
    }
}
