package com.codehub.assistant

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.asImageBitmap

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
    inputLevel: Float = 0f,
    transcript: String,
    message: String,
    onTranscriptChange: (String) -> Unit,
    onListen: () -> Unit,
    onRun: () -> Unit,
    onSpeak: () -> Unit,
    routines: List<AssistantRoutine> = emptyList(),
    onSaveRoutine: (String) -> Unit = {},
    onRunRoutine: (String) -> Unit = {},
    onDeleteRoutine: (Long) -> Unit = {},
    onEditRoutine: (AssistantRoutine) -> Unit = {},
    onConfigureAssistant: () -> Unit = {},
    screenshot: Bitmap? = null,
    onUseScreenCrop: (RectF) -> Unit = {},
    onUseCloud: () -> Unit = {},
    showCloudAction: Boolean = false,
    showVoiceSetupAction: Boolean = false,
    systemStatus: AssistantSystemStatus? = null,
    onPrepareOfflineVoice: () -> Unit = {},
) {
    var input by remember(transcript) { mutableStateOf(transcript) }
    val accent = Color(0xFF73D6A1)
    val pulse by rememberInfiniteTransition(label = "assistant-pulse").animateFloat(
        initialValue = 1f,
        targetValue = if (phase == AssistantPhase.LISTENING || phase == AssistantPhase.THINKING) 1.08f else 1f,
        animationSpec = infiniteRepeatable(tween(720), RepeatMode.Reverse),
        label = "assistant-pulse-scale",
    )
    var cropStart by remember(screenshot) { mutableStateOf<Offset?>(null) }
    var cropEnd by remember(screenshot) { mutableStateOf<Offset?>(null) }
    var cropSize by remember(screenshot) { mutableStateOf(IntSize.Zero) }
    var editingRoutine by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        shadowElevation = 18.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState())
                .padding(start = 22.dp, end = 22.dp, top = 14.dp, bottom = 26.dp),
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
                Button(
                    onClick = onListen,
                    enabled = phase != AssistantPhase.EXECUTING,
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accent.copy(alpha = .16f), contentColor = accent),
                ) {
                    Text(
                        when (phase) {
                            AssistantPhase.LISTENING -> "Detener"
                            AssistantPhase.CONFIRMING -> "Permitir y hablar"
                            else -> "Hablar"
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            systemStatus?.let { state ->
                Text(state.summary, color = if (state.selectedAsAssistant && state.microphone) accent else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            }

            if (phase == AssistantPhase.LISTENING) {
                Surface(color = accent.copy(alpha = .12f), shape = RoundedCornerShape(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        repeat(5) { index ->
                            val height = (6f + inputLevel * (12f + (index % 3) * 5f)).dp
                            Box(Modifier.width(4.dp).height(height).background(accent, CircleShape))
                        }
                        Column {
                            Text("Te escucho", fontWeight = FontWeight.SemiBold, color = accent)
                            Text("Habla con naturalidad; al terminar prepararé la tarea.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (phase == AssistantPhase.THINKING || phase == AssistantPhase.EXECUTING) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = accent)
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
            if (showVoiceSetupAction) {
                OutlinedButton(onClick = onPrepareOfflineVoice, modifier = Modifier.fillMaxWidth()) {
                    Text("Preparar voz local en Ajustes")
                }
            }
            if (phase == AssistantPhase.ERROR && showCloudAction) {
                OutlinedButton(onClick = onUseCloud, modifier = Modifier.fillMaxWidth()) {
                    Text("Enviar petición a la nube de CodeHub")
                }
                Text("Solo se envía al tocar el botón. Si hay una captura, se envía el recorte seleccionado a CodeHub y Gemini; no se guarda en el teléfono.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (screenshot != null) {
                Text("Captura temporal · arrastra para elegir un área", color = accent, fontSize = 13.sp)
                Box(Modifier.fillMaxWidth().height(190.dp).onSizeChanged { cropSize = it }
                    .pointerInput(screenshot) {
                        detectDragGestures(
                            onDragStart = { cropStart = it; cropEnd = it },
                            onDrag = { change, _ -> cropEnd = change.position; change.consume() },
                        )
                    }) {
                    Image(bitmap = screenshot.asImageBitmap(), contentDescription = "Captura temporal para seleccionar un área", modifier = Modifier.fillMaxWidth().height(190.dp), contentScale = androidx.compose.ui.layout.ContentScale.FillBounds)
                    val start = cropStart
                    val end = cropEnd
                    if (start != null && end != null) Canvas(Modifier.fillMaxWidth().height(190.dp)) {
                        val left = minOf(start.x, end.x).coerceIn(0f, size.width)
                        val top = minOf(start.y, end.y).coerceIn(0f, size.height)
                        drawRect(Color(0x5573D6A1), topLeft = Offset(left, top), size = androidx.compose.ui.geometry.Size(kotlin.math.abs(end.x - start.x), kotlin.math.abs(end.y - start.y)))
                        drawRect(Color(0xFF73D6A1), topLeft = Offset(left, top), size = androidx.compose.ui.geometry.Size(kotlin.math.abs(end.x - start.x), kotlin.math.abs(end.y - start.y)), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.dp.toPx()))
                    }
                }
                OutlinedButton(onClick = {
                    if (cropSize.width > 0 && cropSize.height > 0) {
                        val start = cropStart ?: Offset.Zero
                        val end = cropEnd ?: Offset(cropSize.width.toFloat(), cropSize.height.toFloat())
                        onUseScreenCrop(RectF(
                            minOf(start.x, end.x) / cropSize.width,
                            minOf(start.y, end.y) / cropSize.height,
                            maxOf(start.x, end.x) / cropSize.width,
                            maxOf(start.y, end.y) / cropSize.height,
                        ))
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Preguntar sobre el área seleccionada") }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = onRun,
                    modifier = Modifier.weight(1f).height(52.dp),
                    enabled = input.isNotBlank() && phase != AssistantPhase.LISTENING && phase != AssistantPhase.EXECUTING,
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF102219)),
                ) { Text(if (phase == AssistantPhase.CONFIRMING && message.contains("CONFIRMAR LLAMADA:")) "Confirmar" else "Ejecutar orden", fontWeight = FontWeight.SemiBold) }
                TextButtonSimple("🔊", onSpeak, enabled = message.isNotBlank())
            }
            OutlinedButton(onClick = onConfigureAssistant, modifier = Modifier.fillMaxWidth()) {
                Text("Configurar como asistente predeterminado")
            }
            if (transcript.isBlank()) {
                Text("Rutinas sugeridas", fontWeight = FontWeight.SemiBold, color = accent)
                routineSuggestions.forEach { suggestion ->
                    OutlinedButton(onClick = { onRunRoutine(suggestion.command) }, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(suggestion.title, fontWeight = FontWeight.SemiBold)
                            Text(suggestion.command.replace("; ", " · "), fontSize = 11.sp)
                        }
                    }
                }
            }
            if (transcript.isNotBlank()) {
                Text("Para varios pasos usa punto y coma, saltos de línea o «y luego».", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { onSaveRoutine(transcript); editingRoutine = false }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (editingRoutine) "Guardar cambios de rutina" else "Guardar esta orden como rutina")
                }
            }
            if (routines.isNotEmpty()) {
                Text("Mis rutinas", fontWeight = FontWeight.SemiBold, color = accent)
                routines.take(8).forEach { routine ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { onRunRoutine(routine.command) }, modifier = Modifier.weight(1f)) {
                            Text(routine.name, maxLines = 1)
                        }
                        androidx.compose.material3.TextButton(onClick = { onEditRoutine(routine); editingRoutine = true }) { Text("Editar") }
                        androidx.compose.material3.TextButton(onClick = { onDeleteRoutine(routine.id) }) { Text("Borrar") }
                    }
                }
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
