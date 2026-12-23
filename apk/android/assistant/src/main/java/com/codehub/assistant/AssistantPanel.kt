package com.codehub.assistant

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.isSystemInDarkTheme

@Composable
internal fun CodeAssistantTheme(content: @Composable () -> Unit) {
    val accent = Color(0xFF73D6A1)
    val dark = darkColorScheme(primary = accent, secondary = accent)
    val light = lightColorScheme(primary = Color(0xFF176B43), secondary = Color(0xFF176B43))
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light, content = content)
}

internal enum class AssistantPhase { READY, LISTENING, THINKING, CONFIRMING, EXECUTING, ERROR }

@Composable
internal fun AssistantPanel(
    phase: AssistantPhase,
    transcript: String,
    message: String,
    onTranscriptChange: (String) -> Unit,
    onListen: () -> Unit,
    onRun: () -> Unit,
    onSpeak: () -> Unit,
) {
    var input by remember(transcript) { mutableStateOf(transcript) }
    val accent = Color(0xFF73D6A1)
    val pulse by rememberInfiniteTransition(label = "assistant-pulse").animateFloat(
        initialValue = 1f,
        targetValue = if (phase == AssistantPhase.LISTENING || phase == AssistantPhase.THINKING) 1.08f else 1f,
        animationSpec = infiniteRepeatable(tween(720), RepeatMode.Reverse),
        label = "assistant-pulse-scale",
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        shadowElevation = 18.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 14.dp, bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).size(width = 38.dp, height = 4.dp).background(Color.Gray.copy(alpha = .45f), CircleShape))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier.size(48.dp).scale(pulse).background(accent.copy(alpha = .15f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (phase == AssistantPhase.LISTENING) "●" else "✦", color = accent, fontSize = 24.sp)
                }
                Column(Modifier.weight(1f)) {
                    Text("Code Assistant", fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
                    AnimatedContent(phase, label = "assistant-phase") { current ->
                        Text(current.label, color = if (current == AssistantPhase.ERROR) Color(0xFFFF8A80) else accent, fontSize = 13.sp)
                    }
                }
                TextButtonSimple(label = "🎙", onClick = onListen, enabled = phase != AssistantPhase.EXECUTING)
            }

            BasicTextField(
                value = input,
                onValueChange = { input = it; onTranscriptChange(it) },
                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .62f), RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 15.dp),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(accent),
                decorationBox = { inner ->
                    Box {
                        if (input.isBlank()) Text("Escribe una orden o toca el micrófono", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        inner()
                    }
                },
            )

            if (message.isNotBlank()) {
                Text(message, modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .4f), RoundedCornerShape(14.dp)).padding(14.dp), fontSize = 14.sp)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = onRun,
                    modifier = Modifier.weight(1f).height(52.dp),
                    enabled = input.isNotBlank() && phase != AssistantPhase.LISTENING && phase != AssistantPhase.EXECUTING,
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF102219)),
                ) { Text("Ejecutar orden", fontWeight = FontWeight.SemiBold) }
                TextButtonSimple("🔊", onSpeak, enabled = message.isNotBlank())
            }
        }
    }
}

@Composable
private fun TextButtonSimple(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
        modifier = Modifier.size(50.dp).alpha(if (enabled) 1f else .5f),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
    ) { Text(label, fontSize = 20.sp) }
}

private val AssistantPhase.label: String
    get() = when (this) {
        AssistantPhase.READY -> "Listo cuando tú lo invoques"
        AssistantPhase.LISTENING -> "Escuchando · español"
        AssistantPhase.THINKING -> "Entendiendo la orden"
        AssistantPhase.CONFIRMING -> "Requiere tu confirmación"
        AssistantPhase.EXECUTING -> "Ejecutando"
        AssistantPhase.ERROR -> "No se completó"
    }
