package com.codehub.app.codesu.acc.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.codehub.app.codesu.acc.UiState
import com.codehub.app.codesu.acc.tr

@Composable
fun UpdatesScreen(
    ui: UiState,
    onCheck: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onOpen: (String) -> Unit,
    onBack: () -> Unit,
) {
    val c = Acc.colors
    val ctx = LocalContext.current
    SubScreen(tr("Actualizaciones", "Updates"), onBack) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Panel {
                ListRow(tr("Versión", "Version"), ui.version)
                Hairline()
                ListRow(tr("Estado", "Status"), statusText(ctx, ui)) {
                    SmallButton(
                        if (ui.checkingUpdate) tr("Revisando…", "Checking…") else tr("Revisar ahora", "Check now"),
                        { if (!ui.checkingUpdate) onCheck() },
                        ghost = true,
                    )
                }
            }

            if (ui.updateVersion != null) {
                val download = ui.updateApk ?: ui.updatePage
                Panel(Modifier.padding(top = 12.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("CodeHub ${ui.updateVersion}", style = AccType.title, color = c.ink)
                        if (ui.updateNotes.isNotBlank()) {
                            Text(
                                ui.updateNotes,
                                style = AccType.desc,
                                color = c.mute,
                                maxLines = 8,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (download != null) {
                                SmallButton(tr("Descargar", "Download"), { onOpen(download) })
                            }
                            if (ui.updatePage != null) {
                                SmallButton(tr("Página del release", "Release page"), { onOpen(ui.updatePage) }, ghost = true)
                            }
                        }
                    }
                }
            }

            Panel(Modifier.padding(top = 12.dp)) {
                SwitchRow(
                    tr("Revisar automáticamente", "Check automatically"),
                    tr(
                        "Aproximadamente una vez al día, con conexión a internet. Recibes una notificación.",
                        "About once a day, when there is a network connection. You get a notification.",
                    ),
                    ui.updateCheck,
                    onToggle,
                )
            }
            Text(
                tr(
                    "Solo se contacta a api.github.com. Ve tu dirección IP y la versión de la app, nada más. " +
                        "Las actualizaciones nunca se instalan solas: Descargar abre el archivo en tu navegador.",
                    "Only api.github.com is contacted. It sees your IP address and the app version, nothing else. " +
                        "Updates are never installed by themselves: Download opens the file in your browser.",
                ),
                style = AccType.small,
                color = c.mute,
                modifier = Modifier.padding(top = 12.dp, start = 4.dp),
            )
        }
    }
}

private fun statusText(ctx: Context, ui: UiState): String {
    val ago = if (ui.lastUpdateCheck > 0) {
        DateUtils.getRelativeTimeSpanString(
            ui.lastUpdateCheck, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
        ).toString().lowercase()
    } else null
    return when {
        ui.checkingUpdate -> tr("Revisando…", "Checking…")
        ui.updateVersion != null -> tr("${ui.updateVersion} disponible", "${ui.updateVersion} is available")
        ui.updateError != null -> tr("No se pudo revisar: ${ui.updateError}", "Couldn't check: ${ui.updateError}")
        ago == null -> tr("Aún no se ha revisado", "Not checked yet")
        else -> tr("Al día, revisado $ago", "Up to date, checked $ago")
    }
}
