package com.codehub.app;

import android.app.Application;
import android.util.Log;
import coil.ImageLoader;
import coil.ImageLoaderFactory;
import com.google.firebase.FirebaseApp;
import com.google.firebase.appcheck.FirebaseAppCheck;
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.PrintWriter;

public class CodeHubApp extends Application implements ImageLoaderFactory {

    private File crashDir;
    // (CodeSu ahora vive en el módulo :codesu; el receptor de pantalla del
    // CodeSu viejo quedó retirado.)

    @Override
    public ImageLoader newImageLoader() {
        return new ImageLoader.Builder(this).crossfade(180).build();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (isCodeAssistantSessionProcess()) {
            // VoiceInteractionSession lives in an isolated, light process; do
            // not boot Echo, WorkManager, WebView/VPN or CodeSu there.
            initializeFirebaseAppCheck();
            CodeHubAssistantGateway.Companion.prepareCodeSuContext(this);
            CodeHubAssistantGateway.Companion.install(this);
            Log.i("CodeHub", "Assistant session process: initialized App Check only");
            return;
        }
        // Shizuku UserServices load the host Application in their privileged
        // app_process. Do not start Firebase, Echo, WorkManager, Web/VPN or
        // CodeSu's foreground helpers in that separate shell process.
        if (isCodeSuUserServiceProcess()) {
            Log.i("CodeHub", "Privileged CodeSu UserService process: skipping host app startup");
            return;
        }
        CodeHubAssistantGateway.Companion.prepareCodeSuContext(this);
        CodeHubAssistantGateway.Companion.install(this);
        try { LegacyAssistantCleanup.run(this); } catch (Throwable t) {
            Log.w("CodeHub", "No se pudieron limpiar todos los datos privados del asistente anterior", t);
        }
        // Animaciones de CodeHub a 1x, sin depender de la escala del dispositivo.
        try { MotionFix.INSTANCE.install(this); } catch (Throwable ignored) {}
        // Se instala antes de que CodeHub use Firebase o consulte la política
        // de versión. La distribución es por APK externo, por lo que Firebase
        // debe estar configurado sin exigir PLAY_RECOGNIZED/LICENSED.
        initializeFirebaseAppCheck();
        crashDir = getFilesDir();
        Thread.setDefaultUncaughtExceptionHandler(new CrashHandler(this));
        // Si quedó un crash.log de una sesión anterior que no pudo enviarse
        // (sin internet en el momento del crash), lo reintenta ahora.
        CrashReporter.flushPendingLog(this);
        // Reintenta los reportes de errores CodeSu que quedaron pendientes.
        try { com.codehub.app.codesu.engine.BotReporter.checkPreviousRun(this); } catch (Throwable ignored) {}
        // Arranque del reproductor Echo Nightly (módulo :echo): enciende Koin y
        // el WorkManager factory. DEFENSIVO: si falla, CodeHub sigue igual y
        // CodeHubBridge.openMusic cae al reproductor "slide" nativo.
        try {
            dev.brahmkshatriya.echo.EchoBoot.start(this);
        } catch (Throwable t) {
            Log.e("CodeHub", "Echo no arrancó (Koin): " + t, t);
        }
        // CodeSu (módulo :codesu, port completo de KillMyApps): inicializa su
        // Room DB, settings, executor y servicios de auto-kill. Defensivo.
        try {
            com.codehub.app.codesu.App.init(this);
        } catch (Throwable t) {
            Log.e("CodeHub", "CodeSu no arrancó: " + t, t);
        }
        // Unity Ads se inicializa en MainActivity (UnityAdsManager) tras el
        // gate de consentimiento UMP (ConsentManager).
        // Sync en 2do plano (FCM + ubicación) vía WorkManager — sin Foreground
        // Service, que en Android 15/16 se agota y crasheaba la app.
        try { CodeHubSyncScheduler.schedule(this); } catch (Throwable ignored) {}
        // Precarga adsblock.txt al abrir CodeHub: el servidor vive en Render
        // free tier (cold start) y así el Shield arranca con la lista ya en
        // el almacenamiento privado, sin esperar la descarga del primer filtro.
        try { CodeHubDnsVpnService.prefetchBlocklist(this); } catch (Throwable ignored) {}
    }

    private boolean isCodeSuUserServiceProcess() {
        String processName = null;
        // Read argv[0] first: Application.getProcessName() can report the host
        // package name while ActivityThread is being bootstrapped by app_process.
        try (InputStream input = new FileInputStream("/proc/self/cmdline")) {
            byte[] bytes = new byte[256];
            int count = input.read(bytes);
            if (count > 0) {
                int end = 0;
                while (end < count && bytes[end] != 0) end++;
                processName = new String(bytes, 0, end, java.nio.charset.StandardCharsets.UTF_8);
            }
        } catch (Exception ignored) { }
        if (processName == null || processName.isEmpty()) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                try { processName = Application.getProcessName(); } catch (Throwable ignored) { }
            }
        }
        if (processName == null) return false;
        return processName.endsWith(":codesu") || processName.endsWith(":apk-installer");
    }

    private boolean isCodeAssistantSessionProcess() {
        String processName = null;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            try { processName = Application.getProcessName(); } catch (Throwable ignored) { }
        }
        if (processName == null) {
            try (InputStream input = new FileInputStream("/proc/self/cmdline")) {
                byte[] bytes = new byte[256];
                int count = input.read(bytes);
                if (count > 0) {
                    int end = 0;
                    while (end < count && bytes[end] != 0) end++;
                    processName = new String(bytes, 0, end, java.nio.charset.StandardCharsets.UTF_8);
                }
            } catch (Exception ignored) { }
        }
        return processName != null && processName.endsWith(":code_assistant_session");
    }

    private void initializeFirebaseAppCheck() {
        try {
            FirebaseApp firebase = FirebaseApp.initializeApp(this);
            if (firebase != null) {
                FirebaseAppCheck.getInstance(firebase).installAppCheckProviderFactory(
                    PlayIntegrityAppCheckProviderFactory.getInstance());
            }
        } catch (Throwable t) {
            Log.w("CodeHub", "App Check no disponible; el backend mantiene el modo compatible", t);
        }
    }

    private static final class CrashHandler implements Thread.UncaughtExceptionHandler {
        private final Thread.UncaughtExceptionHandler previous =
            Thread.getDefaultUncaughtExceptionHandler();
        private final CodeHubApp app;

        CrashHandler(CodeHubApp app) { this.app = app; }

        /** Versión real del APK (versionName) en el crash.log — antes quedaba
         *  hardcodeada como 1.2.0 y los reportes de crash mostraban la versión
         *  equivocada (hoy la serie se sincroniza con sw.js: 7.x). */
        private String appVersion() {
            try { return app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName; }
            catch (Exception e) { return "1.2.0"; }
        }

        @Override
        public void uncaughtException(Thread t, Throwable e) {
            // Intento síncrono con timeout corto — el proceso está a punto de
            // morir, así que esto se hace ANTES de tocar el archivo/handler
            // anterior para maximizar la chance de que el reporte salga.
            boolean sent = false;
            try { sent = CrashReporter.reportFatal(app, t, e); } catch (Throwable ignored) {}
            if (sent) {
                Log.e("CodeHub", "UNCAUGHT: " + e.getMessage(), e);
                if (previous != null) previous.uncaughtException(t, e);
                return;
            }
            try {
                File dir = app.crashDir;
                if (dir == null) dir = app.getFilesDir();
                if (dir != null && !dir.exists()) dir.mkdirs();
                if (dir != null) {
                    File f = new File(dir, "crash.log");
                    PrintWriter pw = new PrintWriter(new FileWriter(f, true));
                    pw.println("=== UNCAUGHT EXCEPTION ===");
                    pw.println("Thread: " + t.getName());
                    pw.println("Time: " + System.currentTimeMillis());
                    pw.println("Device: " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                        + " (Android " + android.os.Build.VERSION.RELEASE + ", API " + android.os.Build.VERSION.SDK_INT + ")");
                    pw.println("App Version: " + appVersion());
                    e.printStackTrace(pw);
                    pw.println("========================");
                    pw.println();
                    pw.close();
                }
            } catch (Exception ignored) {}
            Log.e("CodeHub", "UNCAUGHT: " + e.getMessage(), e);
            if (previous != null) {
                previous.uncaughtException(t, e);
            }
        }
    }
}
