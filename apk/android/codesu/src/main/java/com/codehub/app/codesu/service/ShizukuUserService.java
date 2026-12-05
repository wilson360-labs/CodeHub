package com.codehub.app.codesu.service;

import android.os.IBinder;
import android.os.Binder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import androidx.annotation.Keep;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.codehub.app.codesu.ICacheClearCallback;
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

    /** Package Manager puede tardar; no se ejecuta en el hilo Binder de CodeService. */
    private static final ExecutorService CACHE_CLEAR_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "codesu-cache-package-manager");
        thread.setDaemon(true);
        return thread;
    });

    private volatile Process activeCacheClearProcess;

    /** Enfriamiento del recorte global: evita purgas repetidas en cadena. */
    private static volatile long lastGlobalTrimAt = 0L;
    private static final long GLOBAL_TRIM_COOLDOWN_MS = 10L * 60L * 1000L;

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
            "com.google.android.dialer", "com.google.android.apps.messaging",
            "com.samsung.android.dialer", "com.samsung.android.messaging",
            "com.samsung.android.honeyboard", "com.miui.home", "com.oppo.launcher",
            "com.huawei.android.launcher", "com.motorola.launcher3", "com.vivo.launcher",
            "com.bbk.launcher2", "com.asus.launcher", "com.zui.launcher",
            "com.android.contacts", "com.android.mms",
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
        // Match Cache-Cleaner's Shizuku route: invoke IPackageManager directly.
        // The callback is intentionally omitted: the caller verifies the cache
        // drop asynchronously, avoiding pm's synchronous observer wait.
        return tryBinderDeleteCache(pkgName, 0);
    }

    /** Encola el borrado IPackageManager y responde cuando la llamada privilegiada termina. */
    @Override
    public void clearAppCacheAsync(String pkgName, ICacheClearCallback callback) {
        if (callback == null) return;
        if (isProtectedCacheTarget(pkgName)) {
            notifyCacheClear(callback, pkgName, "Paquete protegido por seguridad.");
            return;
        }
        try {
            CACHE_CLEAR_EXECUTOR.execute(() ->
                    notifyCacheClear(callback, pkgName, tryBinderDeleteCache(pkgName, 0)));
        } catch (RuntimeException rejected) {
            notifyCacheClear(callback, pkgName, "CodeService no pudo poner la solicitud en cola.");
        }
    }

    private static void notifyCacheClear(ICacheClearCallback callback, String pkgName, String error) {
        try { callback.onComplete(pkgName, error == null ? "" : error); }
        catch (android.os.RemoteException ignored) { }
    }

    /** Limpia caché por binder IPackageManager (vía ServiceManager en proceso Shizuku/shell). */
    private String tryBinderDeleteCache(String pkgName, int userId) {
        if (pkgName == null || !pkgName.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))
            return "Nombre de paquete no válido.";
        if (userId < 0) return "Identificador de usuario no válido.";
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
                if (p.length != 3 || p[0] != String.class || p[1] != int.class
                        || !android.os.IInterface.class.isAssignableFrom(p[2])) continue;
                try {
                    CountDownLatch completed = new CountDownLatch(1);
                    AtomicReference<Boolean> removed = new AtomicReference<>();
                    String descriptor = "android.content.pm.IPackageDataObserver";
                    Class<?> observerStub = Class.forName(descriptor + "$Stub");
                    CacheObserverBinder observerBinder = new CacheObserverBinder(descriptor, IBinder.FIRST_CALL_TRANSACTION,
                            completed, removed, pkgName);
                    Method observerAsInterface = observerStub.getMethod("asInterface", IBinder.class);
                    Object observer = observerAsInterface.invoke(null, observerBinder);
                    m.setAccessible(true);
                    m.invoke(pm, pkgName, userId, observer);
                    if (!completed.await(90L, TimeUnit.SECONDS))
                        return "Android aceptó la solicitud, pero Package Manager no confirmó su finalización en 90 s.";
                    return Boolean.TRUE.equals(removed.get()) ? ""
                            : "Package Manager informó que no pudo borrar la caché.";
                } catch (InvocationTargetException ite) {
                    Throwable c = ite.getCause() == null ? ite : ite.getCause();
                    return "binder deleteAsUser: " + (c.getMessage() == null ? c.getClass().getSimpleName() : c.getMessage());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return "Limpieza interrumpida mientras Package Manager procesaba la solicitud.";
                }
            }
            return "deleteApplicationCacheFilesAsUser(String, int, observer) no disponible";
        } catch (Exception e) {
            return "binder: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    /** Real Binder endpoint for the hidden IPackageDataObserver callback. */
    private static final class CacheObserverBinder extends Binder {
        private final String descriptor;
        private final int transaction;
        private final CountDownLatch completed;
        private final AtomicReference<Boolean> removed;
        private final String expectedPackage;

        CacheObserverBinder(String descriptor, int transaction, CountDownLatch completed,
                            AtomicReference<Boolean> removed, String expectedPackage) {
            this.descriptor = descriptor;
            this.transaction = transaction;
            this.completed = completed;
            this.removed = removed;
            this.expectedPackage = expectedPackage;
            attachInterface(null, descriptor);
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(descriptor);
                return true;
            }
            if (code != transaction) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(descriptor);
            String packageName = data.readString();
            boolean success = data.readInt() != 0;
            if (expectedPackage.equals(packageName)) removed.set(success);
            completed.countDown();
            if (reply != null) reply.writeNoException();
            return true;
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
        return tryBinderDeleteCache(pkgName, 0);
    }

    @Override
    public String clearAppCacheShell(String pkgName, String user, long estimatedCacheBytes) {
        if (isProtectedCacheTarget(pkgName)) return "Paquete protegido por seguridad.";
        int userId;
        try { userId = (user == null || user.trim().isEmpty()) ? 0 : Integer.parseInt(user.trim()); }
        catch (NumberFormatException invalidUser) { return "Identificador de usuario no válido."; }
        return tryBinderDeleteCache(pkgName, userId);
    }

    /** Detiene únicamente el servidor CodeSu que inició este módulo. */
    @Override
    public String stopCodeSuServer() {
        try {
            Thread stopper = new Thread(() -> {
                try {
                    Thread.sleep(400L); // Permite que el cliente reciba la respuesta AIDL.
                    Process stop = new ProcessBuilder("/system/bin/sh", "-c",
                            "for pid in $(pidof codehub_codesu_server 2>/dev/null); do "
                                    + "/system/bin/kill -TERM \"$pid\" 2>/dev/null; done")
                            .redirectErrorStream(true).start();
                    stop.waitFor(2L, java.util.concurrent.TimeUnit.SECONDS);
                    stop.destroy();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (Exception ignored) { }
            }, "codesu-stop-server");
            stopper.setDaemon(true);
            stopper.start();
            return "Parada del servidor CodeSu solicitada.";
        } catch (RuntimeException error) {
            return "No se pudo detener CodeSu: "
                    + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
        }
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
