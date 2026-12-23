package com.codehub.assistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import androidx.core.content.ContextCompat

internal object AssistantTorchController {
    fun set(context: Context, enabled: Boolean): AssistantExecutionResult {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            return AssistantExecutionResult(false, "Falta permiso de cámara para controlar la linterna.")
        return runCatching {
            val manager = context.getSystemService(CameraManager::class.java)
            val id = manager.cameraIdList.firstOrNull { manager.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
                ?: return AssistantExecutionResult(false, "El dispositivo no informó una linterna disponible.")
            manager.setTorchMode(id, enabled)
            AssistantExecutionResult(true, if (enabled) "Android aceptó encender la linterna." else "Android aceptó apagar la linterna.")
        }.getOrElse { AssistantExecutionResult(false, "Android no confirmó el cambio de linterna.") }
    }
}
