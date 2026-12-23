package com.codehub.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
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

/** Prepares an SMS only. The user's messaging app owns review and sending. */
class CodeAssistantMessageActivity : ComponentActivity() {
    private val target = mutableStateOf("")
    private val body = mutableStateOf("")
    private val choices = mutableStateOf<List<Pair<String, String>>>(emptyList())
    private val status = mutableStateOf("")
    private val contactsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) resolveContact() else status.value = "Sin permiso de Contactos; escribe un número para continuar."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        target.value = intent.getStringExtra(EXTRA_TARGET).orEmpty()
        body.value = intent.getStringExtra(EXTRA_BODY).orEmpty()
        if (target.value.any(Char::isLetter)) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) resolveContact()
            else contactsPermission.launch(Manifest.permission.READ_CONTACTS)
        }
        setContent {
            CodeAssistantTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Preparar mensaje", style = MaterialTheme.typography.headlineSmall)
                        Text("El mensaje no se envía hasta que lo revises y pulses Enviar en tu app de mensajes.")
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
        choices.value = found.distinctBy { it.second }
        status.value = if (choices.value.size > 1) "Encontré varias coincidencias; elige el número." else if (choices.value.isEmpty()) "No encontré el contacto. Puedes escribir un número." else "Contacto encontrado. Revisa el número antes de abrir Mensajes."
        if (choices.value.size == 1) target.value = choices.value.single().second
    }

    private fun openComposer() {
        val action = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(target.value)}")).putExtra("sms_body", body.value)
        runCatching { startActivity(action) }.onFailure { status.value = "No hay una app de mensajes disponible." }
    }

    companion object {
        const val EXTRA_TARGET = "com.codehub.assistant.message_target"
        const val EXTRA_BODY = "com.codehub.assistant.message_body"
    }
}
