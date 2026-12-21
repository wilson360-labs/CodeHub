package com.codehub.app.codesu.util

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.codehub.app.codesu.MainActivity
import com.codehub.app.codesu.R
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.android.AdbMdns
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Secure local ADB pairing client. The code is transient and never persisted. */
object CodeSuWirelessAdb {
    const val ACTION_PAIR = "com.codehub.app.codesu.action.PAIR_WIRELESS_ADB"
    const val EXTRA_CODE = "com.codehub.app.codesu.extra.ADB_PAIRING_CODE"
    const val KEY_CODE = "codesu_adb_pairing_code"
    const val NOTIFICATION_PAIR = 7321
    const val NOTIFICATION_PROGRESS = 7322
    const val NOTIFICATION_RESULT = 7323

    private const val CHANNEL = "codesu_wireless_adb"
    // ADB corre en el mismo dispositivo; la librería recomienda loopback.
    private const val HOST = "127.0.0.1"
    private const val SERVER_MAIN = "rikka.shizuku.server.ShizukuService"
    private const val SERVER_LAUNCH_MARKER = "__CODESU_SERVER_LAUNCHED__"
    private const val SERVER_LOG = "/data/local/tmp/codesu-server.log"
    private const val SERVER_PROCESS_NAME = "codehub_codesu_server"
    private const val PREFS = "codesu_wireless_adb"
    private const val PREF_PAIRED = "paired"
    private const val PREF_LAST_PORT = "last_port"
    private const val PREF_LAST_PORT_AT = "last_port_at"
    private const val LAST_PORT_TTL_MS = 15L * 60L * 1000L
    private const val DISCOVERY_TIMEOUT_MS = 20_000L
    private const val BINDER_TIMEOUT_MS = 30_000L
    private const val CONNECT_ATTEMPTS = 2

    private data class AdbEndpoint(val port: Int)

    /** Keeps TLS-connect discovery active while pairing; Android versions publish this service at different times. */
    private class AdbMdnsWatcher(context: Context, type: String) {
        private val endpoint = java.util.concurrent.atomic.AtomicReference<AdbEndpoint?>(null)
        private val discovered = CountDownLatch(1)
        private val mdns = AdbMdns(context, type) { _, foundPort ->
            if (foundPort in 1..65535 && endpoint.compareAndSet(null, AdbEndpoint(foundPort))) {
                discovered.countDown()
            }
        }

        fun start() = mdns.start()
        fun await(timeoutMs: Long): AdbEndpoint? =
            if (discovered.await(timeoutMs, TimeUnit.MILLISECONDS)) endpoint.get() else null
        fun stop() = mdns.stop()
    }
    class PairedServerStartException(message: String, cause: Throwable) : Exception(message, cause)

    @Volatile private var connection: AdbManager? = null

    private class AdbManager(context: Context) : AbsAdbConnectionManager() {
        private val privateKey: PrivateKey
        private val certificate: Certificate

        init {
            setApi(Build.VERSION.SDK_INT)
            setTimeout(20, TimeUnit.SECONDS)
            setThrowOnUnauthorised(true)

            val keyDir = File(context.noBackupFilesDir, "codesu/adb-identity").apply { mkdirs() }
            val keyFile = File(keyDir, "identity.pk8")
            val certFile = File(keyDir, "identity.x509")
            val storedIdentity = runCatching {
                if (!keyFile.isFile || !certFile.isFile) return@runCatching null
                val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                val cert = certFile.inputStream().use {
                    CertificateFactory.getInstance("X.509").generateCertificate(it)
                }
                key to cert
            }.getOrNull()
            if (storedIdentity != null) {
                privateKey = storedIdentity.first
                certificate = storedIdentity.second
            } else {
                keyFile.delete()
                certFile.delete()
                val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
                val now = System.currentTimeMillis()
                val subject = X500Name("CN=CodeHub CodeSu")
                val generatedCertificate = JcaX509v3CertificateBuilder(
                    subject,
                    BigInteger.valueOf(now),
                    Date(now - 60_000L),
                    Date(now + 10L * 365L * 24L * 60L * 60L * 1000L),
                    subject,
                    pair.public
                ).build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private))
                privateKey = pair.private
                certificate = JcaX509CertificateConverter().getCertificate(generatedCertificate)
                val keyTemp = File(keyDir, "identity.pk8.tmp")
                val certTemp = File(keyDir, "identity.x509.tmp")
                keyTemp.writeBytes(privateKey.encoded)
                certTemp.writeBytes(certificate.encoded)
                if (!keyTemp.renameTo(keyFile) || !certTemp.renameTo(certFile)) {
                    keyTemp.delete()
                    certTemp.delete()
                    keyFile.delete()
                    certFile.delete()
                    throw IllegalStateException("No se pudo guardar de forma segura la identidad ADB local.")
                }
            }
        }

        override fun getPrivateKey(): PrivateKey = privateKey
        override fun getCertificate(): Certificate = certificate
        override fun getDeviceName(): String = "CodeHub CodeSu"
    }

    @Synchronized
    private fun manager(context: Context): AdbManager {
        val app = context.applicationContext
        return connection ?: AdbManager(app).also { connection = it }
    }

    @JvmStatic
    fun isPaired(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean(PREF_PAIRED, false)

    @JvmStatic
    fun notificationsAllowed(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    /** Abre Opciones de desarrollador, con salto directo a depuración inalámbrica cuando existe. */
    @JvmStatic
    fun openDeveloperOptions(context: Context): Boolean {
        val wirelessIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS")
        } else Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        wirelessIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(wirelessIntent)
            true
        } catch (_: Exception) {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                true
            } catch (error: Exception) {
                report(
                    context,
                    "No se pudieron abrir las opciones de desarrollador",
                    error.message ?: "Abre Ajustes > Información del teléfono y toca 7 veces Número de compilación.",
                )
                false
            }
        }
    }

    @JvmStatic
    fun beginPairing(context: Context, openSettings: Boolean) {
        ensureChannel(context)
        showCodeEntry(context, "CodeSu listo · abre «Emparejar dispositivo con código» en Depuración inalámbrica.")
        if (openSettings) openDeveloperOptions(context)
    }

    @JvmStatic
    @SuppressLint("MissingPermission")
    fun showCodeEntry(context: Context, message: String) {
        ensureChannel(context)
        if (!notificationsAllowed(context)) return
        val receiverIntent = Intent(context, CodeSuAdbPairReceiver::class.java).setAction(ACTION_PAIR)
        val inputIntent = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_PAIR,
            receiverIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        val reply = RemoteInput.Builder(KEY_CODE)
            .setLabel("Código de 6 dígitos")
            .setAllowFreeFormInput(true)
            .build()
        val action = NotificationCompat.Action.Builder(0, "Ingresar código", inputIntent)
            .addRemoteInput(reply)
            .setAllowGeneratedReplies(false)
            .build()
        val openApp = PendingIntent.getActivity(
            context,
            NOTIFICATION_PAIR + 1,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_codesu_bolt)
            .setContentTitle("Emparejar ADB inalámbrico · CodeSu")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(openApp)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .addAction(action)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_PAIR, notification)
    }

    /** Removes the inline pairing prompt after Android accepts the pairing code. */
    @JvmStatic
    fun dismissCodeEntry(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_PAIR)
    }

    fun progressNotification(context: Context, message: String): Notification {
        ensureChannel(context)
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_codesu_bolt)
            .setContentTitle("CodeSu · ADB inalámbrico")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    @SuppressLint("MissingPermission")
    fun report(context: Context, title: String, message: String, retryCode: Boolean = false) {
        ensureChannel(context)
        if (notificationsAllowed(context)) {
            val notification = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_codesu_bolt)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .apply {
                    if (retryCode) {
                        val retryIntent = Intent(context, CodeSuAdbPairReceiver::class.java).setAction(ACTION_PAIR)
                        val pending = PendingIntent.getBroadcast(
                            context, NOTIFICATION_PAIR, retryIntent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                        )
                        addAction(
                            NotificationCompat.Action.Builder(0, "Volver a ingresar código", pending)
                                .addRemoteInput(RemoteInput.Builder(KEY_CODE).setLabel("Código de 6 dígitos").build())
                                .setAllowGeneratedReplies(false)
                                .build()
                        )
                    }
                }
                .build()
            NotificationManagerCompat.from(context).notify(NOTIFICATION_RESULT, notification)
        }
        if (retryCode) showCodeEntry(context, "No se completó el emparejamiento. Abre de nuevo el diálogo de Android y usa el código nuevo.")
    }

    /** Called on the pairing foreground service's worker thread. */
    fun pairAndStartServer(context: Context, code: String, progress: (String) -> Unit) {
        require(code.matches(Regex("[0-9]{6}"))) { "El código debe tener seis dígitos." }
        val app = context.applicationContext
        val adb = manager(app)
        var pairingCompleted = false
        val connectWatcher = AdbMdnsWatcher(app, AdbMdns.SERVICE_TYPE_TLS_CONNECT)
        try {
            // El servicio TLS puede anunciarse antes o después del pairing según la versión de Android.
            connectWatcher.start()
            progress("Buscando la sesión de emparejamiento de Android…")
            val pairingEndpoint = discover(app, AdbMdns.SERVICE_TYPE_TLS_PAIRING, 20_000)
                ?: throw IllegalStateException("No se encontró el diálogo de emparejamiento. Déjalo abierto y vuelve a escribir su código.")
            progress("Validando el código y creando la identidad ADB de CodeSu…")
            adb.pair(HOST, pairingEndpoint.port, code)
            pairingCompleted = true
            dismissCodeEntry(app)
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PREF_PAIRED, true).apply()

            progress("Conectando con el servicio ADB inalámbrico del teléfono…")
            val announcedEndpoint = connectWatcher.await(3_000L)
                ?.also { rememberPort(app, it.port) }
                ?.takeIf { connect(adb, it.port) }
            val connectEndpoint = announcedEndpoint
                ?: findConnectEndpoint(app, adb, DISCOVERY_TIMEOUT_MS)
                ?: throw IllegalStateException("CodeSu no detectó el puerto de conexión ADB. Mantén Depuración inalámbrica activa y vuelve a pulsar Conectar tareas.")

            progress("Iniciando el servidor Binder integrado y preparando los permisos…")
            val binderReady = Shizuku.pingBinder()
            val authorized = binderReady && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            val startError = if (!authorized) {
                runCatching { startEmbeddedServer(app, adb, forceRestart = binderReady) }.exceptionOrNull()
            } else null

            progress("Esperando confirmación Binder y permisos de CodeSu…")
            if (!awaitBinder(BINDER_TIMEOUT_MS)) {
                val logMarker = "__CODESU_LOG_END__"
                // El servidor escribe con android.util.Log (logcat), no en stdout; por eso
                // el archivo suele estar vacío. Se consulta también si el proceso sigue
                // vivo y las líneas relevantes de logcat para saber por qué murió.
                val diagApk = shellQuote(app.applicationInfo.sourceDir)
                val diagNative = shellQuote(app.applicationInfo.nativeLibraryDir)
                // 1) Ejecución de prueba en primer plano (7 s): si el servidor falla al
                //    arrancar, el error real sale por stderr y se ve aquí.
                // 2) Líneas de logcat con las etiquetas reales del servidor (Service,
                //    BinderSender, ...). El filtro anterior buscaba "Shizuku" y no las veía.
                val diagCommand = "echo \"proceso: \$(pidof $SERVER_PROCESS_NAME 2>/dev/null || echo NO-VIVO)\"; " +
                    "echo \"apk: \$(ls -l $diagApk 2>&1 | head -c 160)\"; " +
                    "(CLASSPATH=$diagApk timeout 7 /system/bin/app_process -Djava.class.path=$diagApk " +
                    "-Dshizuku.library.path=$diagNative /system/bin --nice-name=codehub_codesu_probe " +
                    "$SERVER_MAIN 2>&1 </dev/null; echo \"salida=\$?\") | tail -n 12; " +
                    "logcat -d -t 1500 2>/dev/null | grep -E ' [VDIWEF] (Service|BinderSender|ConfigManager|ClientRecord|UserServiceManager|ShizukuAndroid17Compat|AndroidRuntime|DEBUG) *:' | tail -n 14; " +
                    "echo $logMarker"
                val serverLog = runCatching {
                    executeShell(app, adb, diagCommand, logMarker)
                        .substringBefore(logMarker)
                        .trim()
                        .takeLast(1_800)
                }.getOrNull()?.takeIf { it.isNotBlank() }
                val detail = listOfNotNull(
                    startError?.message?.let { "ADB: $it" },
                    serverLog?.let { "Diagnóstico del servidor: $it" }
                ).joinToString(" · ").takeIf { it.isNotBlank() }?.let { " Detalle: $it" }.orEmpty()
                throw IllegalStateException("ADB quedó emparejado, pero no llegó el Binder de CodeSu. El emparejamiento se conserva; prueba Conectar tareas.$detail")
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                throw IllegalStateException("El Binder respondió, pero CodeHub no quedó autorizado como cliente del servidor.")
            }
            if (!ShizukuPlusUtils.startCodeSuService()) {
                val detail = ShizukuPlusUtils.getLastServiceError().trim()
                throw IllegalStateException(
                    if (detail.isNotEmpty()) "El Binder está autorizado, pero CodeService no pudo enlazar su servicio AIDL: $detail"
                    else "El Binder está autorizado, pero CodeService no pudo enlazar su servicio AIDL."
                )
            }
            CodeSuServerProfile.markAdbSuccess(app)
        } catch (error: Exception) {
            if (pairingCompleted) {
                val reason = error.message ?: error.javaClass.simpleName
                throw PairedServerStartException(
                    if (reason.startsWith("ADB quedó emparejado")) reason
                    else "ADB quedó emparejado, pero CodeSu no pudo preparar CodeService: $reason",
                    error
                )
            }
            throw error
        } finally {
            runCatching { connectWatcher.stop() }
            runCatching { adb.disconnect() }
        }
    }

    /** Reconnects using Android's saved ADB identity and current mDNS port. */
    @JvmStatic
    fun reconnectAndStartServer(context: Context, progress: (String) -> Unit): Boolean =
        reconnectAndStartServer(context, false, progress)

    @JvmStatic
    fun reconnectAndStartServer(context: Context): Boolean =
        reconnectAndStartServer(context, false) { }

    @JvmStatic
    fun reconnectAndStartServer(context: Context, forceRestart: Boolean): Boolean =
        reconnectAndStartServer(context, forceRestart) { }

    @JvmStatic
    fun reconnectAndStartServer(context: Context, forceRestart: Boolean, progress: (String) -> Unit): Boolean {
        if (!forceRestart && Shizuku.pingBinder() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return true
        if (!isPaired(context)) return false
        val app = context.applicationContext
        val adb = manager(app)
        try {
            repeat(CONNECT_ATTEMPTS) { attempt ->
                if (attempt > 0) Thread.sleep(700L)
                progress(if (attempt == 0) "Restableciendo la conexión ADB emparejada…"
                else "Reintentando la conexión ADB emparejada…")
                val endpoint = findConnectEndpoint(app, adb,
                    if (attempt == 0) 12_000L else DISCOVERY_TIMEOUT_MS)
                if (endpoint == null) {
                    progress("Android no publicó el puerto ADB; se reintentará.")
                    return@repeat
                }
                val staleBinder = Shizuku.pingBinder()
                val unauthorized = staleBinder &&
                    Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED
                try {
                    startEmbeddedServer(app, adb, forceRestart = forceRestart || unauthorized || staleBinder)
                } catch (error: Exception) {
                    progress("No se pudo lanzar el servidor: ${error.message ?: error.javaClass.simpleName}")
                    return@repeat
                }
                if (awaitBinder(BINDER_TIMEOUT_MS) &&
                    Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    CodeSuServerProfile.markAdbSuccess(app)
                    return true
                }
                progress("El Binder no respondió; se reintentará la conexión ADB.")
            }
            return false
        } finally {
            runCatching { adb.disconnect() }
        }
    }

    /** Tries the last working port first, then mDNS. A stale port fails fast and falls back. */
    private fun findConnectEndpoint(context: Context, adb: AdbManager, timeoutMs: Long): AdbEndpoint? {
        val saved = lastPort(context)
        if (saved != null && connect(adb, saved)) {
            rememberPort(context, saved)
            return AdbEndpoint(saved)
        }
        val discovered = discover(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT, timeoutMs) ?: return null
        if (!connect(adb, discovered.port)) return null
        rememberPort(context, discovered.port)
        return discovered
    }

    private fun connect(adb: AdbManager, port: Int): Boolean {
        repeat(2) { attempt ->
            if (runCatching { adb.connect(HOST, port) }.getOrDefault(false) || adb.isConnected) return true
            if (attempt == 0) Thread.sleep(400L)
        }
        return false
    }

    private fun lastPort(context: Context): Int? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val port = prefs.getInt(PREF_LAST_PORT, 0)
        val savedAt = prefs.getLong(PREF_LAST_PORT_AT, 0L)
        if (port !in 1..65535) return null
        if (savedAt <= 0L || System.currentTimeMillis() - savedAt > LAST_PORT_TTL_MS) return null
        return port
    }

    private fun rememberPort(context: Context, port: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(PREF_LAST_PORT, port)
            .putLong(PREF_LAST_PORT_AT, System.currentTimeMillis())
            .apply()
    }

    private fun discover(context: Context, type: String, timeoutMs: Long): AdbEndpoint? {
        val watcher = AdbMdnsWatcher(context, type)
        watcher.start()
        return try {
            watcher.await(timeoutMs)
        } finally {
            watcher.stop()
        }
    }

    private fun startEmbeddedServer(context: Context, adb: AdbManager, forceRestart: Boolean = false) {
        if (Shizuku.pingBinder() && !forceRestart) return
        val apk = shellQuote(context.applicationInfo.sourceDir)
        val nativeDir = shellQuote(context.applicationInfo.nativeLibraryDir)
        val marker = SERVER_LAUNCH_MARKER
        // El servidor DEBE sobrevivir al cierre del shell de ADB. Antes se lanzaba
        // solo con "&": al terminar "echo", adbd cerraba el stream, enviaba SIGHUP
        // al grupo de procesos y mataba el servidor antes de entregar el Binder
        // (log vacío, sin error). Ahora:
        //  - se elimina cualquier servidor anterior que haya quedado a medias,
        //  - se ignora SIGHUP (trap) y se crea una sesión nueva (setsid) si existe,
        //  - todo corre en un subshell en segundo plano con stdin/stdout/stderr
        //    desconectados del stream de ADB.
        val launchCommand = "S=; command -v setsid >/dev/null 2>&1 && S=setsid; " +
            "(trap '' HUP; CLASSPATH=$apk \$S /system/bin/app_process -Djava.class.path=$apk " +
            "-Dshizuku.library.path=$nativeDir /system/bin --nice-name=$SERVER_PROCESS_NAME " +
            "$SERVER_MAIN >$SERVER_LOG 2>&1 </dev/null &); echo $marker"
        if (forceRestart) {
            executeShell(context, adb,
                "for p in \$(pidof $SERVER_PROCESS_NAME 2>/dev/null); do kill \$p 2>/dev/null; done; " +
                    "sleep 1; " +
                    "for p in \$(pidof $SERVER_PROCESS_NAME 2>/dev/null); do kill -9 \$p 2>/dev/null; done; " +
                    "echo $marker", marker)
            val deadline = android.os.SystemClock.elapsedRealtime() + 8_000L
            while (Shizuku.pingBinder() && android.os.SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(100L)
            }
            if (Shizuku.pingBinder()) {
                throw IllegalStateException("El servidor CodeSu anterior no cerró para aplicar la autorización nueva.")
            }
            executeShell(context, adb, launchCommand, marker)
        } else {
            executeShell(context, adb,
                "for p in \$(pidof $SERVER_PROCESS_NAME 2>/dev/null); do kill \$p 2>/dev/null; done; $launchCommand",
                marker)
        }
    }

    private fun executeShell(
        context: Context,
        adb: AdbManager,
        command: String,
        completionMarker: String? = null
    ): String {
        var lastError: IOException? = null
        repeat(4) { attempt ->
            try {
                val stream = adb.openStream("shell:$command")
                try {
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(1024)
                    try {
                        stream.openInputStream().use { input ->
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                if (output.size() + count > 8 * 1024) break
                                output.write(buffer, 0, count)
                                if (completionMarker != null &&
                                    output.toString(Charsets.UTF_8.name()).contains(completionMarker)) break
                            }
                        }
                    } catch (error: IOException) {
                        // libadb 3.1.1 may throw on a peer CLSE after returning all
                        // output. For these short shell commands, that close is EOF.
                        if (!error.isPeerClosedStream()) throw error
                    }
                    val result = output.toString(Charsets.UTF_8.name()).trim()
                    if (completionMarker != null && !result.contains(completionMarker)) {
                        throw IOException("Stream closed antes de confirmar la ejecución del comando ADB.")
                    }
                    return result
                } finally {
                    runCatching { stream.close() }
                }
            } catch (error: IOException) {
                if (!error.isPeerClosedStream() || attempt == 3) throw error
                if (Shizuku.pingBinder()) return ""
                // app_process can outlive the ADB shell and close its stream
                // before the server publishes the Binder. Give this single
                // launch the full startup window; relaunching on each retry
                // races multiple ShizukuService processes and loses the Binder.
                if (completionMarker == SERVER_LAUNCH_MARKER) {
                    if (awaitBinder(BINDER_TIMEOUT_MS)) return ""
                    throw IOException(
                        "El canal de lanzamiento ADB se cerró y el Binder no apareció en "
                            + (BINDER_TIMEOUT_MS / 1000L) + " s.",
                        error
                    )
                }
                if (completionMarker != null && awaitBinder(1_500L)) return ""
                lastError = error
                runCatching { adb.disconnect() }
                Thread.sleep(300L)
                val endpoint = discover(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT, 5_000)
                    ?: throw IOException("ADB cerró el stream y no se pudo restablecer la conexión TLS.", error)
                if (!adb.connect(HOST, endpoint.port) && !adb.isConnected) {
                    throw IOException("No se pudo restablecer la sesión ADB después de cerrar el stream.", error)
                }
            }
        }
        throw lastError ?: IOException("No se pudo ejecutar el comando ADB.")
    }

    private fun IOException.isPeerClosedStream(): Boolean =
        generateSequence<Throwable>(this) { it.cause }
            .any {
                it.message?.contains("Stream closed", ignoreCase = true) == true ||
                    it.message?.contains("shell cerró antes de confirmar", ignoreCase = true) == true
            }

    private fun awaitBinder(timeoutMs: Long): Boolean {
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (runCatching { Shizuku.pingBinder() }.getOrDefault(false)) return true
            Thread.sleep(250L)
        }
        return runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL) == null) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL, "CodeSu · ADB inalámbrico", NotificationManager.IMPORTANCE_HIGH))
            }
        }
    }
}
