package com.codehub.assistant

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class CodeAssistantSettingsActivity : ComponentActivity() {
    private val status = mutableStateOf("")
    private val offlineVoiceStatus = mutableStateOf("Comprueba qué paquetes locales de español anuncia Android.")
    private val systemStatus = mutableStateOf<AssistantSystemStatus?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status.value = if (isAssistantSelected()) "Code Assistant está seleccionado como asistente." else "Selecciona Code Assistant para invocarlo desde el sistema."
        setContent {
            MaterialTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    SettingsContent(
                        status = status.value,
                        offlineVoiceStatus = offlineVoiceStatus.value,
                        systemStatus = systemStatus.value,
                        onChoose = ::chooseAssistant,
                        onVoiceSettings = { openSettings(Settings.ACTION_VOICE_INPUT_SETTINGS) },
                        onAccessibilitySettings = { openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS) },
                        onAppSettings = ::openAppSettings,
                        onWriteSettings = ::openWriteSettings,
                        onPrepareOfflineVoice = ::prepareOfflineVoice,
                    )
                }
            }
        }
        if (intent.getBooleanExtra(EXTRA_PREPARE_OFFLINE_VOICE, false)) prepareOfflineVoice()
    }

    override fun onResume() {
        super.onResume()
        systemStatus.value = AssistantSystemStatus.inspect(this)
        status.value = if (systemStatus.value?.selectedAsAssistant == true) {
            "Code Assistant está seleccionado. La pulsación del botón depende del ajuste de gestos del teléfono."
        } else {
            "Primero selecciona Code Assistant como asistente predeterminado."
        }
    }

    private fun isAssistantSelected(): Boolean = runCatching {
        val activeService = VoiceInteractionService.isActiveService(
            this,
            ComponentName(this, CodeAssistantVoiceInteractionService::class.java),
        )
        activeService || (Build.VERSION.SDK_INT >= 29 && getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT))
    }.getOrDefault(false)

    private fun prepareOfflineVoice() {
        offlineVoiceStatus.value = "Consultando el reconocedor local de Android…"
        OfflineSpeechModels.prepare(this) { offlineVoiceStatus.value = it }
    }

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

    private fun openAppSettings() {
        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null))) }
            .onFailure { status.value = "No pude abrir los permisos de CodeHub." }
    }

    private fun openWriteSettings() {
        if (Build.VERSION.SDK_INT < 23) return
        runCatching { startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, android.net.Uri.parse("package:$packageName"))) }
            .onFailure { status.value = "No pude abrir el permiso especial para modificar ajustes." }
    }

    companion object {
        const val EXTRA_PREPARE_OFFLINE_VOICE = "com.codehub.assistant.PREPARE_OFFLINE_VOICE"
        private const val REQUEST_ASSISTANT_ROLE = 41
    }
}

@Composable
private fun SettingsContent(
    status: String,
    offlineVoiceStatus: String,
    onChoose: () -> Unit,
    onVoiceSettings: () -> Unit,
    onAccessibilitySettings: () -> Unit,
    onAppSettings: () -> Unit,
    onWriteSettings: () -> Unit,
    onPrepareOfflineVoice: () -> Unit,
    systemStatus: AssistantSystemStatus?,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Code Assistant", style = MaterialTheme.typography.headlineMedium)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Estado del sistema", style = MaterialTheme.typography.titleMedium)
                Text(systemStatus?.summary ?: "Consultando permisos…", style = MaterialTheme.typography.bodyMedium)
                Text("Las llamadas, SMS y cámara pedirán permiso al usarse. Accesibilidad solo se activa si tú la habilitas.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = onAppSettings, modifier = Modifier.fillMaxWidth()) { Text("Abrir permisos de CodeHub") }
                if (systemStatus?.writeSettings == false) OutlinedButton(onClick = onWriteSettings, modifier = Modifier.fillMaxWidth()) { Text("Permitir ajustes del sistema") }
            }
        }
        Text("Invócalo desde los gestos del teléfono. Al abrirse, empezará a escuchar después de que concedas el micrófono.")
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(status, style = MaterialTheme.typography.titleSmall)
                Button(onClick = onChoose, modifier = Modifier.fillMaxWidth()) {
                    Text("Elegir asistente predeterminado")
                }
                OutlinedButton(onClick = onVoiceSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("Abrir selección de asistente y voz")
                }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Automatización opcional de pantalla", style = MaterialTheme.typography.titleMedium)
                Text("Solo se usa cuando pides tocar un control, escribir en el campo enfocado o desplazarte. Android requiere que la actives manualmente. Code Assistant evita campos de contraseña.")
                OutlinedButton(onClick = onAccessibilitySettings, modifier = Modifier.fillMaxWidth()) {
                    Text("Abrir Ajustes de accesibilidad")
                }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Voz y órdenes locales", style = MaterialTheme.typography.titleMedium)
                Text("El reconocimiento de voz y las órdenes compatibles funcionan sin un modelo generativo. Los modelos locales opcionales se conectan por un motor aislado.")
                Text(offlineVoiceStatus, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onPrepareOfflineVoice, modifier = Modifier.fillMaxWidth()) {
                    Text("Comprobar o descargar español local")
                }
                OutlinedButton(onClick = onVoiceSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("Abrir ajustes del proveedor de voz")
                }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Activarlo con un botón", style = MaterialTheme.typography.titleMedium)
                Text("1. Selecciona Code Assistant como asistente predeterminado arriba.")
                Text("2. En Samsung: Ajustes → Funciones avanzadas → Botón lateral → Mantener pulsado → Asistente digital. Si aparece el engrane, elige Code Assistant.")
                Text("3. En otros Android: busca en Ajustes ‘mantener pulsado el botón de encendido’, ‘gestos’ o ‘asistente digital’. Para Inicio, usa el gesto o la pulsación larga que ofrezca el fabricante.")
                Text("Android y el fabricante controlan esos botones. Si el dispositivo no ofrece Code Assistant en esa lista, la app no puede interceptar la tecla por su cuenta.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
