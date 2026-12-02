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
                result = "No se completó el emparejamiento" to
                    (error.message ?: "Abre de nuevo el diálogo de Depuración inalámbrica y reintenta.")
            } finally {
                running.set(false)
                val finalResult = result
                mainHandler.post {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    if (finalResult != null) {
                        CodeSuWirelessAdb.report(
                            this,
                            finalResult.first,
                            finalResult.second,
                            retryCode = finalResult.first != "CodeSu conectado"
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
