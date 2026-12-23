package com.codehub.assistant

import android.app.role.RoleManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class CodeAssistantSettingsActivity : ComponentActivity() {
    private val status = mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status.value = if (isAssistantSelected()) "Code Assistant está seleccionado como asistente." else "Selecciona Code Assistant para invocarlo desde el sistema."
        setContent {
            MaterialTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    SettingsContent(
                        status = status.value,
                        onChoose = ::chooseAssistant,
                        onVoiceSettings = { openSettings(Settings.ACTION_VOICE_INPUT_SETTINGS) },
                    )
                }
            }
        }
    }

    private fun isAssistantSelected(): Boolean = Build.VERSION.SDK_INT >= 29 && runCatching {
        getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
    }.getOrDefault(false)

    private fun chooseAssistant() {
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = getSystemService(RoleManager::class.java)
            if (roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT), REQUEST_ASSISTANT_ROLE)
                return
            }
        }
        openSettings(Settings.ACTION_VOICE_INPUT_SETTINGS)
        status.value = "En algunos fabricantes debes elegir Code Assistant en Asistencia y entrada por voz."
    }

    @Deprecated("Role result uses the platform activity result contract for broad API compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_ASSISTANT_ROLE) {
            status.value = if (isAssistantSelected()) "Code Assistant está seleccionado como asistente." else "No se cambió el asistente predeterminado. Puedes intentarlo de nuevo en Ajustes."
        }
    }

    private fun openSettings(action: String) {
        runCatching { startActivity(Intent(action)) }
            .onFailure { status.value = "No pude abrir esa pantalla de Ajustes en este dispositivo." }
    }

    private companion object { const val REQUEST_ASSISTANT_ROLE = 41 }
}

@Composable
private fun SettingsContent(status: String, onChoose: () -> Unit, onVoiceSettings: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Code Assistant", style = MaterialTheme.typography.headlineMedium)
        Text("Asistente local para voz, texto y acciones permitidas. El micrófono solo se solicita al tocarlo.")
        Text(status)
        Button(onClick = onChoose) { Text("Elegir asistente predeterminado") }
        Button(onClick = onVoiceSettings) { Text("Abrir Ajustes de voz") }
        Text("El acceso con el botón de encendido o inicio depende del fabricante. Configúralo en los ajustes de botones o gestos del teléfono.")
    }
}
