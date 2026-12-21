package com.codehub.app.codesu.util

import android.content.Context

/** Perfil local para revivir CodeService sin pedir datos otra vez. */
object CodeSuServerProfile {
    private const val PREFS = "codesu_server_profile"
    private const val KEY_MODE = "mode" // root | adb | none
    private const val KEY_KEEP_ALIVE = "keep_alive"
    private const val KEY_LAST_OK_AT = "last_ok_at"
    private const val KEY_LAST_ERROR = "last_error"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @JvmStatic fun mode(context: Context): String = prefs(context).getString(KEY_MODE, "none") ?: "none"
    @JvmStatic fun keepAliveWanted(context: Context): Boolean = prefs(context).getBoolean(KEY_KEEP_ALIVE, false)
    @JvmStatic fun lastOkAt(context: Context): Long = prefs(context).getLong(KEY_LAST_OK_AT, 0L)
    @JvmStatic fun lastError(context: Context): String = prefs(context).getString(KEY_LAST_ERROR, "") ?: ""

    @JvmStatic fun markRootSuccess(context: Context) {
        prefs(context).edit()
            .putString(KEY_MODE, "root")
            .putLong(KEY_LAST_OK_AT, System.currentTimeMillis())
            .putString(KEY_LAST_ERROR, "")
            .apply()
        CodeSuEmbeddedServer.setRootAutostartEnabled(context, true)
    }

    @JvmStatic fun markAdbSuccess(context: Context) {
        prefs(context).edit()
            .putString(KEY_MODE, "adb")
            .putLong(KEY_LAST_OK_AT, System.currentTimeMillis())
            .putString(KEY_LAST_ERROR, "")
            .apply()
    }

    @JvmStatic fun setKeepAliveWanted(context: Context, wanted: Boolean) {
        prefs(context).edit().putBoolean(KEY_KEEP_ALIVE, wanted).apply()
    }

    @JvmStatic fun markError(context: Context, error: String?) {
        prefs(context).edit().putString(KEY_LAST_ERROR, error ?: "").apply()
    }

    @JvmStatic fun hasSavedProfile(context: Context): Boolean {
        val m = mode(context)
        return m == "root" || (m == "adb" && CodeSuWirelessAdb.isPaired(context))
    }

    @JvmStatic fun statusText(context: Context): String {
        return when (mode(context)) {
            "root" -> "Perfil guardado: Root (puede revivir al reiniciar)."
            "adb" -> if (CodeSuWirelessAdb.isPaired(context))
                "Perfil guardado: ADB inalámbrico (revive con WiFi + depuración inalámbrica activa)."
            else "Perfil ADB incompleto: falta emparejar."
            else -> "Sin perfil guardado. Inicia con Root o empareja ADB una vez."
        }
    }
}
