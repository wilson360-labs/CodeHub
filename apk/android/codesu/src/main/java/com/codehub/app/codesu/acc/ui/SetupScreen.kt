package com.codehub.app.codesu.acc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.codehub.app.codesu.acc.Backend
import com.codehub.app.codesu.acc.ShizukuState
import com.codehub.app.codesu.acc.UiState
import com.codehub.app.codesu.acc.tr

class SetupActions(
    val chooseBackend: (Backend) -> Unit,
    val getShizuku: () -> Unit,
    val openShizuku: () -> Unit,
    val allowShizuku: () -> Unit,
    val checkRoot: () -> Unit,
    val openAccessibility: () -> Unit,
    val openAppInfo: () -> Unit,
    val allowUsage: () -> Unit,
    val allowNotifications: () -> Unit,
    val finish: () -> Unit,
)

@Composable
fun SetupScreen(ui: UiState, act: SetupActions) {
    val c = Acc.colors
    // While the method is still on Auto, show whichever one is working (Shizuku if none is).
    val shown = if (ui.backend == Backend.Auto) (ui.active ?: Backend.Shizuku) else ui.backend
    val accessOk = ui.active != null && ui.active == shown
    val done = listOf(accessOk, ui.usageAccess, ui.notifications).count { it }

    val usageState = when {
        ui.usageAccess -> BadgeState.Done
        accessOk -> BadgeState.Current
        else -> BadgeState.Off
    }
    val notifState = when {
        ui.notifications -> BadgeState.Done
        accessOk && ui.usageAccess -> BadgeState.Current
        else -> BadgeState.Off
    }

    Column(
        Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(3) { i ->
                Box(
                    Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp))
                        .background(if (i <= done) c.acc else c.line)
                )
            }
        }

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Text(
                tr("Configurar ACC", "Set up ACC"),
                style = AccType.h1,
                color = c.ink,
                modifier = Modifier.padding(top = 28.dp, bottom = 8.dp),
            )
            Text(
                tr(
                    "ACC limpia la caché de otras apps, así que necesita una vía de acceso. Puedes cambiarla después.",
                    "ACC clears other apps' cache, so it needs one way in. You can change this later.",
                ),
                style = AccType.caption,
                color = c.mute,
                modifier = Modifier.padding(bottom = 24.dp),
            )

            Step(if (accessOk) BadgeState.Done else BadgeState.Current, 1, tr("Método de acceso", "Access method")) {
                AccessBlock(shown, accessOk, ui, act)
            }
            Step(usageState, 2, tr("Acceso de uso", "Usage access")) {
                if (ui.usageAccess) {
                    Note(tr("Concedido.", "Granted."))
                } else {
                    Note(tr(
                        "Permite a ACC ver qué apps tienen caché. Con el servicio ADB o root se concede solo.",
                        "Lets ACC see which apps hold cache. With the ADB service or root it's granted automatically.",
                    ))
                    Buttons { SmallButton(tr("Permitir", "Allow"), act.allowUsage, ghost = usageState != BadgeState.Current) }
                }
            }
            Step(notifState, 3, tr("Notificaciones", "Notifications"), tag = tr("Opcional", "Optional")) {
                if (ui.notifications) {
                    Note(tr("Permitido.", "Allowed."))
                } else {
                    Note(tr(
                        "Un aviso después de una limpieza programada o cuando se omite.",
                        "A note after a scheduled clean, or when one is skipped.",
                    ))
                    Buttons { SmallButton(tr("Permitir", "Allow"), act.allowNotifications, ghost = true) }
                }
            }
        }

        PrimaryButton(
            text = tr("Continuar", "Continue"),
            onClick = act.finish,
            modifier = Modifier.padding(top = 12.dp, bottom = 12.dp),
            enabled = accessOk,
        )
    }
}

@Composable
private fun AccessBlock(shown: Backend, accessOk: Boolean, ui: UiState, act: SetupActions) {
    Column {
        Box(Modifier.padding(top = 12.dp)) {
            Segmented(
                options = listOf(
                    Backend.Shizuku to Backend.Shizuku.label,
                    Backend.Root to Backend.Root.label,
                    Backend.Accessibility to Backend.Accessibility.label,
                ),
                selected = shown,
                onSelect = act.chooseBackend,
            )
        }
        when (shown) {
            Backend.Shizuku -> when (ui.shizuku) {
                ShizukuState.Ready -> Note(
                    tr(
                        "El servicio ADB está activo y CodeHub tiene autorización.",
                        "The ADB service is running and CodeHub is authorized.",
                    ),
                    false,
                )
                ShizukuState.NotInstalled -> {
                    Note(
                        tr(
                            "El servicio ADB forma parte de CodeSu. Inícialo con root o ADB inalámbrico.",
                            "The ADB service is part of CodeSu. Start it with root or wireless ADB.",
                        ),
                        false,
                    )
                    Buttons(false) { SmallButton(tr("Abrir CodeSu", "Open CodeSu"), act.getShizuku) }
                }
                ShizukuState.NotRunning -> {
                    Note(
                        tr(
                            "Inicia el servicio ADB en CodeSu con root o ADB inalámbrico.",
                            "Start the ADB service in CodeSu using root or wireless ADB.",
                        ),
                        false,
                    )
                    Buttons(false) { SmallButton(tr("Abrir servicio ADB", "Open ADB service"), act.openShizuku) }
                }
                ShizukuState.NeedsPermission -> {
                    Note(
                        tr(
                            "Autoriza CodeHub en el aviso de permiso del servicio ADB.",
                            "Authorize CodeHub in the ADB service permission prompt.",
                        ),
                        false,
                    )
                    Buttons(false) { SmallButton(tr("Permitir", "Allow"), act.allowShizuku) }
                }
            }
            Backend.Root -> if (accessOk) {
                Note(tr("Acceso root concedido.", "Root access granted."), false)
            } else {
                Note(tr("Permite root cuando tu gestor lo pida.", "Allow root when your root manager asks."), false)
                Buttons(false) { SmallButton(tr("Revisar root", "Check root"), act.checkRoot) }
            }
            Backend.Accessibility -> if (accessOk) {
                Note(tr("La accesibilidad está activa.", "Accessibility is on."), false)
            } else {
                Note(
                    tr(
                        "Activa ACC en Ajustes de accesibilidad. En Android 13 o superior, primero permite " +
                            "ajustes restringidos en Información de la app (menú de tres puntos). Apps bancarias " +
                            "como bKash pueden negarse a abrir mientras está activo, así que ACC lo apaga tras cada limpieza.",
                        "Turn on ACC in Accessibility settings. On Android 13 and later, first allow restricted " +
                            "settings in App info (three-dot menu). Banking apps such as bKash can refuse to run " +
                            "while it is on, so ACC switches it off after each clean.",
                    ),
                    false,
                )
                Buttons(false) {
                    SmallButton(tr("Abrir ajustes", "Open settings"), act.openAccessibility)
                    SmallButton(tr("Información de la app", "Open app info"), act.openAppInfo, ghost = true)
                }
            }
            else -> Unit
        }
    }
}

@Composable
private fun Step(
    state: BadgeState,
    number: Int,
    title: String,
    tag: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Acc.colors
    Column(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(20.dp)).background(c.surface).padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StepBadge(state, number)
            Text(title, style = AccType.title, color = c.ink, modifier = Modifier.weight(1f))
            if (tag != null) Tag(tag)
        }
        content()
    }
}

@Composable
private fun Note(text: String, indent: Boolean = true) {
    Text(
        text,
        style = AccType.desc,
        color = Acc.colors.mute,
        modifier = Modifier.padding(top = 8.dp, start = if (indent) 40.dp else 0.dp),
    )
}

@Composable
private fun Buttons(indent: Boolean = true, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.padding(top = 12.dp, start = if (indent) 40.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}
