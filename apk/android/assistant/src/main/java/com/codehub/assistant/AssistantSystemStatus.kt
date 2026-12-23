package com.codehub.assistant

import android.Manifest
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import androidx.core.content.ContextCompat

data class AssistantSystemStatus(
    val selectedAsAssistant: Boolean,
    val microphone: Boolean,
    val contacts: Boolean,
    val calls: Boolean,
    val sms: Boolean,
    val camera: Boolean,
    val writeSettings: Boolean,
    val codeService: Boolean,
    val accessibility: Boolean,
) {
    val summary: String get() = buildList {
        if (!selectedAsAssistant) add("asistente del sistema")
        if (!microphone) add("micrófono")
        if (!contacts) add("contactos")
        if (!calls) add("llamadas")
        if (!sms) add("SMS")
        if (!camera) add("cámara/linterna")
        if (!writeSettings) add("modificar ajustes")
        if (!codeService) add("CodeService")
        if (!accessibility) add("Accesibilidad opcional")
    }.let { missing -> if (missing.isEmpty()) "Asistente configurado · permisos listos" else "Revisa: ${missing.joinToString(", ")}" }

    companion object {
        fun inspect(context: Context): AssistantSystemStatus {
            val app = context.applicationContext
            fun granted(permission: String) = ContextCompat.checkSelfPermission(app, permission) == PackageManager.PERMISSION_GRANTED
            val component = ComponentName(app, CodeAssistantVoiceInteractionService::class.java)
            val selected = runCatching {
                (VoiceInteractionService.isActiveService(app, component)) ||
                    (Build.VERSION.SDK_INT >= 29 && app.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)) ||
                    Settings.Secure.getString(app.contentResolver, Settings.Secure.ASSISTANT) == component.flattenToString() ||
                    Settings.Secure.getString(app.contentResolver, "voice_interaction_service") == component.flattenToString()
            }.getOrDefault(false)
            val enabled = Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val accessibility = enabled.split(':').any { it.equals(ComponentName(app, AssistantAutomationService::class.java).flattenToString(), true) }
            val gateway = AssistantGatewayRegistry.gateway
            return AssistantSystemStatus(
                selected, granted(Manifest.permission.RECORD_AUDIO), granted(Manifest.permission.READ_CONTACTS),
                granted(Manifest.permission.CALL_PHONE), granted(Manifest.permission.SEND_SMS), granted(Manifest.permission.CAMERA),
                Build.VERSION.SDK_INT < 23 || Settings.System.canWrite(app),
                runCatching { gateway?.isCodeSuAuthorized() == true }.getOrDefault(false), accessibility,
            )
        }
    }
}
