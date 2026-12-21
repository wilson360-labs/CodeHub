package com.codehub.app.codesu.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;

/** Starts the Shizuku-compatible server classes bundled in CodeHub's own APK. */
public final class CodeSuEmbeddedServer {
    private static final String SERVER_MAIN = "rikka.shizuku.server.ShizukuService";
    private static final String SERVER_PROCESS_NAME = "codehub_codesu_server";
    private static final String PREFS = "codesu_embedded_server";
    private static final String PREF_ROOT_AUTOSTART = "root_autostart";
    private static final long START_TIMEOUT_MS = 25_000L;
    private static final long STOP_TIMEOUT_MS = 8_000L;
    private static final long SU_PROMPT_TIMEOUT_SECONDS = 30L;
    private static final Object LAUNCH_LOCK = new Object();

    private CodeSuEmbeddedServer() { }

    public static boolean isConnected() {
        try { return Shizuku.pingBinder(); }
        catch (RuntimeException ignored) { return false; }
    }

    /** True only when CodeHub can use the Binder for its CodeService operations. */
    public static boolean isAuthorized() {
        try {
            return Shizuku.pingBinder()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException ignored) { return false; }
    }

    /** Describes the actual UID backing the connected server. */
    public static String backend() {
        try {
            int uid = Shizuku.getUid();
            if (uid == 0) return "Root";
            if (uid == 2000) return "ADB / shell";
            return "UID " + uid;
        } catch (RuntimeException ignored) { return "desconocido"; }
    }

    /** Remembers that Root worked once, so BOOT_COMPLETED can recover it without a new prompt. */
    public static boolean isRootAutostartEnabled(Context context) {
        if (context == null) return false;
        try {
            return prefs(context).getBoolean(PREF_ROOT_AUTOSTART, false);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static void setRootAutostartEnabled(Context context, boolean enabled) {
        if (context == null) return;
        try {
            prefs(context).edit().putBoolean(PREF_ROOT_AUTOSTART, enabled).apply();
        } catch (RuntimeException ignored) {
        }
    }

    /**
     * Recovers the embedded server without showing a new Root prompt. Root is
     * preferred when it worked before; paired ADB is the second path.
     */
    public static boolean ensureStarted(Context context) {
        return ensureStarted(context, false);
    }

    /**
     * @param allowRootPrompt true only for an explicit user action (Iniciar /
     *                        Conectar tareas). Boot and background monitors never
     *                        ask for Root.
     */
    public static boolean ensureStarted(Context context, boolean allowRootPrompt) {
        if (context == null) return false;
        Context app = context.getApplicationContext();
        synchronized (LAUNCH_LOCK) {
            if (isAuthorized()) return true;

            boolean rootTried = false;
            if (isRootAutostartEnabled(app)) {
                rootTried = true;
                startAsRoot(app, isConnected());
                if (isAuthorized()) { CodeSuServerProfile.markRootSuccess(app); return true; }
            }

            // ADB auto-reconnect only on explicit user action. Background loops would spam
            // Android's wireless-debugging notification on every reconnect attempt.
            if (allowRootPrompt && CodeSuWirelessAdb.isPaired(app)) {
                if (CodeSuWirelessAdb.reconnectAndStartServer(app)) { CodeSuServerProfile.markAdbSuccess(app); return true; }
            }

            if (allowRootPrompt && !rootTried) {
                startAsRoot(app, isConnected());
                if (isAuthorized()) { CodeSuServerProfile.markRootSuccess(app); return true; }
                return false;
            }
            return false;
        }
    }

    /** Force-restarts a stale server after an authorized Binder fails to bind AIDL. */
    public static boolean restart(Context context) {
        if (context == null) return false;
        Context app = context.getApplicationContext();
        synchronized (LAUNCH_LOCK) {
            if (isRootAutostartEnabled(app)) {
                startAsRoot(app, true);
                if (isAuthorized()) return true;
            }
            if (CodeSuWirelessAdb.isPaired(app)) {
                return CodeSuWirelessAdb.reconnectAndStartServer(app, true);
            }
            return false;
        }
    }

    /** Starts the bundled server as root; root is requested by the device's su manager. */
    public static String startAsRoot(Context context) {
        return startAsRoot(context, false);
    }

    /**
     * @param forceRestart kills a stale server first. This is needed after an
     *                     APK update or when the Binder is alive but unauthorized.
     */
    public static String startAsRoot(Context context, boolean forceRestart) {
        if (context == null) return "No hay contexto para iniciar el servidor CodeSu.";
        Context app = context.getApplicationContext();
        synchronized (LAUNCH_LOCK) {
            if (!forceRestart && isAuthorized()) {
                return "Servidor CodeSu ya está conectado.";
            }
            if (!forceRestart && isConnected()) {
                forceRestart = true;
            }
            if (forceRestart) {
                if (!runSuCommand(stopCommand(), SU_PROMPT_TIMEOUT_SECONDS)) {
                    return "El gestor Root no permitió detener el servidor CodeSu anterior.";
                }
                try {
                    if (!awaitBinderGone(STOP_TIMEOUT_MS)) {
                        return "El servidor CodeSu anterior no cerró para aplicar la autorización nueva.";
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return "Interrumpido mientras se reiniciaba el servidor CodeSu.";
                }
            }

            String command = serverCommand(app, true);
            Process process = null;
            try {
                process = new ProcessBuilder("su", "-c",
                        "test \"$(id -u)\" = 0 || exit 77; " + command)
                        .redirectErrorStream(true).start();
                if (!process.waitFor(SU_PROMPT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    return "El gestor Root no respondió al arranque del servidor.";
                }
                if (process.exitValue() != 0) {
                    String detail = readOutput(process);
                    return detail.isEmpty() ? "Root denegó el arranque del servidor CodeSu." : detail;
                }
                boolean ready = awaitBinder();
                if (ready) {
                    setRootAutostartEnabled(app, true);
                    CodeSuServerProfile.markRootSuccess(app);
                    return "Servidor CodeSu iniciado con Root y Binder confirmado.";
                }
                return "El proceso Root arrancó, pero CodeSu no recibió el Binder. Revisa el log del servidor.";
            } catch (Exception error) {
                return "No se pudo iniciar el servidor Root: " + message(error);
            } finally {
                if (process != null) process.destroy();
            }
        }
    }

    private static String serverCommand(Context context, boolean detached) {
        String apk = quote(context.getApplicationInfo().sourceDir);
        String nativeDir = quote(context.getApplicationInfo().nativeLibraryDir);
        String launch = "CLASSPATH=" + apk + " /system/bin/app_process -Djava.class.path=" + apk
                + " -Dshizuku.library.path=" + nativeDir
                + " /system/bin --nice-name=" + SERVER_PROCESS_NAME + " " + SERVER_MAIN;
        return detached
                ? "(trap '' HUP; " + launch
                    + " >/data/local/tmp/codesu-server-root.log 2>&1 </dev/null &)"
                : launch;
    }

    /** Comando de arranque en segundo plano para el modo root ya autorizado. */
    public static String serverLaunchCommand(Context context) {
        if (context == null) return "";
        return serverCommand(context.getApplicationContext(), true);
    }

    private static String stopCommand() {
        return "for p in $(pidof " + SERVER_PROCESS_NAME + " 2>/dev/null); do kill $p 2>/dev/null; done; "
                + "sleep 1; "
                + "for p in $(pidof " + SERVER_PROCESS_NAME + " 2>/dev/null); do kill -9 $p 2>/dev/null; done; true";
    }

    private static boolean runSuCommand(String command, long timeoutSeconds) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true).start();
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return false;
            }
            return process.exitValue() == 0;
        } catch (Exception ignored) {
            return false;
        } finally {
            if (process != null) process.destroy();
        }
    }

    /** Comando que se puede pegar en PowerShell con ADB conectado al teléfono. */
    public static String adbStartCommand(Context context) {
        return "adb shell \"" + serverCommand(context, true) + "\"";
    }

    private static boolean awaitBinder() throws InterruptedException {
        long deadline = SystemClock.elapsedRealtime() + START_TIMEOUT_MS;
        while (SystemClock.elapsedRealtime() < deadline) {
            if (isConnected()) return true;
            Thread.sleep(250L);
        }
        return isConnected();
    }

    private static boolean awaitBinderGone(long timeoutMs) throws InterruptedException {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        while (SystemClock.elapsedRealtime() < deadline) {
            if (!isConnected()) return true;
            Thread.sleep(100L);
        }
        return !isConnected();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String readOutput(Process process) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            StringBuilder output = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null && output.length() < 600) {
                if (output.length() > 0) output.append('\n');
                output.append(line);
            }
            return output.toString();
        } catch (Exception ignored) { return ""; }
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static String message(Exception error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }
}
