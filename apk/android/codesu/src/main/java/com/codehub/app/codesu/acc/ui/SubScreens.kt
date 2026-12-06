package com.codehub.app.codesu.acc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.codehub.app.codesu.acc.AppEntry
import com.codehub.app.codesu.acc.Backend
import com.codehub.app.codesu.acc.UiState
import com.codehub.app.codesu.acc.tr

@Composable
fun WhatToCleanScreen(
    ui: UiState,
    onCache: (Boolean) -> Unit,
    onJunk: (Boolean) -> Unit,
    onLeftover: (Boolean) -> Unit,
    onAll: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    SubScreen(tr("Qué limpiar", "What to clean"), onBack) {
        Panel {
            SwitchRow(
                tr("Caché de apps", "App cache"),
                tr("Caché interna y externa de cada app", "Internal and external cache of every app"),
                ui.cleanCache,
                onCache,
            )
            Hairline()
            SwitchRow(
                tr("Miniaturas y registros", "Thumbnails and logs"),
                tr("Miniaturas de la galería y registro del sistema", "Gallery thumbnails and the system log"),
                ui.cleanJunk,
                onJunk,
            )
            Hairline()
            SwitchRow(
                tr("Carpetas sobrantes", "Leftover folders"),
                tr(
                    "Borra carpetas de datos de apps desinstaladas. No se puede deshacer.",
                    "Deletes data folders of uninstalled apps. Can't be undone.",
                ),
                ui.cleanLeftover,
                onLeftover,
            )
        }
        Panel(Modifier.padding(top = 12.dp)) {
            SwitchRow(
                tr("Limpiar todas las apps", "Clean every app"),
                tr(
                    "Solo en modo accesibilidad. Quita el límite de 40 apps y el mínimo de 1 MB, así que tarda mucho más.",
                    "Accessibility mode only. Removes the limit of 40 apps and the 1 MB minimum, so it takes much longer.",
                ),
                ui.a11yAll,
                onAll,
            )
        }
        Text(
            tr(
                "El modo accesibilidad solo puede borrar la caché de apps. Lo demás necesita el servicio ADB o root.",
                "Accessibility mode can only clear app cache. The rest needs the ADB service or root.",
            ),
            style = AccType.small,
            color = Acc.colors.mute,
            modifier = Modifier.padding(top = 12.dp, start = 4.dp),
        )
    }
}

private const val GRANT_COMMAND =
    "adb shell pm grant com.codehub.app android.permission.WRITE_SECURE_SETTINGS"

@Composable
fun AccessScreen(ui: UiState, onChoose: (Backend) -> Unit, onOffAfter: (Boolean) -> Unit, onBack: () -> Unit) {
    val c = Acc.colors
    val clipboard = LocalClipboardManager.current
    val options = listOf(
        Backend.Auto to tr(
            "Prueba el servicio ADB, luego root y por último accesibilidad.",
            "Tries the ADB service, then root, then accessibility.",
        ),
        Backend.Shizuku to tr(
            "Rápido y silencioso. Necesita el servicio ADB activo.",
            "Fast and silent. Needs the ADB service running.",
        ),
        Backend.Root to tr("Rápido y silencioso. Necesita root.", "Fast and silent. Needs root."),
        Backend.Accessibility to tr(
            "Sin herramientas extra. Más lento y toma control de la pantalla.",
            "No extra tools. Slower, and it takes over the screen.",
        ),
    )
    SubScreen(tr("Método de acceso", "Access method"), onBack) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Panel {
                options.forEachIndexed { i, (backend, description) ->
                    if (i > 0) Hairline()
                    ListRow(backend.label, description, onClick = { onChoose(backend) }) {
                        RadioDot(ui.backend == backend)
                    }
                }
            }
            Text(
                text = ui.active?.let {
                    tr("Usando ${it.label} ahora mismo.", "Using ${it.label} right now.")
                } ?: tr("No hay nada disponible ahora mismo.", "Nothing is available right now."),
                style = AccType.small,
                color = c.mute,
                modifier = Modifier.padding(top = 12.dp, start = 4.dp),
            )

            Text(
                tr("Modo accesibilidad", "Accessibility mode"),
                style = AccType.smallMedium,
                color = c.mute,
                modifier = Modifier.padding(top = 24.dp, bottom = 8.dp, start = 4.dp),
            )
            Panel {
                SwitchRow(
                    tr("Apagarlo después de limpiar", "Turn it off after cleaning"),
                    tr(
                        "Apps bancarias como bKash pueden negarse a abrir mientras el servicio de accesibilidad está activo.",
                        "Banking apps such as bKash can refuse to run while an accessibility service is on.",
                    ),
                    ui.accessOffAfter,
                    onOffAfter,
                )
            }
            if (ui.canSecure) {
                Text(
                    tr(
                        "ACC activa el servicio solo para cada limpieza, así que únicamente corre mientras limpia.",
                        "ACC switches the service on by itself for each clean, so it only runs while cleaning.",
                    ),
                    style = AccType.small,
                    color = c.mute,
                    modifier = Modifier.padding(top = 12.dp, start = 4.dp),
                )
            } else {
                Text(
                    tr(
                        "Para que ACC lo active solo, ejecuta esto una vez desde una computadora con depuración USB:",
                        "To let ACC switch it on by itself, run this once from a computer with USB debugging:",
                    ),
                    style = AccType.small,
                    color = c.mute,
                    modifier = Modifier.padding(top = 12.dp, start = 4.dp),
                )
                Panel(Modifier.padding(top = 8.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        SelectionContainer {
                            Text(
                                GRANT_COMMAND,
                                style = AccType.small.copy(fontFamily = FontFamily.Monospace),
                                color = c.ink,
                            )
                        }
                        Row(Modifier.padding(top = 12.dp)) {
                            SmallButton(
                                tr("Copiar comando", "Copy command"),
                                { clipboard.setText(AnnotatedString(GRANT_COMMAND)) },
                                ghost = true,
                            )
                        }
                    }
                }
            }

            Text(
                tr("Diagnóstico", "Diagnostics"),
                style = AccType.smallMedium,
                color = c.mute,
                modifier = Modifier.padding(top = 24.dp, bottom = 8.dp, start = 4.dp),
            )
            Panel {
                val hasLog = ui.lastLog.isNotBlank()
                ListRow(
                    tr("Copiar último registro", "Copy last clean log"),
                    if (hasLog) tr("Pégalo en un reporte de error", "Paste it into a bug report")
                    else tr("Nada registrado todavía", "Nothing recorded yet"),
                    onClick = if (hasLog) ({ clipboard.setText(AnnotatedString(ui.lastLog)) }) else null,
                )
            }
        }
    }
}

@Composable
fun ScheduleScreen(
    ui: UiState,
    onToggle: (Boolean) -> Unit,
    onTime: (Int, Int) -> Unit,
    onRepeat: (String) -> Unit,
    onCustomDays: (Int) -> Unit,
    onBack: () -> Unit,
) {
    val c = Acc.colors
    var pickTime by remember { mutableStateOf(false) }
    val modes = listOf(
        Triple("daily", tr("Todos los días", "Every day"), null),
        Triple("weekly", tr("Cada semana", "Every week"), tr("Cada 7 días", "Every 7 days")),
        Triple("monthly", tr("Cada mes", "Every month"), tr("Cada 30 días", "Every 30 days")),
        Triple("custom", tr("Personalizado", "Custom"), tr("Cada ${ui.customDays} días", "Every ${ui.customDays} days")),
    )
    SubScreen(tr("Limpieza programada", "Scheduled cleaning"), onBack) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Panel {
                SwitchRow(
                    tr("Limpiar automáticamente", "Clean automatically"),
                    if (ui.scheduleOn) tr("Activada", "On") else tr("Apagada", "Off"),
                    ui.scheduleOn,
                    onToggle,
                )
            }

            Text(
                tr("Repetir", "Repeat"),
                style = AccType.smallMedium,
                color = c.mute,
                modifier = Modifier.padding(top = 24.dp, bottom = 8.dp, start = 4.dp),
            )
            Panel {
                modes.forEachIndexed { i, (mode, label, sub) ->
                    if (i > 0) Hairline()
                    ListRow(label, sub, onClick = { onRepeat(mode) }) { RadioDot(ui.repeatMode == mode) }
                }
                if (ui.repeatMode == "custom") {
                    Hairline()
                    DaysStepper(ui.customDays, onCustomDays)
                }
            }

            Panel(Modifier.padding(top = 12.dp)) {
                ListRow(tr("Hora", "Time"), onClick = { pickTime = true }) {
                    Text(formatTime(ui.hour, ui.minute), style = AccType.body, color = c.mute)
                }
            }
            Text(
                tr(
                    "La primera limpieza corre a las ${formatTime(ui.hour, ui.minute)} y luego se repite. " +
                        "Android puede retrasarla un poco para ahorrar batería.",
                    "The first clean runs at the next ${formatTime(ui.hour, ui.minute)}, then repeats. " +
                        "Android may delay it a little to save battery.",
                ),
                style = AccType.small,
                color = c.mute,
                modifier = Modifier.padding(top = 12.dp, start = 4.dp),
            )
        }
    }

    if (pickTime) {
        TimeDialog(
            hour = ui.hour,
            minute = ui.minute,
            onDismiss = { pickTime = false },
            onConfirm = { h, m ->
                onTime(h, m)
                pickTime = false
            },
        )
    }
}

@Composable
private fun DaysStepper(days: Int, onChange: (Int) -> Unit) {
    val c = Acc.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            tr("Días entre limpiezas", "Days between cleans"),
            style = AccType.bodyMedium,
            color = c.ink,
            modifier = Modifier.weight(1f),
        )
        SmallButton("\u2212", { onChange((days - 1).coerceAtLeast(1)) }, ghost = true)
        Text(
            "$days",
            style = AccType.title,
            color = c.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 32.dp),
        )
        SmallButton("+", { onChange((days + 1).coerceAtMost(365)) }, ghost = true)
    }
}

@Composable
fun ExclusionsScreen(
    apps: List<AppEntry>,
    excluded: Set<String>,
    onToggle: (String) -> Unit,
    onBack: () -> Unit,
) {
    val c = Acc.colors
    var query by remember { mutableStateOf("") }
    var showSystem by remember { mutableStateOf(false) }

    // Ignores `excluded` on purpose so rows don't jump when you tick one.
    val shown = remember(apps, query, showSystem) {
        apps.filter { a ->
            (showSystem || !a.system) &&
                (query.isBlank() || a.label.contains(query, true) || a.pkg.contains(query, true))
        }
    }

    SubScreen(tr("Apps excluidas", "Excluded apps"), onBack) {
        Text(
            tr(
                "Cada limpieza deja intactas su caché y sus carpetas.",
                "Their cache and folders are left alone by every clean.",
            ),
            style = AccType.desc,
            color = c.mute,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        TextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = { Text(tr("Buscar apps", "Search apps"), style = AccType.body) },
            textStyle = AccType.body,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = c.surface,
                unfocusedContainerColor = c.surface,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                cursorColor = c.acc,
                focusedTextColor = c.ink,
                unfocusedTextColor = c.ink,
                focusedPlaceholderColor = c.mute,
                unfocusedPlaceholderColor = c.mute,
            ),
        )
        Panel(Modifier.padding(top = 12.dp)) {
            SwitchRow(tr("Mostrar apps del sistema", "Show system apps"), null, showSystem) { showSystem = it }
        }
        LazyColumn(Modifier.weight(1f).padding(top = 12.dp)) {
            items(shown, key = { it.pkg }) { app ->
                AppRow(app, app.pkg in excluded) { onToggle(app.pkg) }
            }
        }
    }
}

@Composable
private fun AppRow(app: AppEntry, checked: Boolean, onToggle: () -> Unit) {
    val c = Acc.colors
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(app.label, style = AccType.bodyMedium, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(app.pkg, style = AccType.small, color = c.mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            colors = CheckboxDefaults.colors(checkedColor = c.acc, checkmarkColor = c.onAcc, uncheckedColor = c.mute),
        )
    }
}
