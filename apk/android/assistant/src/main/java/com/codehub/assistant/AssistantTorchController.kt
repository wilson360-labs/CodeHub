package com.codehub.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

internal object AssistantTorchController {
    @Volatile private var torchOn: Boolean = false
    @Volatile private var callbackRegistered: Boolean = false
    private val lock = Any()
    private val callback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                torchOn = enabled
            }
        }
    } else null

    fun isTorchOn(): Boolean = torchOn

    private fun ensureCallback(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        synchronized(lock) {
            if (callbackRegistered) return
            val manager = context.applicationContext.getSystemService(CameraManager::class.java) ?: return
            runCatching {
                manager.registerTorchCallback(callback!!, Handler(Looper.getMainLooper()))
                callbackRegistered = true
            }
        }
    }

    private fun resolveRearCameraWithFlash(manager: CameraManager): String? {
        return manager.cameraIdList.firstOrNull { id ->
            val chars = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: return@firstOrNull false
            val facing = chars.get(CameraCharacteristics.LENS_FACING)
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            hasFlash && (facing == CameraCharacteristics.LENS_FACING_BACK || facing == null)
        } ?: manager.cameraIdList.firstOrNull { id ->
            runCatching { manager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }.getOrDefault(false)
        }
    }

    private fun canUseCameraDirectly(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }

    private fun launchTorchActivity(context: Context, enabled: Boolean): AssistantExecutionResult {
        val intent = Intent(context, CodeAssistantTorchActivity::class.java)
            .putExtra(CodeAssistantTorchActivity.EXTRA_TORCH_STATE, enabled)
            .putExtra(CodeAssistantTorchActivity.EXTRA_AUTO_TORCH, enabled)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            AssistantExecutionResult(true, if (enabled) "Solicité encender la linterna." else "Solicité apagar la linterna.")
        }.getOrElse {
            AssistantExecutionResult(false, "No pude abrir el control de linterna: ${it.message ?: "error"}")
        }
    }

    fun turnOn(context: Context): AssistantExecutionResult = setTorch(context, true)

    fun turnOff(context: Context): AssistantExecutionResult = setTorch(context, false)

    fun toggle(context: Context): AssistantExecutionResult {
        ensureCallback(context)
        return setTorch(context, !torchOn)
    }

    fun set(context: Context, enabled: Boolean): AssistantExecutionResult = setTorch(context, enabled)

    @Synchronized
    private fun setTorch(context: Context, enabled: Boolean): AssistantExecutionResult {
        ensureCallback(context)
        if (!canUseCameraDirectly(context)) {
            return AssistantExecutionResult(false, "Falta permiso de cámara para controlar la linterna.")
        }
        return runCatching {
            val manager = context.applicationContext.getSystemService(CameraManager::class.java)
                ?: return AssistantExecutionResult(false, "Android no expuso CameraManager.")
            val id = resolveRearCameraWithFlash(manager)
                ?: return AssistantExecutionResult(false, "El dispositivo no informó una linterna trasera disponible.")
            manager.setTorchMode(id, enabled)
            torchOn = enabled
            AssistantExecutionResult(true, if (enabled) "Android aceptó encender la linterna." else "Android aceptó apagar la linterna.")
        }.getOrElse { error ->
            // If direct call fails and caller likely has no foreground camera access, try activity fallback.
            if (enabled == torchOn) {
                AssistantExecutionResult(true, if (enabled) "La linterna ya estaba encendida." else "La linterna ya estaba apagada.")
            } else {
                val fallback = launchTorchActivity(context, enabled)
                if (fallback.success) fallback else AssistantExecutionResult(false, "Android no confirmó el cambio de linterna: ${error.message ?: "error"}")
            }
        }
    }
}
