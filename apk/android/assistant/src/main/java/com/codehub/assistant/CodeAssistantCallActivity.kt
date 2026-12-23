package com.codehub.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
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

/** Contacts are read only after an explicit grant. A separate tap confirms every call. */
class CodeAssistantCallActivity : ComponentActivity() {
    private val target = mutableStateOf("")
    private val options = mutableStateOf<List<Pair<String, String>>>(emptyList())
    private val status = mutableStateOf("")
    private val showConfirm = mutableStateOf(false)
    private val contactsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) resolveContact() else status.value = "No se concedió Contactos. Escribe el número o abre el marcador."
    }
    private val callPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) placeConfirmedCall() else openDialer()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        target.value = intent.getStringExtra(EXTRA_TARGET).orEmpty()
        if (target.value.any(Char::isLetter)) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) resolveContact()
            else contactsPermission.launch(Manifest.permission.READ_CONTACTS)
        } else {
            options.value = listOf(target.value to target.value)
            showConfirm.value = true
        }
        setContent {
            CodeAssistantTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Confirmar llamada", style = MaterialTheme.typography.headlineSmall)
                        Text("Code Assistant no llama en segundo plano. Elige el contacto y confirma aquí; si no hay permiso, se abrirá el marcador.")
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
        options.value = found.distinctBy { it.second }
        status.value = when (options.value.size) {
            0 -> "No encontré ese contacto. Escribe un número para abrir el marcador."
            1 -> "Encontré un contacto. Revisa el número y confirma la llamada."
            else -> "Encontré varias coincidencias. Elige a cuál quieres llamar."
        }
        if (options.value.size == 1) { target.value = options.value.single().second; showConfirm.value = true }
    }

    private fun confirmCall() {
        if (target.value.isBlank() || PhoneNumberUtils.isEmergencyNumber(target.value)) { openDialer(); return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) placeConfirmedCall()
        else callPermission.launch(Manifest.permission.CALL_PHONE)
    }

    private fun placeConfirmedCall() {
        if (PhoneNumberUtils.isEmergencyNumber(target.value)) { openDialer(); return }
        runCatching { startActivity(Intent(Intent.ACTION_CALL, Uri.parse("tel:${Uri.encode(target.value)}"))) }.onFailure { openDialer() }
        finish()
    }

    private fun openDialer() {
        runCatching { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(target.value)}"))) }
        finish()
    }

    companion object { const val EXTRA_TARGET = "com.codehub.assistant.call_target" }
}
