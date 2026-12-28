package com.codehub.app.codesu.util;

import android.content.ComponentName;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import com.codehub.app.codesu.App;
import com.codehub.app.codesu.ICacheClearCallback;
import com.codehub.app.codesu.IKillAppService;
import com.codehub.app.codesu.model.AppInfo;
import com.codehub.app.codesu.service.ShizukuUserService;
import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;
import rikka.shizuku.SystemServiceHelper;

public class ShizukuPlusUtils {

    private static final String TAG = "CodeSuUserService";
    private static final long SERVICE_BIND_TIMEOUT_SECONDS = 15L;
    private static final int SERVICE_BIND_ATTEMPTS = 2;
    private static final ExecutorService CACHE_CLEAR_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "codesu-cache-shizuku-request");
        thread.setDaemon(true);
        return thread;
    });

    private static volatile IKillAppService killAppService = null;
    private static volatile String lastBindError = "";
    private static volatile boolean lastBindTransient = false;
    private static final java.util.concurrent.atomic.AtomicInteger BIND_GENERATION =
            new java.util.concurrent.atomic.AtomicInteger();

    /**
     * One connection object per attempt. A late callback from an older attempt
     * is ignored, so it cannot satisfy or cancel a newer bind.
     */
    private static final class BindAttempt implements ServiceConnection {
        private final int generation;
        private final CountDownLatch latch = new CountDownLatch(1);
        private volatile boolean callbackReceived;

        private BindAttempt(int generation) {
            this.generation = generation;
        }

        private boolean isCurrent() {
            return generation == BIND_GENERATION.get();
        }

        private void finish() {
            callbackReceived = true;
            latch.countDown();
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            if (!isCurrent()) return;
            try {
                if (service == null || !service.isBinderAlive()) {
                    killAppService = null;
                    lastBindError = "Android devolvió un Binder nulo o inactivo para CodeService.";
                } else {
                    String descriptor = service.getInterfaceDescriptor();
                    if (!"com.codehub.app.codesu.IKillAppService".equals(descriptor)) {
                        killAppService = null;
                        lastBindError = "El Binder enlazado no coincide con IKillAppService ("
                                + descriptor + "). Reinstala el build completo de CodeHub.";
                    } else {
                        killAppService = IKillAppService.Stub.asInterface(service);
                        lastBindError = killAppService == null
                                ? "No se pudo crear el proxy AIDL de CodeService."
                                : "";
                    }
                }
            } catch (Exception error) {
                killAppService = null;
                lastBindError = describe(error);
            } finally {
                finish();
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            if (!isCurrent()) return;
            killAppService = null;
            lastBindError = "Android desconectó el proceso AIDL de CodeService.";
            finish();
        }

        @Override
        public void onBindingDied(ComponentName name) {
            if (!isCurrent()) return;
            killAppService = null;
            lastBindError = "Android terminó el enlace AIDL de CodeService. Vuelve a conectar las tareas.";
            finish();
        }

        @Override
        public void onNullBinding(ComponentName name) {
            if (!isCurrent()) return;
            killAppService = null;
            lastBindError = "El motor de permisos completó el enlace sin entregar el servicio AIDL de CodeService.";
            finish();
        }
    }

    private static Shizuku.UserServiceArgs userServiceArgs() {
        // Lazy: App.context solo existe tras App.init() (CodeHubApp.onCreate).
        return new Shizuku.UserServiceArgs(new ComponentName(App.context.getPackageName(), ShizukuUserService.class.getName()))
                .daemon(false)
                .processNameSuffix("codesu")
                .debuggable(false)
                // 8: la interfaz AIDL añadió get/setSystemSetting y forceDeviceIdle.
                // 9: recrea instancias previas que iniciaban toda la app anfitriona.
                // 10: enruta la limpieza por ShizukuBinderWrapper desde el manager.
                // 11: AIDL clearAppCacheWithFallback (binder + pm clear --cache-only).
                // 12: AIDL deepClearApp / scanJunk / cleanJunk (medición real en disco).
                // 13: extensión de ACC para ejecutar su script incluido en CodeService.
                // 14: disyuntor de `cmd package clear`, binder primero, sin trim global.
                // 15: AIDL Game Mode (`cmd game`) y liberación suave de RAM gaming (`am kill`).
                .version(15);
    }

    public static boolean checkShizuku() {
        return CodeSuEmbeddedServer.isAuthorized();
    }

    /** Whether the restricted CodeService AIDL process is already bound and ready. */
    public static boolean isCodeServiceConnected() {
        IKillAppService service = killAppService;
        return checkShizuku() && service != null && service.asBinder().isBinderAlive();
    }

    /** Starts CodeSu's restricted AIDL UserService after Shizuku has authorized this app. */
    public static boolean startCodeSuService() {
        return ensureServiceBound();
    }

    /** A concrete reason for the most recent UserService bind failure. */
    public static String getLastServiceError() {
        return lastBindError == null ? "" : lastBindError;
    }

    /** True when the Binder dropped mid-bind (Wi-Fi loss, reboot, temporary root). */
    public static boolean isLastBindTransient() {
        return lastBindTransient;
    }

    private static synchronized boolean ensureServiceBound() {
        if (isCodeServiceConnected())
            return true;
        killAppService = null;
        lastBindTransient = !checkShizuku();
        if (lastBindTransient) {
            lastBindError = "El Binder de CodeService cayó (Wi-Fi, reinicio o root temporal). "
                    + "Reconecta el servidor y toca «Revivir servidor guardado».";
            return false;
        }

        if (bindAttempts(SERVICE_BIND_ATTEMPTS)) return true;

        // Keep the already-authorized Binder intact. Restarting it after every
        // AIDL timeout reconnects wireless ADB and makes Android emit its
        // Developer options notification again. Recovery is retried by the
        // caller; an explicit reconnect action can still restart the server.
        if (lastBindTransient) {
            Log.w(TAG, lastBindError);
            return false;
        }
        Log.e(TAG, lastBindError);
        // Reconexiones en segundo plano son silenciosas: no encolar reportes CS-001
        // como crashes falsos en Telegram ni generar notificaciones.
        return false;
    }

    private static boolean bindAttempts(int attempts) {
        boolean blockingMain = Looper.myLooper() == Looper.getMainLooper();
        Shizuku.setSynchronousBindCallbacks(blockingMain);
        try {
            for (int attempt = 0; attempt < attempts; attempt++) {
                if (attempt > 0) {
                    try { Thread.sleep(350L); }
                    catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
                int generation = BIND_GENERATION.incrementAndGet();
                BindAttempt connection = new BindAttempt(generation);
                lastBindError = "Solicitud aceptada; esperando el servicio AIDL de CodeService.";
                try {
                    Shizuku.bindUserService(userServiceArgs(), connection);
                    boolean callbackReceived = false;
                    long remainingNanos = java.util.concurrent.TimeUnit.SECONDS.toNanos(SERVICE_BIND_TIMEOUT_SECONDS);
                    while (remainingNanos > 0 && !connection.callbackReceived) {
                        if (!checkShizuku()) {
                            lastBindTransient = true;
                            break;
                        }
                        long sliceNanos = Math.min(remainingNanos,
                                java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(500L));
                        remainingNanos -= sliceNanos;
                        try {
                            connection.latch.await(sliceNanos, java.util.concurrent.TimeUnit.NANOSECONDS);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            unbind(connection);
                            return false;
                        }
                    }
                    callbackReceived = connection.callbackReceived;
                    boolean connected = callbackReceived && killAppService != null
                            && killAppService.asBinder().isBinderAlive();
                    if (connected) return true;
                    if (lastBindTransient) {
                        lastBindError = "Enlace AIDL interrumpido: el Binder de CodeService cayó durante la conexión "
                                + "(Wi-Fi, depuración inalámbrica o root temporal). Vuelve a conectar y reintenta.";
                    } else if (!callbackReceived) {
                        lastBindError = "Timeout de " + SERVICE_BIND_TIMEOUT_SECONDS
                                + " s: Android no confirmó el enlace con CodeService. "
                                + "Revisa el inicio del UserService en el servidor.";
                    } else if (lastBindError == null || lastBindError.isEmpty()) {
                        lastBindError = "Android notificó el enlace, pero el Binder AIDL de CodeService quedó inactivo.";
                    }
                    unbind(connection);
                    if (lastBindTransient) return false;
                } catch (Exception error) {
                    lastBindError = describe(error);
                    unbind(connection);
                    if (error instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
            }
            return false;
        } finally {
            Shizuku.setSynchronousBindCallbacks(false);
        }
    }

    private static void unbind(ServiceConnection connection) {
        try {
            Shizuku.unbindUserService(userServiceArgs(), connection, false);
        } catch (Exception cleanupError) {
            Log.w(TAG, "Falló la limpieza del enlace incompleto", cleanupError);
        }
    }

    private static String describe(Throwable error) {
        String message = error.getMessage();
        if (message != null) message = message.replaceAll("(?i)shizuku", "CodeService");
        return "No se pudo enlazar CodeService: "
                + (message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message.trim());
    }

    public static boolean killApp(String pkgName, int level) {
        if (!ensureServiceBound())
            return false;
        try {
            return killAppService.killApp(pkgName, level);
        } catch (Exception e) {
            return false;
        }
    }

    public static int killListOfApps(List<AppInfo> appList, int level) {
        if (!ensureServiceBound())
            return -1;
        try {
            List<String> pkgList = new ArrayList<>(appList.size());
            for (AppInfo app : appList) {
                pkgList.add(app.getPkgName());
            }
            return killAppService.killListOfApps(pkgList, level);
        } catch (Exception e) {
            return -1;
        }
    }

    /** Mismo servicio seguro, sin crear AppInfo/iconos para cierres automáticos de Code Engine. */
    public static int killPackages(List<String> packageNames, int level) {
        if (!ensureServiceBound()) return -1;
        try {
            return killAppService.killListOfApps(packageNames, level);
        } catch (Exception e) {
            return -1;
        }
    }

    /** Returns 1 when the package manager confirms a cache clear, 0 on failure, -1 if Shizuku is unavailable. */
    public static int clearAppCache(String packageName) {
        return clearAppCacheDetailed(packageName).isEmpty() ? 1 : 0;
    }

    public static String clearAppCacheDetailed(String packageName) {
        return clearAppCacheDetailed(packageName, 0L);
    }

    public static String manageSystemApp(String packageName, int action) {
        if (!ensureServiceBound()) return "CodeService no está conectado.";
        try {
            String result = killAppService.manageSystemApp(packageName, action);
            return result == null ? "CodeService no devolvió resultado." : result;
        } catch (Exception e) {
            return "No se pudo administrar la app: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    public static String clearAppCacheDetailed(String packageName, long estimatedCacheBytes) {
        if (!ensureServiceBound()) return "CodeService no está conectado.";
        try {
            String result = killAppService.clearAppCacheDetailedWithEstimate(packageName, estimatedCacheBytes);
            return result == null ? "El administrador de paquetes no devolvió resultado." : result;
        } catch (Exception e) {
            return "CodeService no pudo ejecutar la limpieza: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    /** CodeService AIDL routes the request; Cache-Cleaner's Shizuku wrapper performs it. */
    public static String clearAppCacheAsyncAndWait(String packageName, long timeoutMs)
            throws InterruptedException {
        if (!ensureServiceBound()) return "CodeService no está conectado.";
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<String> result =
                new java.util.concurrent.atomic.AtomicReference<>("CodeService no confirmó la solicitud.");
        try {
            ICacheClearCallback.Stub callback = new ICacheClearCallback.Stub() {
                @Override public void onRequestClear(String requestedPackage) {
                    try {
                        CACHE_CLEAR_EXECUTOR.execute(() -> {
                            String error = packageName.equals(requestedPackage)
                                    ? clearAppCacheThroughShizuku(requestedPackage)
                                    : "CodeService solicitó un paquete distinto.";
                            finishCacheClear(packageName, requestedPackage, error, result, completed);
                        });
                    } catch (RuntimeException rejected) {
                        finishCacheClear(packageName, requestedPackage,
                                "CodeHub no pudo poner la solicitud Shizuku en cola.", result, completed);
                    }
                }

                @Override public void onComplete(String completedPackage, String error) {
                    finishCacheClear(packageName, completedPackage,
                            error == null ? "" : error, result, completed);
                }
            };
            killAppService.clearAppCacheAsync(packageName, callback);
            if (!completed.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS))
                return "CodeService no completó la solicitud Shizuku dentro de "
                        + (timeoutMs / 1000L) + " s.";
            String primary = result.get();
            if (primary == null || primary.isEmpty()) return "";
            if (primary.contains("protegido")) return primary;
            // Ruta alterna 100 % por el AIDL de CodeService (binder + pm clear --cache-only).
            String fallback = clearAppCacheWithFallback(packageName);
            return fallback.isEmpty() ? "" : primary + " | " + fallback;
        } catch (android.os.RemoteException e) {
            return "CodeService perdió la conexión durante la solicitud: " + describe(e);
        }
    }

    /** Confirmación real vía AIDL: "pm clear --cache-only" y, si falla, binder. "" = Success. */
    public static String clearAppCacheWithFallback(String packageName) {
        if (!ensureServiceBound()) return "CodeService no está conectado.";
        IKillAppService service = killAppService;
        if (service == null) return "CodeService no está conectado.";
        try {
            String result = service.clearAppCacheWithFallback(packageName,
                    android.os.Process.myUid() / 100_000);
            return result == null ? "CodeService no devolvió resultado." : result;
        } catch (Exception e) {
            return "CodeService no pudo ejecutar la ruta alterna: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    private static void finishCacheClear(String expectedPackage, String actualPackage, String error,
                                         AtomicReference<String> result, CountDownLatch completed) {
        result.set(expectedPackage.equals(actualPackage)
                ? (error == null ? "" : error)
                : "CodeService respondió para un paquete distinto.");
        completed.countDown();
    }

    /** Same hidden PackageManager call and ShizukuBinderWrapper route as Cache-Cleaner. */
    private static String clearAppCacheThroughShizuku(String packageName) {
        if (!packageName.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))
            return "Nombre de paquete no válido.";
        if (CacheSafety.isCritical(packageName) || CacheCleaner.isProtected(packageName))
            return "Paquete protegido por seguridad.";
        if (!checkShizuku()) return "CodeHub perdió la autorización de Shizuku.";
        try {
            HiddenApiHelper.ensureExemptions();
            IBinder rawPackageService = SystemServiceHelper.getSystemService("package");
            if (rawPackageService == null) return "Package Manager no está disponible.";
            IBinder wrappedPackageService = new ShizukuBinderWrapper(rawPackageService);
            Class<?> stub = Class.forName("android.content.pm.IPackageManager$Stub");
            java.lang.reflect.Method asInterface = stub.getMethod("asInterface", IBinder.class);
            Object packageManager = asInterface.invoke(null, wrappedPackageService);
            if (packageManager == null) return "No se pudo obtener IPackageManager vía Shizuku.";
            for (java.lang.reflect.Method method :
                    HiddenApiHelper.findMethods(packageManager, "deleteApplicationCacheFilesAsUser")) {
                Class<?>[] parameters = method.getParameterTypes();
                if (parameters.length != 3 || parameters[0] != String.class || parameters[1] != int.class)
                    continue;
                method.setAccessible(true);
                int currentUserId = android.os.Process.myUid() / 100_000;
                method.invoke(packageManager, packageName, currentUserId, null);
                return "";
            }
            return "deleteApplicationCacheFilesAsUser no está disponible.";
        } catch (java.lang.reflect.InvocationTargetException invocationError) {
            Throwable cause = invocationError.getCause() == null ? invocationError : invocationError.getCause();
            return "Shizuku Package Manager: "
                    + (cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage());
        } catch (Exception error) {
            return "Shizuku Package Manager: "
                    + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
        }
    }


    private static org.json.JSONObject errorJson(String message) {
        try { return new org.json.JSONObject().put("error", message); }
        catch (org.json.JSONException ignored) { return new org.json.JSONObject(); }
    }

    private static org.json.JSONObject parseJson(String raw, String emptyMessage) {
        if (raw == null || raw.trim().isEmpty()) return errorJson(emptyMessage);
        try { return new org.json.JSONObject(raw); }
        catch (org.json.JSONException e) { return errorJson("Respuesta no válida de CodeService: " + raw); }
    }

    /** Limpieza profunda de una app (JSON con pm/extFreed/…; campo "error" si no se pudo). */
    public static org.json.JSONObject deepClearApp(String packageName, boolean forceStop) {
        if (!ensureServiceBound()) return errorJson("CodeService no está conectado.");
        try {
            return parseJson(killAppService.deepClearApp(packageName,
                    android.os.Process.myUid() / 100_000, forceStop), "CodeService no devolvió resultado.");
        } catch (Exception e) {
            return errorJson("CodeService no pudo ejecutar la limpieza profunda: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    public static org.json.JSONObject scanJunk() {
        if (!ensureServiceBound()) return errorJson("CodeService no está conectado.");
        try {
            return parseJson(killAppService.scanJunk(android.os.Process.myUid() / 100_000),
                    "CodeService no devolvió resultado.");
        } catch (Exception e) {
            return errorJson("No se pudo escanear la basura: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    public static org.json.JSONObject cleanJunk(String idsCsv) {
        if (!ensureServiceBound()) return errorJson("CodeService no está conectado.");
        try {
            return parseJson(killAppService.cleanJunk(android.os.Process.myUid() / 100_000, idsCsv),
                    "CodeService no devolvió resultado.");
        } catch (Exception e) {
            return errorJson("No se pudo limpiar la basura: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    public static void cancelCurrentCacheClear() {
        if (!ensureServiceBound()) return;
        try { killAppService.cancelCurrentCacheClear(); }
        catch (Exception ignored) { }
    }

    public static String clearAppCacheBinder(String packageName) {
        if (!ensureServiceBound()) return "CodeService no está conectado.";
        try {
            String result = killAppService.clearAppCacheBinder(packageName);
            return result == null ? "CodeService no devolvió resultado." : result;
        } catch (Exception e) {
            return "CodeService no pudo ejecutar la operación Binder: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    public static String clearAppCacheShell(String packageName, String user, long estimatedCacheBytes) {
        if (!ensureServiceBound()) return "CodeService no está conectado.";
        try {
            String result = killAppService.clearAppCacheShell(packageName, user, estimatedCacheBytes);
            return result == null ? "CodeService no devolvió resultado." : result;
        } catch (Exception e) {
            return "CodeService no pudo ejecutar la operación de sistema: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    public static String freeStorageAndNotify() {
        if (!ensureServiceBound()) return "CodeService no está conectado.";
        try {
            String result = killAppService.freeStorageAndNotify();
            return result == null ? "CodeService no devolvió resultado." : result;
        } catch (Exception e) {
            return "freeStorageAndNotify: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    public static String trimCaches(long bytes) {
        if (!ensureServiceBound()) return "CodeService no está conectado.";
        try {
            String result = killAppService.trimCaches(bytes);
            return result == null ? "CodeService no devolvió resultado." : result;
        } catch (Exception e) {
            return "trim-caches: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    /** Puente interno para el motor ACC: CodeService valida el script embebido antes de ejecutarlo. */
    public static String runAccCleanupScript(String script) {
        if (!ensureServiceBound()) return "CodeService no está conectado.";
        try {
            String result = killAppService.runAccCleanupScript(script);
            return result == null ? "CodeService no devolvió resultado." : result;
        } catch (Exception e) {
            return "CodeService no pudo ejecutar ACC: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    public static String grantAccUsageStatsAccess() {
        if (!ensureServiceBound()) return "CodeService no está conectado.";
        try {
            String result = killAppService.grantAccUsageStatsAccess();
            return result == null ? "CodeService no devolvió resultado." : result;
        } catch (Exception e) {
            return "CodeService no pudo conceder Acceso de uso: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    public static String grantAccSecureSettings() {
        if (!ensureServiceBound()) return "CodeService no está conectado.";
        try {
            String result = killAppService.grantAccSecureSettings();
            return result == null ? "CodeService no devolvió resultado." : result;
        } catch (Exception e) {
            return "CodeService no pudo conceder WRITE_SECURE_SETTINGS: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    public static String stopCodeSuServer() {
        if (!ensureServiceBound()) return "CodeService no pudo conectar su servicio AIDL.";
        try {
            String result = killAppService.stopCodeSuServer();
            return result == null ? "CodeService no confirmó la parada." : result;
        } catch (Exception e) {
            return "No se pudo solicitar la parada de CodeSu: " + describe(e);
        }
    }

    /** CodeEngine: lectura acotada de ajustes del sistema. "" cuando no hay valor. */
    public static String getSystemSetting(String namespace, String key) {
        if (!ensureServiceBound()) return "CodeService no está conectado.";
        try {
            String result = killAppService.getSystemSetting(namespace, key);
            return result == null ? "" : result;
        } catch (Exception e) {
            return "settings get: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    /** CodeEngine: escritura acotada de ajustes del sistema. "" cuando funciona. */
    public static String setSystemSetting(String namespace, String key, String value) {
        if (!ensureServiceBound()) return "CodeService no está conectado.";
        try {
            String result = killAppService.setSystemSetting(namespace, key, value);
            return result == null ? "CodeService no devolvió resultado." : result;
        } catch (Exception e) {
            return "settings put: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    /** CodeEngine: Doze forzado solo con permiso shell y siempre reversible. */
    public static String forceDeviceIdle(boolean force) {
        if (!ensureServiceBound()) return "CodeService no está conectado.";
        try {
            String result = killAppService.forceDeviceIdle(force);
            return result == null ? "CodeService no devolvió resultado." : result;
        } catch (Exception e) {
            return "deviceidle: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    /** JSON {ok, current, available[], error} de `cmd game list-modes`. Nunca null. */
    public static org.json.JSONObject getGameModes(String packageName) {
        if (!ensureServiceBound()) return errorJson("CodeService no está conectado.");
        try {
            return parseJson(killAppService.getGameModes(packageName),
                    "CodeService no devolvió modos de juego.");
        } catch (Exception e) {
            return errorJson("Game Mode: " + (e.getMessage() == null
                    ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    /** Modo standard/performance/battery por `cmd game mode`; "" cuando aplica. */
    public static String setGameMode(String packageName, String mode) {
        if (!ensureServiceBound()) return "CodeService no está conectado.";
        try {
            String result = killAppService.setGameMode(packageName, mode);
            return result == null ? "CodeService no devolvió resultado." : result;
        } catch (Exception e) {
            return "cmd game mode: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    /** Cierre suave `am kill` de apps de fondo no protegidas. Devuelve cuántas se enviaron o -1. */
    public static int trimGameMemory(List<String> packages) {
        if (!ensureServiceBound()) return -1;
        try {
            return killAppService.trimGameMemory(packages);
        } catch (Exception e) {
            return -1;
        }
    }
}
