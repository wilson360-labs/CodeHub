package com.codehub.app.codesu.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.codehub.app.codesu.service.CodeSuAdbPairingService

/** Receives only the explicit inline reply action attached to CodeSu's notification. */
class CodeSuAdbPairReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val rawCode = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(CodeSuWirelessAdb.KEY_CODE)
            ?.toString()
            ?.trim()
            .orEmpty()
        val code = rawCode.takeIf { it.matches(Regex("[0-9]{6}")) }.orEmpty()
        if (!code.matches(Regex("[0-9]{6}"))) {
            CodeSuWirelessAdb.showCodeEntry(context, "El código debe tener seis dígitos. Vuelve a responder aquí.")
            return
        }

        val service = Intent(context, CodeSuAdbPairingService::class.java)
            .setAction(CodeSuWirelessAdb.ACTION_PAIR)
            .putExtra(CodeSuWirelessAdb.EXTRA_CODE, code)
        try {
            ContextCompat.startForegroundService(context, service)
        } catch (error: RuntimeException) {
            CodeSuWirelessAdb.report(
                context,
                "No se pudo iniciar el emparejamiento",
                error.message ?: "Abre CodeSu y vuelve a emparejar ADB inalámbrico.",
                retryCode = true
            )
        }
    }
}
