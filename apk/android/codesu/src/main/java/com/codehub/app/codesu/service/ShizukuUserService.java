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
import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.codehub.app.codesu.ICacheClearCallback;
import com.codehub.app.codesu.IKillAppService;
import com.codehub.app.codesu.util.CacheSafety;
import com.codehub.app.codesu.util.HiddenApiHelper;

/**
 * UserService de CodeSu que corre como shell en el proceso de Shizuku.
 * Protege los paquetes que CodeHub necesita vivos (host, Shizuku, shell y
 * providers de WebView): forzar su stop rompe el WebView de CodeHub porque
 * AMS los declara como dependencia de paquete (pkgDeps).
 */
@Keep
public class ShizukuUserService extends IKillAppService.Stub {

    /** La solicitud AIDL se reenvía fuera del hilo Binder del servicio. */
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
        // Legacy synchronous endpoint. Cache Cleaner uses clearAppCacheAsync,
        // which routes through ShizukuBinderWrapper in the authorized app process.
        return tryBinderDeleteCache(pkgName, 0);
    }

    /** Pide al proceso autorizado de CodeHub que use la ruta ShizukuBinderWrapper. */
    @Override
    public void clearAppCacheAsync(String pkgName, ICacheClearCallback callback) {
        if (callback == null) return;
        if (isProtectedCacheTarget(pkgName)) {
            notifyCacheClear(callback, pkgName, "Paquete protegido por seguridad.");
            return;
        }
        try {
            CACHE_CLEAR_EXECUTOR.execute(() -> {
                try {
                    callback.onRequestClear(pkgName);
                } catch (android.os.RemoteException disconnected) {
                    notifyCacheClear(callback, pkgName,
                            "CodeHub se desconectó antes de ejecutar la solicitud Shizuku.");
                }
            });
        } catch (RuntimeException rejected) {
            notifyCacheClear(callback, pkgName, "CodeService no pudo poner la solicitud en cola.");
        }
    }

    private static void notifyCacheClear(ICacheClearCallback callback, String pkgName, String error) {
        try { callback.onComplete(pkgName, error == null ? "" : error); }
        catch (android.os.RemoteException ignored) { }
    }

    /** Binder IPackageManager y, si no está disponible o falla, "pm clear --cache-only". */
    private String tryBinderDeleteCache(String pkgName, int userId) {
        if (pkgName == null || !pkgName.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))
            return "Nombre de paquete no válido.";
        if (userId < 0) return "Identificador de usuario no válido.";
        String binderError = deleteCacheViaBinder(pkgName, userId);
        if (binderError.isEmpty()) return "";
        String shellError = deleteCacheViaCommand(pkgName, userId);
        if (shellError.isEmpty()) return "";
        return binderError + " | " + shellError;
    }

    private String deleteCacheViaBinder(String pkgName, int userId) {
        try {
            HiddenApiHelper.ensureExemptions();
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method getService = sm.getMethod("getService", String.class);
            IBinder binder = (IBinder) getService.invoke(null, "package");
            if (binder == null) return "ServiceManager no devolvió PackageManager.";
            Class<?> stub = Class.forName("android.content.pm.IPackageManager$Stub");
            Method asInterface = stub.getMethod("asInterface", IBinder.class);
            Object pm = asInterface.invoke(null, binder);
            if (pm == null) return "No se pudo obtener IPackageManager.";
            // Android 13+ puede ignorar silenciosamente esta llamada si el UID tiene el
            // permiso antiguo DELETE_CACHE_FILES pero no INTERNAL_DELETE_CACHE_FILES.
            // Consultar el permiso antes de interpretar una llamada Binder sin excepción
            // como una solicitud aceptada.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                int permission;
                try {
                    Class<?> ipm = Class.forName("android.content.pm.IPackageManager");
                    Method checkUidPermission = ipm.getMethod("checkUidPermission", String.class, int.class);
                    permission = (Integer) checkUidPermission.invoke(pm,
                            "android.permission.INTERNAL_DELETE_CACHE_FILES", android.os.Process.myUid());
                } catch (Throwable checkFailed) {
                    return "CodeService no pudo verificar android.permission.INTERNAL_DELETE_CACHE_FILES: "
                            + (checkFailed.getMessage() == null ? checkFailed.getClass().getSimpleName()
                            : checkFailed.getMessage());
                }
                if (permission != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    return "CodeService UID " + android.os.Process.myUid()
                            + " no tiene android.permission.INTERNAL_DELETE_CACHE_FILES; "
                            + "Package Manager no permite borrar caché por Binder en este modo.";
                }
            }
            for (Method m : HiddenApiHelper.findMethods(pm, "deleteApplicationCacheFilesAsUser")) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length != 3 || p[0] != String.class || p[1] != int.class) continue;
                try {
                    m.setAccessible(true);
                    m.invoke(pm, pkgName, userId, null);
                    return "";
                } catch (InvocationTargetException ite) {
                    Throwable c = ite.getCause() == null ? ite : ite.getCause();
                    return "binder deleteAsUser: " + (c.getMessage() == null ? c.getClass().getSimpleName() : c.getMessage());
                }
            }
            return "deleteApplicationCacheFilesAsUser(String, int, observer) no disponible";
        } catch (Throwable e) {
            return "binder: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    // ── Disyuntor de `cmd package clear --cache-only` ─────────────────────────────
    // En Samsung/Android 16 el comando se cuelga siempre (incluso con un paquete que no
    // existe). Lanzarlo 3 en paralelo × 30 s × N apps saturaba system_server y el equipo
    // se reiniciaba. Ahora: de uno en uno, 10 s máx., y tras 2 timeouts seguidos se
    // desactiva 5 minutos y el motor solo usa la ruta Binder.
    private static final Object CACHE_CMD_LOCK = new Object();
    private static final long CACHE_CMD_TIMEOUT_MS = 10_000L;
    private static final long CACHE_CMD_BREAKER_MS = 5L * 60L * 1000L;
    private static volatile int cacheCmdTimeouts = 0;
    private static volatile long cacheCmdLastTimeoutAt = 0L;

    private static boolean cacheCmdBreakerOpen() {
        return cacheCmdTimeouts >= 2
                && SystemClock.elapsedRealtime() - cacheCmdLastTimeoutAt < CACHE_CMD_BREAKER_MS;
    }

    /** Ruta alterna de la app de referencia: solo caché, nunca datos ni cuentas. */
    private String deleteCacheViaCommand(String pkgName, int userId) {
        if (cacheCmdBreakerOpen())
            return "pm clear --cache-only: omitido (comando colgado " + cacheCmdTimeouts + " veces seguidas)";
        String out;
        synchronized (CACHE_CMD_LOCK) {
            if (cacheCmdBreakerOpen())
                return "pm clear --cache-only: omitido (comando colgado " + cacheCmdTimeouts + " veces seguidas)";
            out = runCommand(new String[]{"/system/bin/cmd", "package", "clear", "--cache-only",
                    "--user", String.valueOf(userId), pkgName}, true, CACHE_CMD_TIMEOUT_MS);
        }
        if (out.startsWith("El comando superó")) {
            cacheCmdTimeouts++;
            cacheCmdLastTimeoutAt = SystemClock.elapsedRealtime();
        } else {
            cacheCmdTimeouts = 0;
        }
        if (out.toLowerCase(java.util.Locale.ROOT).contains("success")) return "";
        return "pm clear --cache-only: " + (out.isEmpty() ? "sin respuesta" : out);
    }

    @Override
    public String clearAppCacheWithFallback(String pkgName, int userId) {
        if (isProtectedCacheTarget(pkgName)) return "Paquete protegido por seguridad.";
        if (pkgName == null || !pkgName.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))
            return "Nombre de paquete no válido.";
        if (userId < 0) return "Identificador de usuario no válido.";
        // "pm clear --cache-only" espera el resultado real de Package Manager
        // (Success/Failed); la llamada binder con observer nulo no confirma nada.
        String shellError = deleteCacheViaCommand(pkgName, userId);
        if (shellError.isEmpty()) return "";
        String binderError = deleteCacheViaBinder(pkgName, userId);
        return binderError.isEmpty() ? "" : shellError + " | " + binderError;
    }


    // ------------------------------------------------------------------
    // Motor de limpieza profunda y basura (mide bytes reales recorriendo disco)
    // ------------------------------------------------------------------

    private static final String PKG_REGEX = "[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+";
    private static final long JUNK_MAX_MS = 90_000L;

    private static String extRoot(int userId) {
        return String.format(Locale.ROOT, "/storage/emulated/%d", userId);
    }

    private static boolean isSymlink(File f) {
        try {
            return android.system.OsConstants.S_ISLNK(android.system.Os.lstat(f.getPath()).st_mode);
        } catch (Throwable t) {
            return true; // ante la duda, no seguirlo
        }
    }

    /** Rechaza destinos fuera del almacenamiento del usuario y enlaces en cualquier padre. */
    private static boolean isSafeStoragePath(File storageRoot, File target) {
        try {
            File root = storageRoot.getAbsoluteFile();
            File destination = target.getAbsoluteFile();
            String rootPath = root.getPath();
            if (isSymlink(root) || !destination.getPath().startsWith(rootPath + File.separator)) return false;
            String canonicalRoot = root.getCanonicalPath();
            String canonicalTarget = destination.getCanonicalPath();
            if (!canonicalTarget.startsWith(canonicalRoot + File.separator)) return false;

            String relative = destination.getPath().substring(rootPath.length() + 1);
            File current = root;
            for (String segment : relative.split(java.util.regex.Pattern.quote(File.separator))) {
                if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) return false;
                current = new File(current, segment);
                if (!current.exists() || isSymlink(current)) return false;
            }
            return true;
        } catch (Throwable unsafePath) {
            return false;
        }
    }

    /** Bytes de un árbol sin seguir enlaces simbólicos. */
    private static long treeSize(File f, int depth) {
        if (f == null || depth > 24 || isSymlink(f)) return 0L;
        if (!f.isDirectory()) return Math.max(0L, f.length());
        File[] children = f.listFiles();
        if (children == null) return 0L;
        long total = 0L;
        for (File child : children) total += treeSize(child, depth + 1);
        return total;
    }

    /** Borra el contenido (no la carpeta). Devuelve {bytes, archivos}. */
    private static long[] wipeContents(File dir, int depth) {
        long[] out = new long[]{0L, 0L};
        if (dir == null || depth > 24 || !dir.isDirectory() || isSymlink(dir)) return out;
        File[] children = dir.listFiles();
        if (children == null) return out;
        for (File child : children) {
            if (isSymlink(child)) { child.delete(); continue; }
            if (child.isDirectory()) {
                long[] inner = wipeContents(child, depth + 1);
                out[0] += inner[0];
                out[1] += inner[1];
                child.delete();
            } else {
                long len = Math.max(0L, child.length());
                if (child.delete()) { out[0] += len; out[1]++; }
            }
        }
        return out;
    }

    @Override
    public String deepClearApp(String pkgName, int userId, boolean forceStop) {
        org.json.JSONObject out = new org.json.JSONObject();
        try {
            out.put("pkg", pkgName == null ? "" : pkgName);
            if (isProtectedCacheTarget(pkgName)) return out.put("error", "Paquete protegido por seguridad.").toString();
            if (!pkgName.matches(PKG_REGEX)) return out.put("error", "Nombre de paquete no válido.").toString();
            if (userId < 0) return out.put("error", "Identificador de usuario no válido.").toString();
            HiddenApiHelper.ensureExemptions();
            File storageRoot = new File(extRoot(userId));
            File extCache = new File(storageRoot, "Android/data/" + pkgName + "/cache");
            boolean extCacheSafe = extCache.exists() && isSafeStoragePath(storageRoot, extCache);
            long extBefore = extCacheSafe ? treeSize(extCache, 0) : 0L;
            if (forceStop) {
                // Libera descriptores abiertos sobre archivos de caché (un archivo borrado
                // pero abierto sigue ocupando espacio hasta que la app lo cierra).
                String stop = runCommand(new String[]{"/system/bin/am", "force-stop",
                        "--user", String.valueOf(userId), pkgName}, false, 8_000L);
                out.put("forceStop", stop);
                try { Thread.sleep(400L); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            }
            // Binder primero (no bloquea). `cmd package clear` solo si el binder falla, o en la
            // pasada con force-stop, y siempre detrás del disyuntor. El motor mide en disco.
            String binder = deleteCacheViaBinder(pkgName, userId);
            String pm;
            if (binder.contains("INTERNAL_DELETE_CACHE_FILES")) {
                // `cmd package clear --cache-only` llega a la misma API protegida y puede
                // quedarse esperando un callback que Android no enviará; no encolar otra vez.
                pm = binder;
                out.put("pmRaw", "omitido: permiso interno no concedido");
            } else if (binder.isEmpty() && !forceStop) {
                // El borrado lo hace el Package Manager en una cola serial y lenta: un `cmd`
                // adicional solo apila más trabajo (y "se cuelga" esperando esa cola).
                pm = "";
                out.put("pmRaw", "omitido: binder ok (borrado asíncrono del sistema)");
            } else {
                pm = deleteCacheViaCommand(pkgName, userId);
                out.put("pmRaw", pm);
            }
            long[] wiped = extCacheSafe ? wipeContents(extCache, 0) : new long[]{0L, 0L};
            out.put("forced", forceStop);
            out.put("pm", pm);
            out.put("binder", binder);
            out.put("pmOk", pm.isEmpty() || binder.isEmpty());
            out.put("extBefore", extBefore);
            out.put("extFreed", wiped[0]);
            out.put("extAfter", extCacheSafe ? treeSize(extCache, 0) : 0L);
            out.put("extPathSafe", extCacheSafe);
            return out.toString();
        } catch (Throwable e) {
            try { out.put("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()); }
            catch (Exception ignored) { }
            return out.toString();
        }
    }

    private static final String[][] JUNK_THUMB_DIRS = {
            {"/DCIM/.thumbnails"}, {"/Pictures/.thumbnails"}, {"/.thumbnails"}, {"/Android/.thumbnails"}
    };
    private static final String[] PARTIAL_EXT = {".crdownload", ".part", ".partial", ".tmp", ".download", ".temp"};

    /** id → {bytes, files}. Con delete=true borra y devuelve lo realmente liberado. */
    private long[] junkCategory(String id, int userId, boolean delete, long deadline) {
        long bytes = 0L, files = 0L;
        String root = extRoot(userId);
        long now = System.currentTimeMillis();
        switch (id) {
            case "app_cache": {
                File storageRoot = new File(root);
                File dataRoot = new File(storageRoot, "Android/data");
                if (!isSafeStoragePath(storageRoot, dataRoot)) break;
                File[] apps = dataRoot.listFiles();
                if (apps == null) break;
                for (File app : apps) {
                    if (SystemClock.elapsedRealtime() > deadline) break;
                    String name = app.getName();
                    if (!name.matches(PKG_REGEX) || isProtectedCacheTarget(name)
                            || !isSafeStoragePath(storageRoot, app)) continue;
                    File cache = new File(app, "cache");
                    if (!cache.isDirectory() || !isSafeStoragePath(storageRoot, cache)) continue;
                    if (delete) { long[] w = wipeContents(cache, 0); bytes += w[0]; files += w[1]; }
                    else { long sz = treeSize(cache, 0); if (sz > 0) { bytes += sz; files++; } }
                }
                break;
            }
            case "thumbnails": {
                File storageRoot = new File(root);
                for (String[] rel : JUNK_THUMB_DIRS) {
                    if (SystemClock.elapsedRealtime() > deadline) break;
                    File dir = new File(storageRoot, rel[0].substring(1));
                    if (!dir.isDirectory() || !isSafeStoragePath(storageRoot, dir)) continue;
                    if (delete) { long[] w = wipeContents(dir, 0); bytes += w[0]; files += w[1]; }
                    else { long sz = treeSize(dir, 0); bytes += sz; if (sz > 0) files++; }
                }
                break;
            }
            case "partial_downloads": {
                File storageRoot = new File(root);
                File downloadDir = new File(storageRoot, "Download");
                if (!downloadDir.isDirectory() || !isSafeStoragePath(storageRoot, downloadDir)) break;
                File[] list = downloadDir.listFiles();
                if (list == null) break;
                for (File f : list) {
                    if (SystemClock.elapsedRealtime() > deadline) break;
                    if (!f.isFile() || !isSafeStoragePath(storageRoot, f)) continue;
                    if (now - f.lastModified() < 24L * 60L * 60L * 1000L) continue; // descarga posiblemente activa
                    String lower = f.getName().toLowerCase(Locale.ROOT);
                    boolean partial = false;
                    for (String ext : PARTIAL_EXT) if (lower.endsWith(ext)) { partial = true; break; }
                    if (!partial) continue;
                    long len = Math.max(0L, f.length());
                    if (delete) { if (f.delete()) { bytes += len; files++; } }
                    else { bytes += len; files++; }
                }
                break;
            }
            case "old_apk": {
                File storageRoot = new File(root);
                File downloadDir = new File(storageRoot, "Download");
                if (!downloadDir.isDirectory() || !isSafeStoragePath(storageRoot, downloadDir)) break;
                File[] list = downloadDir.listFiles();
                if (list == null) break;
                for (File f : list) {
                    if (SystemClock.elapsedRealtime() > deadline) break;
                    if (!f.isFile() || !isSafeStoragePath(storageRoot, f)) continue;
                    if (now - f.lastModified() < 30L * 24L * 60L * 60L * 1000L) continue;
                    if (!f.getName().toLowerCase(Locale.ROOT).endsWith(".apk")) continue;
                    long len = Math.max(0L, f.length());
                    if (delete) { if (f.delete()) { bytes += len; files++; } }
                    else { bytes += len; files++; }
                }
                break;
            }
            default:
                break;
        }
        return new long[]{bytes, files};
    }

    private static final String[][] JUNK_CATALOG = {
            // id, etiqueta, seguro (se marca por defecto)
            {"app_cache", "Caché externa de apps", "1"},
            {"thumbnails", "Miniaturas huérfanas", "1"},
            {"partial_downloads", "Descargas incompletas (+24 h)", "1"},
            {"old_apk", "APK antiguos en Descargas (+30 días)", "0"},
    };

    @Override
    public String scanJunk(int userId) {
        org.json.JSONObject out = new org.json.JSONObject();
        try {
            if (userId < 0) return out.put("error", "Identificador de usuario no válido.").toString();
            long deadline = SystemClock.elapsedRealtime() + JUNK_MAX_MS;
            org.json.JSONArray items = new org.json.JSONArray();
            long total = 0L;
            for (String[] c : JUNK_CATALOG) {
                long[] r = junkCategory(c[0], userId, false, deadline);
                total += r[0];
                items.put(new org.json.JSONObject().put("id", c[0]).put("label", c[1])
                        .put("bytes", r[0]).put("files", r[1]).put("safe", "1".equals(c[2])));
            }
            boolean access = new File(extRoot(userId) + "/Android/data").list() != null;
            return out.put("items", items).put("total", total).put("androidDataAccess", access).toString();
        } catch (Throwable e) {
            try { out.put("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()); }
            catch (Exception ignored) { }
            return out.toString();
        }
    }

    @Override
    public String cleanJunk(int userId, String idsCsv) {
        org.json.JSONObject out = new org.json.JSONObject();
        try {
            if (userId < 0 || idsCsv == null || idsCsv.trim().isEmpty())
                return out.put("error", "No hay categorías seleccionadas.").toString();
            long deadline = SystemClock.elapsedRealtime() + JUNK_MAX_MS;
            org.json.JSONArray items = new org.json.JSONArray();
            long freed = 0L, files = 0L;
            for (String id : idsCsv.split(",")) {
                String clean = id.trim();
                boolean known = false;
                for (String[] c : JUNK_CATALOG) if (c[0].equals(clean)) { known = true; break; }
                if (!known) continue;
                long[] r = junkCategory(clean, userId, true, deadline);
                freed += r[0];
                files += r[1];
                items.put(new org.json.JSONObject().put("id", clean).put("freed", r[0]).put("files", r[1]));
            }
            return out.put("items", items).put("freed", freed).put("files", files).toString();
        } catch (Throwable e) {
            try { out.put("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()); }
            catch (Exception ignored) { }
            return out.toString();
        }
    }


    private long lastEngineTrimAt = 0L;

    @Override
    public String engineProbe() {
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            HiddenApiHelper.ensureExemptions();
            o.put("device", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
            o.put("android", android.os.Build.VERSION.RELEASE + " (sdk " + android.os.Build.VERSION.SDK_INT + ")");
            o.put("uid", android.os.Process.myUid());
            o.put("cacheOnlyCommand", runCommand(new String[]{"/system/bin/cmd", "package", "clear",
                    "--cache-only", "--user", "0", "com.invalid.cacheengine.probe"}, true, 8_000L));
            String[] names = new File(extRoot(0) + "/Android/data").list();
            o.put("androidDataVisible", names == null ? -1 : names.length);
            o.put("cacheCmdTimeouts", cacheCmdTimeouts);
            o.put("cacheCmdBreakerOpen", cacheCmdBreakerOpen());
            boolean found = false;
            String types = "";
            try {
                Class<?> sm = Class.forName("android.os.ServiceManager");
                IBinder binder = (IBinder) sm.getMethod("getService", String.class).invoke(null, "package");
                Object pm = Class.forName("android.content.pm.IPackageManager$Stub")
                        .getMethod("asInterface", IBinder.class).invoke(null, binder);
                for (Method m : HiddenApiHelper.findMethods(pm, "deleteApplicationCacheFilesAsUser")) {
                    found = true;
                    types = java.util.Arrays.toString(m.getParameterTypes());
                }
            } catch (Throwable t) { types = "error: " + t; }
            o.put("binderMethod", found ? types : "no disponible " + types);
            o.put("freeBytes", new android.os.StatFs("/data").getAvailableBytes());
        } catch (Throwable e) {
            try { o.put("error", e.toString()); } catch (Exception ignored) { }
        }
        return o.toString();
    }

    @Override
    public String trimCachesBy(long extraBytes) {
        long now = SystemClock.elapsedRealtime();
        if (lastEngineTrimAt > 0L && now - lastEngineTrimAt < 60_000L)
            return "Recorte en enfriamiento (60 s entre recortes).";
        try {
            long extra = CacheSafety.clampTrimBytes(extraBytes);
            long desired = new android.os.StatFs("/data").getAvailableBytes() + extra;
            lastEngineTrimAt = now;
            return runCommand(new String[]{"/system/bin/cmd", "package", "trim-caches", String.valueOf(desired)},
                    false, 90_000L);
        } catch (Throwable e) {
            return "trim-caches: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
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
        return runCommand(command, returnOutput, 8_000L);
    }

    private String runCommand(String[] command, boolean returnOutput, long timeoutMs) {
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
            long deadline = SystemClock.elapsedRealtime() + timeoutMs;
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
                return "El comando superó " + (timeoutMs / 1000L) + " s";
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
