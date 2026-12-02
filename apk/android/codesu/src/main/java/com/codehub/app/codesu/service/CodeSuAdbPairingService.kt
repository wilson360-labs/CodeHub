package com.codehub.app.codesu.service

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.ServiceCompat
import com.codehub.app.codesu.util.CodeSuWirelessAdb
import java.util.concurrent.atomic.AtomicBoolean

/** Keeps the user-initiated TLS pairing and Binder startup alive outside the notification receiver. */
class CodeSuAdbPairingService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var latestStartId = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val code = intent?.getStringExtra(CodeSuWirelessAdb.EXTRA_CODE).orEmpty()
        if (!code.matches(Regex("[0-9]{6}"))) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        if (!running.compareAndSet(false, true)) {
            return START_NOT_STICKY
        }

        startForeground(
            CodeSuWirelessAdb.NOTIFICATION_PROGRESS,
            CodeSuWirelessAdb.progressNotification(this, "Validando el código de emparejamiento…")
        )
        Thread({
            var result: Pair<String, String>? = null
            var retryPairingCode = false
            try {
                CodeSuWirelessAdb.pairAndStartServer(applicationContext, code) { message ->
                    mainHandler.post {
                        if (running.get()) {
                            startForeground(
                                CodeSuWirelessAdb.NOTIFICATION_PROGRESS,
                                CodeSuWirelessAdb.progressNotification(this, message)
                            )
                        }
                    }
                }
                result = "CodeSu conectado" to "ADB emparejado · Binder activo · CodeHub autorizado."
            } catch (error: Exception) {
                retryPairingCode = error !is CodeSuWirelessAdb.PairedServerStartException
                val title = if (retryPairingCode) "No se completó el emparejamiento" else "ADB emparejado · CodeSu no inició"
                val message = error.message ?: if (retryPairingCode) {
                    "Abre el diálogo de Depuración inalámbrica y vuelve a intentarlo."
                } else {
                    "El emparejamiento ADB se conserva. Vuelve a CodeSu y toca Conectar tareas."
                }
                result = title to message
            } finally {
                running.set(false)
                val finalResult = result
                val shouldRetryPairing = retryPairingCode
                mainHandler.post {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    if (finalResult != null) {
                        CodeSuWirelessAdb.report(
                            this,
                            finalResult.first,
                            finalResult.second,
                            retryCode = shouldRetryPairing
                        )
                    }
                    if (!running.get()) stopSelfResult(latestStartId)
                }
            }
        }, "codesu-adb-pairing").start()

        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private val running = AtomicBoolean(false)
    }
}
