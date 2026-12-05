package com.codehub.app.codesu.util;

import android.content.Context;
import android.content.pm.PackageManager;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;

/** Starts the Shizuku-compatible server classes bundled in CodeHub's own APK. */
public final class CodeSuEmbeddedServer {
    private static final String SERVER_MAIN = "rikka.shizuku.server.ShizukuService";
    private static final long START_TIMEOUT_MS = 15_000L;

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

    /** Starts the bundled server as root; root is requested by the device's su manager. */
    public static String startAsRoot(Context context) {
        if (isConnected()) return "Servidor CodeSu ya está conectado.";
        String command = serverCommand(context, true);
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", "test \"$(id -u)\" = 0 || exit 77; " + command)
                    .redirectErrorStream(true).start();
            if (!process.waitFor(8, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return "El gestor Root no respondió al arranque del servidor.";
            }
            if (process.exitValue() != 0) {
                String detail = readOutput(process);
                return detail.isEmpty() ? "Root denegó el arranque del servidor CodeSu." : detail;
            }
            return awaitBinder()
                    ? "Servidor CodeSu iniciado con Root y Binder confirmado."
                    : "El proceso Root arrancó, pero CodeSu no recibió el Binder. Revisa el log del servidor.";
        } catch (Exception error) {
            return "No se pudo iniciar el servidor Root: " + message(error);
        } finally {
            if (process != null) process.destroy();
        }
    }

    private static String serverCommand(Context context, boolean detached) {
        String apk = quote(context.getApplicationInfo().sourceDir);
        String nativeDir = quote(context.getApplicationInfo().nativeLibraryDir);
        String launch = "CLASSPATH=" + apk + " /system/bin/app_process -Djava.class.path=" + apk
                + " -Dshizuku.library.path=" + nativeDir
                + " /system/bin --nice-name=codehub_codesu_server " + SERVER_MAIN;
        return detached
                ? "(trap '' HUP; " + launch
                    + " >/data/local/tmp/codesu-server-root.log 2>&1 </dev/null &)"
                : launch;
    }

    /** Comando que se puede pegar en PowerShell con ADB conectado al teléfono. */
    public static String adbStartCommand(Context context) {
        return "adb shell \"" + serverCommand(context, true) + "\"";
    }

    private static boolean awaitBinder() throws InterruptedException {
        long deadline = android.os.SystemClock.elapsedRealtime() + START_TIMEOUT_MS;
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (isConnected()) return true;
            Thread.sleep(250L);
        }
        return isConnected();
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
