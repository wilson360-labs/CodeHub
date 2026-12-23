package com.codehub.assistant

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

class MicrophonePermissionActivity : ComponentActivity() {
    private val requestMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        setContent { PermissionResult(granted) { finish() } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        setContent {
            PermissionResult(granted, onContinue = {
                if (granted) finish() else requestMic.launch(Manifest.permission.RECORD_AUDIO)
            })
        }
    }
}

@androidx.compose.runtime.Composable
private fun PermissionResult(granted: Boolean, onContinue: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Permiso de micrófono", style = MaterialTheme.typography.headlineSmall)
            Text(if (granted) "Permiso concedido. Vuelve a Code Assistant y toca el micrófono para iniciar la escucha." else "Code Assistant solo usa el micrófono cuando tocas el botón de voz.")
            Button(onClick = onContinue) { Text(if (granted) "Volver" else "Continuar") }
        }
    }
}
