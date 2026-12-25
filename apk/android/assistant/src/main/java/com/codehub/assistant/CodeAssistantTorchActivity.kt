package com.codehub.assistant

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Bundle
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

class CodeAssistantTorchActivity : ComponentActivity() {
    private val status = mutableStateOf("Linterna apagada")
    private var cameraId: String? = null
    private var requestedState: Boolean? = null
    private val requestCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) findCamera() else {
            status.value = "Sin permiso de cámara. No se cambió la linterna."
            finishAfterDelay()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedState = when {
            intent.hasExtra(EXTRA_TORCH_STATE) -> intent.getBooleanExtra(EXTRA_TORCH_STATE, false)
            intent.hasExtra(EXTRA_AUTO_TORCH) -> intent.getBooleanExtra(EXTRA_AUTO_TORCH, false)
            else -> null
        }
        val auto = requestedState != null
        if (auto) {
            // Headless path: apply and exit quickly.
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) findCamera()
            else requestCamera.launch(Manifest.permission.CAMERA)
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) findCamera()
        else requestCamera.launch(Manifest.permission.CAMERA)
        setContent {
            CodeAssistantTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("Linterna", style = MaterialTheme.typography.headlineSmall)
                        Text(status.value)
                        Button(onClick = { setTorch(true) }, modifier = Modifier.fillMaxWidth()) { Text("Encender") }
                        OutlinedButton(onClick = { setTorch(false) }, modifier = Modifier.fillMaxWidth()) { Text("Apagar") }
                        OutlinedButton(onClick = { finish() }, modifier = Modifier.fillMaxWidth()) { Text("Cerrar") }
                    }
                }
            }
        }
    }

    private fun findCamera() {
        runCatching {
            val manager = getSystemService(CameraManager::class.java)
            cameraId = manager.cameraIdList.firstOrNull { id ->
                val chars = manager.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    (chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK ||
                        chars.get(CameraCharacteristics.LENS_FACING) == null)
            } ?: manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            status.value = if (cameraId == null) "Este dispositivo no informa una linterna compatible." else "Linterna lista."
            val desired = requestedState
            if (desired != null && cameraId != null) {
                manager.setTorchMode(cameraId!!, desired)
                status.value = if (desired) "Android aceptó encender la linterna." else "Android aceptó apagar la linterna."
                requestedState = null
                finishAfterDelay()
            }
        }.onFailure {
            status.value = "Android no permitió consultar/cambiar la linterna."
            if (requestedState != null) finishAfterDelay()
        }
    }

    private fun setTorch(enabled: Boolean) {
        val id = cameraId ?: return
        runCatching { getSystemService(CameraManager::class.java).setTorchMode(id, enabled) }
            .onSuccess { status.value = if (enabled) "Linterna encendida" else "Linterna apagada" }
            .onFailure { status.value = "Android no pudo cambiar la linterna." }
    }

    private fun finishAfterDelay() {
        android.os.Handler(mainLooper).postDelayed({ if (!isFinishing) finish() }, 250L)
    }

    companion object {
        const val EXTRA_TORCH_STATE = "com.codehub.assistant.torch_state"
        const val EXTRA_AUTO_TORCH = "com.codehub.assistant.torch_enabled" // compat
    }
}
