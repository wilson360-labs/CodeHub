package com.codehub.app.codesu.acc

import android.content.Context

enum class Backend(private val es: String, private val en: String) {
    Auto("Auto", "Auto"),
    Shizuku("Servicio ADB", "ADB service"),
    Root("Root", "Root"),
    Accessibility("Accesibilidad", "Accessibility");

    val label: String get() = tr(es, en)

    fun next() = entries[(ordinal + 1) % entries.size]
}

/** Picks Shizuku, root or accessibility according to the user's choice and runs scripts on it. */
object Executor {

    /** The backend that would run right now, or null if none is usable. */
    suspend fun resolve(ctx: Context): Backend? {
        val shizukuReady = ShizukuBridge.state(ctx) == ShizukuState.Ready
        val accessibilityOn = CacheAccessibilityService.instance != null || AccessibilityToggle.canWriteSecure(ctx)
        return when (Prefs(ctx).backend) {
            Backend.Shizuku -> if (shizukuReady) Backend.Shizuku else null
            Backend.Root -> if (RootBridge.available()) Backend.Root else null
            Backend.Accessibility -> if (accessibilityOn) Backend.Accessibility else null
            Backend.Auto -> when {
                shizukuReady -> Backend.Shizuku
                RootBridge.available() -> Backend.Root
                accessibilityOn -> Backend.Accessibility
                else -> null
            }
        }
    }

    suspend fun exec(ctx: Context, backend: Backend, script: String): String = when (backend) {
        Backend.Root -> RootBridge.exec(script)
        Backend.Accessibility -> throw IllegalStateException(
            tr(
                "El modo accesibilidad no puede ejecutar scripts de shell",
                "The accessibility backend can't run shell scripts",
            )
        )
        else -> ShizukuBridge.exec(ctx, script)
    }
}
