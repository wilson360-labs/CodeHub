package com.codehub.app.codesu.service;

import android.os.IBinder;
import android.os.SystemClock;
import androidx.annotation.Keep;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;

import com.codehub.app.codesu.IKillAppService;
import com.codehub.app.codesu.util.CacheSafety;

/**
 * UserService de CodeSu que corre como shell en el proceso de Shizuku.
 * Protege los paquetes que CodeHub necesita vivos (host, Shizuku, shell y
 * providers de WebView): forzar su stop rompe el WebView de CodeHub porque
 * AMS los declara como dependencia de paquete (pkgDeps).
 */
@Keep
public class ShizukuUserService extends IKillAppService.Stub {

    private volatile Process activeCacheClearProcess;

    /** Enfriamiento del recorte global: evita purgas repetidas en cadena. */
    private static volatile long lastGlobalTrimAt = 0L;
    private static final long GLOBAL_TRIM_COOLDOWN_MS = 10L * 60L * 1000L;

    private static final long CACHE_CLEAR_BASE_TIMEOUT_MS = 30_000L;
    private static final long CACHE_CLEAR_MAX_TIMEOUT_MS = 45_000L;
    private static final long CACHE_CLEAR_BYTES_PER_EXTRA_5S = 100L * 1024L * 1024L;

    /**
     * Variantes del comando de Package Manager para borrar SOLO la caché.
     *
     * La app de referencia "Cache Cleaner" usa `pm clear --cache-only --user 0`.
     * Cada ROM ordena las opciones de forma distinta, así que se prueban en
     * orden hasta que una confirme "Success". Si ninguna sirve, se cancela:
     * nunca se cae a un borrado de datos.
     */
    private static final String[][] CACHE_CLEAR_VARIANTS = {
            {"/system/bin/cmd", "package", "clear", "--user", "%u", "--cache-only", "%p"},
            {"/system/bin/cmd", "package", "clear", "--cache-only", "--user", "%u", "%p"},
            {"/system/bin/pm", "clear", "--cache-only", "--user", "%u", "%p"},
            {"/system/bin/pm", "clear", "--user", "%u", "--cache-only", "%p"}
    };

    /** Paquete host donde vive el módulo (App.context no está inicializado aquí). */
    public static final String HOST_PACKAGE = "com.codehub.app";

    private static final String[] ENGINE_PROTECTED = {
            HOST_PACKAGE,
            "moe.shizuku.privileged.api",
            "com.android.shell",
    };

    private static final String[] WEBVIEW_PROVIDER_PREFIXES = {
            "com.google.android.webview",
            "com.android.webview",
            "com.google.android.trichromelibrary",
            "org.chromium.webview_shell",
    };

    private static final String[] CACHE_PROTECTED_PACKAGES = {
            "android", HOST_PACKAGE, "moe.shizuku.privileged.api",
            "com.android.systemui", "com.android.settings", "com.android.shell",
            "com.android.phone", "com.android.packageinstaller", "com.android.permissioncontroller",
            "com.google.android.gms", "com.google.android.gsf", "com.google.android.ims",
            "com.google.android.setupwizard", "com.google.android.vending",
    };

    /** CodeEngine solo puede leer/escribir estas claves; nada de shell arbitrario. */
    private static final String[] SETTING_NAMESPACES = {"global", "system", "secure"};
    private static final String[] ENGINE_SETTING_KEYS = {
            "window_animation_scale", "transition_animation_scale", "animator_duration_scale",
            "screen_brightness", "screen_brightness_mode",
    };

    private static boolean isProtectedTarget(String pkgName) {
        for (String protectedPkg : ENGINE_PROTECTED)
            if (protectedPkg.equals(pkgName))
                return true;
        for (String prefix : WEBVIEW_PROVIDER_PREFIXES)
            if (pkgName.startsWith(prefix))
                return true;
        return false;
    }

    private static boolean isProtectedCacheTarget(String pkgName) {
        if (pkgName == null || pkgName.trim().isEmpty()) return true;
        for (String protectedPkg : CACHE_PROTECTED_PACKAGES)
            if (protectedPkg.equals(pkgName)) return true;
        for (String prefix : WEBVIEW_PROVIDER_PREFIXES)
            if (pkgName.startsWith(prefix)) return true;
        if (pkgName.startsWith("com.android.providers.")
                || pkgName.startsWith("com.google.android.providers.")) return true;
        // Frameworks, OEM, IMS y WebView: borrarle la caché en caliente reinicia
        // o congela el equipo. CacheSafety concentra esa lista.
        return CacheSafety.isCritical(pkgName);
    }

    /** Uses PackageManager's cache-only operation in the Shizuku shell process. */
    @Override
    public int clearAppCache(String pkgName) {
        return clearAppCacheDetailed(pkgName).isEmpty() ? 1 : 0;
    }

    @Override
    public String clearAppCacheDetailed(String pkgName) {
        return clearAppCacheDetailedWithEstimate(pkgName, 0L);
    }

    @Override
    public String clearAppCacheDetailedWithEstimate(String pkgName, long estimatedCacheBytes) {
        if (isProtectedCacheTarget(pkgName)) return "Paquete protegido por seguridad.";
        // `cmd package clear --cache-only` waits for Package Manager's
        // IPackageDataObserver result. Do not use the hidden Binder fallback
        // here: its null observer only confirms that an async request was queued.
        String currentUser = runCacheClearCommand(pkgName, "current", estimatedCacheBytes);
        if (currentUser.isEmpty()) return "";
        // Un timeout no se reintenta con otro usuario: Package Manager puede
        // seguir ocupado y repetir la orden empeora la carga del sistema.
        if (currentUser.contains("límite de")) return currentUser;

        // Some vendor builds do not accept the `current` alias. Retry user 0,
        // then keep the hidden Binder call as a last fallback; the caller still
        // must verify an actual cache-size drop before reporting success.
        String userZero = runCacheClearCommand(pkgName, "0", estimatedCacheBytes);
        if (userZero.isEmpty()) return "";
        return "CodeService no pudo confirmar Package Manager para el usuario actual ni el usuario 0. "
                + currentUser + " | " + userZero;
    }

    /** Limpia caché por binder IPackageManager (vía ServiceManager en proceso Shizuku/shell). */
    private String tryBinderDeleteCache(String pkgName) {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method getService = sm.getMethod("getService", String.class);
            IBinder binder = (IBinder) getService.invoke(null, "package");
            if (binder == null) return "ServiceManager no devolvió PackageManager.";
            Class<?> stub = Class.forName("android.content.pm.IPackageManager$Stub");
            Method asInterface = stub.getMethod("asInterface", IBinder.class);
            Object pm = asInterface.invoke(null, binder);
            if (pm == null) return "No se pudo obtener IPackageManager.";
            for (Method m : pm.getClass().getMethods()) {
                if (!"deleteApplicationCacheFilesAsUser".equals(m.getName())) continue;
                Class<?>[] p = m.getParameterTypes();
                try {
                    m.setAccessible(true);
                    if (p.length == 3) {
                        m.invoke(pm, pkgName, 0, null);
                        Thread.sleep(250L);
                        return "";
                    } else if (p.length == 4) {
                        m.invoke(pm, pkgName, 0, null, null);
                        Thread.sleep(250L);
                        return "";
                    }
                } catch (InvocationTargetException ite) {
                    Throwable c = ite.getCause() == null ? ite : ite.getCause();
                    return "binder deleteAsUser: " + (c.getMessage() == null ? c.getClass().getSimpleName() : c.getMessage());
                }
            }
            for (Method m : pm.getClass().getMethods()) {
                if (!"deleteApplicationCacheFiles".equals(m.getName()) || m.getParameterTypes().length != 2) continue;
                try {
                    m.setAccessible(true);
                    m.invoke(pm, pkgName, null);
                    Thread.sleep(250L);
                    return "";
                } catch (InvocationTargetException ite) {
                    Throwable c = ite.getCause() == null ? ite : ite.getCause();
                    return "binder delete: " + (c.getMessage() == null ? c.getClass().getSimpleName() : c.getMessage());
                }
            }
            return "método binder no disponible";
        } catch (Exception e) {
            return "binder: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    /**
     * Ejecuta el borrado de caché con las variantes del comando de Package
     * Manager. Devuelve "" cuando una variante confirma "Success"; si ninguna
     * funciona devuelve el último error (nunca cae a borrar datos).
     */
    private String runCacheClearCommand(String pkgName, String user, long estimatedCacheBytes) {
        String lastError = "";
        for (String[] variant : CACHE_CLEAR_VARIANTS) {
            String[] command = new String[variant.length];
            for (int i = 0; i < variant.length; i++) {
                command[i] = variant[i].replace("%u", user).replace("%p", pkgName);
            }
            String result = runCacheClearVariant(command, estimatedCacheBytes);
            if (result.isEmpty()) return "";
            lastError = result;
            // Un timeout no se reintenta con otra variante: el comando anterior
            // pudo dejar Package Manager ocupado.
            if (result.contains("límite de")) break;
        }
        return lastError;
    }

    private String runCacheClearVariant(String[] command, long estimatedCacheBytes) {
        Process process = null;
        try {
            long extraSteps = Math.max(0L, estimatedCacheBytes) / CACHE_CLEAR_BYTES_PER_EXTRA_5S;
            long timeoutMs = Math.min(CACHE_CLEAR_MAX_TIMEOUT_MS,
                    CACHE_CLEAR_BASE_TIMEOUT_MS + extraSteps * 5_000L);
            process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start();
            activeCacheClearProcess = process;
            Process running = process;
            ByteArrayOutputStream captured = new ByteArrayOutputStream();
            Thread outputReader = new Thread(() -> {
                try (InputStream stream = running.getInputStream()) {
                    byte[] buffer = new byte[512];
                    int count;
                    while ((count = stream.read(buffer)) >= 0) {
                        if (count > 0) synchronized (captured) { captured.write(buffer, 0, count); }
                    }
                } catch (IOException ignored) { }
            }, "codesu-cache-pm-output");
            outputReader.setDaemon(true);
            outputReader.start();

            // Drain output while waiting; otherwise a full pipe can deadlock the package command.
            long deadline = SystemClock.elapsedRealtime() + timeoutMs;
            int exitCode;
            while (true) {
                try {
                    exitCode = running.exitValue();
                    break;
                } catch (IllegalThreadStateException processStillRunning) {
                    if (SystemClock.elapsedRealtime() >= deadline) {
                        running.destroy();
                        long destroyDeadline = SystemClock.elapsedRealtime() + 500L;
                        while (SystemClock.elapsedRealtime() < destroyDeadline) {
                            try { running.exitValue(); break; }
                            catch (IllegalThreadStateException processStillRunningAfterDestroy) { Thread.sleep(50L); }
                        }
                        try { running.exitValue(); }
                        catch (IllegalThreadStateException processStillRunningAfterTimeout) {
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) running.destroyForcibly();
                        }
                        try { outputReader.join(500L); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                        return "Package Manager superó el límite de " + (timeoutMs / 1000L)
                                + " s para esta app" + outputSuffix(captured);
                    }
                    Thread.sleep(100L);
                }
            }
            try { outputReader.join(1500L); } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return "Se interrumpió la lectura de respuesta de Package Manager.";
            }
            String output = outputSuffix(captured);
            if (exitCode != 0) {
                String lower = output.toLowerCase(java.util.Locale.ROOT);
                if (lower.contains("unknown option") || lower.contains("unrecognized option")
                        || lower.contains("usage:") || lower.contains("cache-only")) {
                    return "Este Android no admite borrar solo la caché (pm clear --cache-only). "
                            + "La operación se cancela para no tocar datos ni sesiones." + output;
                }
                return "Package Manager terminó con código " + exitCode + output;
            }
            if (!output.toLowerCase(java.util.Locale.ROOT).matches("(?s).*\\bsuccess\\b.*"))
                return "Package Manager no confirmó la limpieza" + output;
            return "";
        } catch (Exception e) {
            return "CodeService no pudo limpiar la caché: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        } finally {
            if (process != null) process.destroy();
            if (activeCacheClearProcess == process) activeCacheClearProcess = null;
        }
    }

    @Override
    public void cancelCurrentCacheClear() {
        Process process = activeCacheClearProcess;
        if (process != null) process.destroy();
    }

    @Override
    public String clearAppCacheBinder(String pkgName) {
        if (isProtectedCacheTarget(pkgName)) return "Paquete protegido por seguridad.";
        return tryBinderDeleteCache(pkgName);
    }

    @Override
    public String clearAppCacheShell(String pkgName, String user, long estimatedCacheBytes) {
        if (isProtectedCacheTarget(pkgName)) return "Paquete protegido por seguridad.";
        String u = (user == null || user.trim().isEmpty()) ? "0" : user.trim();
        return runCacheClearCommand(pkgName, u, estimatedCacheBytes);
    }

    @Override
    public String freeStorageAndNotify() {
        // Antes pedía 1 TB de espacio libre: eso dispara una purga desbocada del
        // sistema (y reinicios en algunos ROM). Ahora la petición está acotada.
        long requested = CacheSafety.DEFAULT_TRIM_BYTES;
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method getService = sm.getMethod("getService", String.class);
            IBinder binder = (IBinder) getService.invoke(null, "package");
            if (binder == null) return "ServiceManager no devolvió PackageManager.";
            Class<?> stub = Class.forName("android.content.pm.IPackageManager$Stub");
            Method asInterface = stub.getMethod("asInterface", IBinder.class);
            Object pm = asInterface.invoke(null, binder);
            if (pm == null) return "No se pudo obtener IPackageManager.";
            for (Method m : pm.getClass().getMethods()) {
                if (!"freeStorageAndNotify".equals(m.getName())) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length != 4) continue;
                try {
                    m.setAccessible(true);
                    m.invoke(pm, null, Long.valueOf(requested), Integer.valueOf(0), null);
                    Thread.sleep(500L);
                    return "";
                } catch (InvocationTargetException ite) {
                    Throwable c = ite.getCause() == null ? ite : ite.getCause();
                    return "freeStorageAndNotify: " + (c.getMessage() == null ? c.getClass().getSimpleName() : c.getMessage());
                }
            }
            return "freeStorageAndNotify no disponible";
        } catch (Exception e) {
            return "freeStorageAndNotify: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    @Override
    public String trimCaches(long bytes) {
        Process process = null;
        try {
            // Nunca una purga desbocada: el recorte global queda acotado y con
            // enfriamiento entre llamadas.
            long clamped = CacheSafety.clampTrimBytes(bytes);
            long now = SystemClock.elapsedRealtime();
            long last = lastGlobalTrimAt;
            if (last > 0L && now - last < GLOBAL_TRIM_COOLDOWN_MS) {
                long waitSeconds = (GLOBAL_TRIM_COOLDOWN_MS - (now - last)) / 1000L;
                return "Recorte global en enfriamiento · faltan " + waitSeconds + " s";
            }
            lastGlobalTrimAt = now;
            String arg = String.valueOf(clamped);
            process = new ProcessBuilder("/system/bin/cmd", "package", "trim-caches", arg)
                    .redirectErrorStream(true)
                    .start();
            activeCacheClearProcess = process;
            Process running = process;
            ByteArrayOutputStream captured = new ByteArrayOutputStream();
            Thread outputReader = new Thread(() -> {
                try (InputStream stream = running.getInputStream()) {
                    byte[] buffer = new byte[512];
                    int count;
                    while ((count = stream.read(buffer)) >= 0) {
                        if (count > 0) synchronized (captured) { captured.write(buffer, 0, count); }
                    }
                } catch (IOException ignored) { }
            }, "codesu-trim-output");
            outputReader.setDaemon(true);
            outputReader.start();
            boolean finished = waitForProcess(running, 60_000L);
            try { outputReader.join(1500L); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            if (!finished) {
                destroyProcessTree(running);
                return "trim-caches superó 60 s" + outputSuffix(captured);
            }
            int exit = -1;
            try { exit = running.exitValue(); } catch (Exception ignored) { }
            String output = outputSuffix(captured);
            if (exit != 0) return "trim-caches terminó con código " + exit + output;
            return "";
        } catch (Exception e) {
            return "trim-caches: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        } finally {
            if (process != null) destroyProcessTree(process);
            if (activeCacheClearProcess == process) activeCacheClearProcess = null;
        }
    }

    @Override
    public String getSystemSetting(String namespace, String key) {
        String invalid = validateSetting(namespace, key);
        if (invalid != null) return invalid;
        return runShortCommand(new String[]{"/system/bin/settings", "get", namespace, key}, true);
    }

    @Override
    public String setSystemSetting(String namespace, String key, String value) {
        String invalid = validateSetting(namespace, key);
        if (invalid != null) return invalid;
        if (value == null || value.length() > 24 || !value.matches("[0-9.]+"))
            return "Valor de ajuste no permitido.";
        return runShortCommand(new String[]{"/system/bin/settings", "put", namespace, key, value}, false);
    }

    @Override
    public String forceDeviceIdle(boolean force) {
        String action = force ? "force-idle" : "unforce";
        return runShortCommand(new String[]{"/system/bin/cmd", "deviceidle", action}, false);
    }

    private static String validateSetting(String namespace, String key) {
        boolean validNamespace = false;
        for (String candidate : SETTING_NAMESPACES)
            if (candidate.equals(namespace)) validNamespace = true;
        if (!validNamespace) return "Espacio de ajuste no permitido.";
        boolean validKey = false;
        for (String candidate : ENGINE_SETTING_KEYS)
            if (candidate.equals(key)) validKey = true;
        return validKey ? null : "Clave de ajuste no permitida.";
    }

    /** Comando corto y acotado para CodeEngine; salida máxima 240 caracteres. */
    private String runShortCommand(String[] command, boolean returnOutput) {
        Process process = null;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
            final Process running = process;
            ByteArrayOutputStream captured = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                try (InputStream stream = running.getInputStream()) {
                    byte[] buffer = new byte[256];
                    int count;
                    while ((count = stream.read(buffer)) >= 0)
                        synchronized (captured) { captured.write(buffer, 0, count); }
                } catch (IOException ignored) { }
            }, "codesu-engine-command");
            reader.setDaemon(true);
            reader.start();
            long deadline = SystemClock.elapsedRealtime() + 8_000L;
            boolean finished = false;
            while (SystemClock.elapsedRealtime() < deadline) {
                try {
                    process.exitValue();
                    finished = true;
                    break;
                } catch (IllegalThreadStateException stillRunning) {
                    try { Thread.sleep(50L); }
                    catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
                }
            }
            if (!finished) {
                destroyProcessTree(running);
                return "El comando superó 8 s";
            }
            try { reader.join(500L); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            int exit = -1;
            try { exit = running.exitValue(); } catch (Exception ignored) { }
            String raw;
            synchronized (captured) {
                raw = new String(captured.toByteArray(), java.nio.charset.StandardCharsets.UTF_8).trim();
            }
            if (exit != 0) {
                String tail = raw.isEmpty() ? "" : raw.substring(0, Math.min(raw.length(), 240));
                return "código " + exit + (tail.isEmpty() ? "" : ": " + tail);
            }
            if (!returnOutput) return "";
            if ("null".equalsIgnoreCase(raw)) return "";
            return raw.length() > 240 ? raw.substring(0, 240) : raw;
        } catch (Exception e) {
            return (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        } finally {
            if (process != null) destroyProcessTree(process);
        }
    }

    private boolean waitForProcess(Process running, long timeoutMs) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        while (true) {
            try {
                running.exitValue();
                return true;
            } catch (IllegalThreadStateException stillRunning) {
                if (SystemClock.elapsedRealtime() >= deadline) return false;
                try { Thread.sleep(100L); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); return false; }
            }
        }
    }

    private void destroyProcessTree(Process running) {
        try { running.destroy(); } catch (Exception ignored) { }
        long destroyDeadline = SystemClock.elapsedRealtime() + 500L;
        while (SystemClock.elapsedRealtime() < destroyDeadline) {
            try { running.exitValue(); break; }
            catch (IllegalThreadStateException still) { try { Thread.sleep(50L); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; } }
        }
        try { running.exitValue(); }
        catch (IllegalThreadStateException still) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                try { running.destroyForcibly(); } catch (Exception ignored) { }
            }
        }
    }

    private static String outputSuffix(ByteArrayOutputStream captured) {
        String output;
        synchronized (captured) {
            output = new String(captured.toByteArray(), java.nio.charset.StandardCharsets.UTF_8).trim();
        }
        if (output.isEmpty()) return "";
        if (output.length() > 240) output = output.substring(0, 240) + "…";
        return ": " + output;
    }

    private static boolean isProtectedSystemPackage(String pkg) {
        if (pkg == null) return true;
        String[] protectedPackages = {
                HOST_PACKAGE, "android", "com.android.systemui", "com.android.settings",
                "com.android.shell", "com.android.phone", "com.android.permissioncontroller",
                "com.android.packageinstaller", "com.google.android.gms", "com.google.android.gsf",
                "com.google.android.vending", "moe.shizuku.privileged.api",
                "com.android.launcher3", "com.sec.android.app.launcher",
                "com.google.android.apps.nexuslauncher", "com.miui.home",
                "com.oppo.launcher", "com.huawei.android.launcher", "com.motorola.launcher3",
                "com.google.android.inputmethod.latin", "com.samsung.android.honeyboard"
        };
        for (String item : protectedPackages) if (item.equals(pkg)) return true;
        return pkg.startsWith("com.android.providers.") || pkg.startsWith("com.google.android.providers.")
                || pkg.startsWith("com.android.system.") || pkg.startsWith("com.google.android.webview")
                || pkg.startsWith("com.android.webview") || pkg.startsWith("com.google.android.trichromelibrary")
                || pkg.startsWith("com.android.launcher") || pkg.startsWith("com.google.android.inputmethod");
    }

    /** Reversible per-user system-app disable/enable. It never uninstalls APKs. */
    @Override
    public String manageSystemApp(String packageName, int action) {
        if (packageName == null || !packageName.matches("[A-Za-z0-9._]+"))
            return "Nombre de paquete no válido.";
        if (isProtectedSystemPackage(packageName)) return "App protegida por seguridad.";
        if (action < 0 || action > 3) return "Acción no válida.";
        Process listing = null;
        try {
            listing = new ProcessBuilder("/system/bin/cmd", "package", "list", "packages", "-s", "-u")
                    .redirectErrorStream(true).start();
            ByteArrayOutputStream listed = new ByteArrayOutputStream();
            try (InputStream stream = listing.getInputStream()) {
                byte[] buffer = new byte[2048];
                int count;
                while ((count = stream.read(buffer)) >= 0) if (count > 0) listed.write(buffer, 0, count);
            }
            long deadline = SystemClock.elapsedRealtime() + 10_000L;
            while (true) {
                try { listing.exitValue(); break; }
                catch (IllegalThreadStateException running) {
                    if (SystemClock.elapsedRealtime() >= deadline) {
                        listing.destroy();
                        return "Package Manager tardó demasiado.";
                    }
                    Thread.sleep(50L);
                }
            }
            boolean systemPackage = false;
            for (String line : listed.toString("UTF-8").split("\\r?\\n"))
                if (line.trim().equals("package:" + packageName)) { systemPackage = true; break; }
            if (!systemPackage) return "Solo se permiten apps del sistema detectadas por Package Manager.";

            String operation = action == 0 ? "disable-user" : action == 1 ? "enable"
                    : action == 2 ? "uninstall" : "install-existing";
            Process command = new ProcessBuilder("/system/bin/cmd", "package", operation,
                    "--user", "current", packageName).redirectErrorStream(true).start();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            Process runningCommand = command;
            Thread reader = new Thread(() -> {
                try (InputStream stream = runningCommand.getInputStream()) {
                    byte[] buffer = new byte[1024];
                    int count;
                    while ((count = stream.read(buffer)) >= 0) if (count > 0) synchronized (output) { output.write(buffer, 0, count); }
                } catch (IOException ignored) { }
            }, "codesu-debloater-output");
            reader.setDaemon(true);
            reader.start();
            deadline = SystemClock.elapsedRealtime() + 15_000L;
            int exit;
            while (true) {
                try { exit = command.exitValue(); break; }
                catch (IllegalThreadStateException running) {
                    if (SystemClock.elapsedRealtime() >= deadline) {
                        command.destroy();
                        return "La operación superó 15 segundos.";
                    }
                    Thread.sleep(80L);
                }
            }
            try { reader.join(700L); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            String message;
            synchronized (output) { message = output.toString("UTF-8").trim(); }
            if (exit != 0) return message.isEmpty() ? "Package Manager rechazó la operación." : message;
            return "OK: " + (message.isEmpty() ? "Operación completada para este usuario." : message);
        } catch (Exception e) {
            return "CodeService no pudo completar la operación: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        } finally {
            if (listing != null) listing.destroy();
        }
    }

    @Override
    public boolean killApp(String pkgName, int level) {
        if (isProtectedTarget(pkgName))
            return false;
        Process process = null;
        try {
            process = Runtime.getRuntime().exec(new String[]{"sh"});
            OutputStream os = process.getOutputStream();

            appendKillCommands(os, pkgName, level);

            os.write("exit\n".getBytes());
            os.flush();
            os.close();
            process.getInputStream().close();
            process.getErrorStream().close();
            process.waitFor();
            return process.exitValue() == 0;
        } catch (Exception e) {
            return false;
        } finally {
            if (process != null) {
                process.destroyForcibly();
            }
        }
    }

    @Override
    public int killListOfApps(List<String> packages, int level) {
        if (packages == null || packages.isEmpty())
            return 0;

        Process process = null;
        try {
            process = Runtime.getRuntime().exec(new String[]{"sh"});
            OutputStream os = process.getOutputStream();
            boolean killedSelf = false;

            for (String pkg : packages) {
                if (HOST_PACKAGE.equals(pkg)) {
                    killedSelf = true;
                    continue;
                }
                if (isProtectedTarget(pkg))
                    continue;
                appendKillCommands(os, pkg, level);
            }

            os.write("exit\n".getBytes());
            os.flush();
            os.close();
            process.getInputStream().close();
            process.getErrorStream().close();
            process.waitFor();
            return killedSelf ? 1 : 0;
        } catch (Exception e) {
            return -1;
        } finally {
            if (process != null) {
                process.destroyForcibly();
            }
        }
    }

    private static void appendKillCommands(OutputStream os, String pkgName, int level) throws IOException {
        switch (level) {
            case 0:
                os.write(("am kill " + pkgName + "\n").getBytes());
                os.write(("am set-inactive " + pkgName + " true\n").getBytes());
                break;

            case 2:
                os.write(("am force-stop " + pkgName + "\n").getBytes());
                os.write(("cmd package suspend " + pkgName + " 2>/dev/null && cmd package unsuspend " + pkgName + " 2>/dev/null\n").getBytes());
                break;

            case 1:
            default:
                os.write(("am force-stop " + pkgName + "\n").getBytes());
                break;
        }
    }
}
