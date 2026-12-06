package com.codehub.app.codesu.acc

import android.content.Context
import android.content.pm.PackageManager
import com.codehub.app.codesu.util.CodeSuEmbeddedServer
import com.codehub.app.codesu.util.ShizukuPlusUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

/** ACC's Shizuku backend is hosted by CodeSu; this adapter never binds ACC's ShellService. */
enum class ShizukuState { NotInstalled, NotRunning, NeedsPermission, Ready }

object ShizukuBridge {
    private const val PERMISSION_REQUEST = 4242

    fun state(ctx: Context): ShizukuState {
        if (!CodeSuEmbeddedServer.isConnected()) return ShizukuState.NotRunning
        return if (CodeSuEmbeddedServer.isAuthorized()) ShizukuState.Ready else ShizukuState.NeedsPermission
    }

    fun requestPermission() = Shizuku.requestPermission(PERMISSION_REQUEST)

    suspend fun awaitBinder(timeoutMs: Long = 6_000): Boolean = withContext(Dispatchers.IO) {
        val end = android.os.SystemClock.elapsedRealtime() + timeoutMs
        while (!CodeSuEmbeddedServer.isConnected() && android.os.SystemClock.elapsedRealtime() < end) {
            kotlinx.coroutines.delay(250)
        }
        CodeSuEmbeddedServer.isConnected()
    }

    /** Executes only the bundled ACC cleaner script through CodeSu's existing AIDL service. */
    suspend fun exec(ctx: Context, script: String): String = withContext(Dispatchers.IO) {
        if (!CodeSuEmbeddedServer.isAuthorized())
            throw SecurityException(
                tr(
                    "El servicio ADB no está iniciado o CodeHub no está autorizado.",
                    "The ADB service isn't running or CodeHub isn't authorized.",
                )
            )
        if (!ShizukuPlusUtils.startCodeSuService())
            throw IllegalStateException(
                tr(
                    "El servicio ADB no pudo iniciar su servicio AIDL.",
                    "The ADB service couldn't start its AIDL service.",
                )
            )
        if (script.trim() == "appops set ${ctx.packageName} GET_USAGE_STATS allow") {
            val grant = ShizukuPlusUtils.grantAccUsageStatsAccess()
            if (grant.isNotBlank()) throw IllegalStateException(grant)
            return@withContext ""
        }
        if (script.trim() == "pm grant ${ctx.packageName} android.permission.WRITE_SECURE_SETTINGS") {
            val grant = ShizukuPlusUtils.grantAccSecureSettings()
            if (grant.isNotBlank()) throw IllegalStateException(grant)
            return@withContext ""
        }
        val response = ShizukuPlusUtils.runAccCleanupScript(script)
        if (response.startsWith("ACC_SCRIPT_REJECTED:")) throw SecurityException(response.substringAfter(':').trim())
        response
    }
}
