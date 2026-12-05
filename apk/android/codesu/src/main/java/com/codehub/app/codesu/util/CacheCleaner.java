package com.codehub.app.codesu.util;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.os.Build;
import android.os.Process;
import android.os.UserHandle;
import android.os.storage.StorageManager;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.provider.Telephony;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

import com.codehub.app.codesu.model.CacheAppInfo;

/** CodeService cache operations. It never invokes app-data clearing commands. */
public final class CacheCleaner {

    public static final long DEEP_CLEAN_MIN_CACHE_BYTES = 1024L * 1024L;
    /** Los iconos solo se cargan para apps con caché medible: cargar todos los iconos
     *  instalados provocaba lag y presión de memoria en gama media. */
    private static final long ICON_LOAD_MIN_CACHE_BYTES = 64L * 1024L;
    private static final int ICON_LOAD_LIMIT = 80;
    private static final String SNAPSHOT_PREFS = "codesu_cache_snapshots";

    /** Persists the sizes already displayed in the list; workers must not rescan before clearing. */
    public static String saveCleanupSnapshot(Context context, List<CacheAppInfo> apps) throws Exception {
        String id = java.util.UUID.randomUUID().toString();
        JSONArray snapshot = new JSONArray();
        Set<String> seenPackages = new HashSet<>();
        // El snapshot guarda el MISMO plan que ejecuta CodeService: tope de
        // apps y bytes. Así ningún motor (CodeService o Accesibilidad) puede
        // limpiar cientos de apps de una sola vez.
        for (CacheAppInfo app : buildCleanupPlan(apps)) {
            if (!isDeepCleanCandidate(app) || !seenPackages.add(app.packageName)) continue;
            snapshot.put(new JSONObject().put("package", app.packageName).put("label", app.label)
                    .put("bytes", app.cacheBytes).put("system", app.systemApp)
                    .put("protected", app.protectedApp));
        }
        context.getSharedPreferences(SNAPSHOT_PREFS, Context.MODE_PRIVATE).edit()
                .putString(id, snapshot.toString()).apply();
        return id;
    }

    public static List<CacheAppInfo> loadCleanupSnapshot(Context context, String id) throws Exception {
        if (id == null || id.trim().isEmpty()) throw new IllegalArgumentException("No se encontró la medición guardada.");
        SharedPreferences prefs = context.getSharedPreferences(SNAPSHOT_PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(id, null);
        if (raw == null) throw new IllegalStateException("La medición expiró. Actualiza la lista e inténtalo otra vez.");
        JSONArray rows = new JSONArray(raw);
        List<CacheAppInfo> apps = new ArrayList<>(rows.length());
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            String packageName = row.optString("package", "");
            if (packageName.isEmpty() || isProtected(packageName)) continue;
            apps.add(new CacheAppInfo(packageName, row.optString("label", packageName), null,
                    row.optLong("bytes", 0L), row.optBoolean("system", false),
                    row.optBoolean("protected", false)));
        }
        return apps;
    }

    public static void removeCleanupSnapshot(Context context, String id) {
        if (id == null || id.trim().isEmpty()) return;
        context.getSharedPreferences(SNAPSHOT_PREFS, Context.MODE_PRIVATE).edit().remove(id).apply();
    }

    private static final Set<String> PROTECTED_PACKAGES = new HashSet<>(Arrays.asList(
            "android",
            "com.codehub.app",
            "moe.shizuku.privileged.api",
            "com.android.systemui",
            "com.android.settings",
            "com.android.shell",
            "com.android.phone",
            "com.android.packageinstaller",
            "com.android.permissioncontroller",
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.google.android.ims",
            "com.google.android.setupwizard",
            "com.google.android.vending"
    ));

    private CacheCleaner() {}

    public static boolean hasUsageAccess(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false;
        try {
            AppOpsManager appOps = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            if (appOps == null) return false;
            int mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(), context.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (RuntimeException e) {
            return false;
        }
    }

    public static List<CacheAppInfo> loadInstalledApps(Context context) throws Exception {
        return loadInstalledApps(context, null);
    }

    public static List<CacheAppInfo> loadInstalledApps(Context context, MeasurementProgressListener listener) throws Exception {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O)
            throw new IllegalStateException("La medición de caché requiere Android 8.0 o posterior.");
        if (!hasUsageAccess(context))
            throw new SecurityException("Activa el acceso al uso para consultar la caché de cada app.");

        PackageManager pm = context.getPackageManager();
        StorageStatsManager statsManager = (StorageStatsManager)
                context.getSystemService(Context.STORAGE_STATS_SERVICE);
        if (statsManager == null) throw new IllegalStateException("Las estadísticas de almacenamiento no están disponibles.");

        List<ApplicationInfo> installed;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            installed = pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0));
        } else {
            //noinspection deprecation
            installed = pm.getInstalledApplications(0);
        }

        UserHandle user = Process.myUserHandle();
        Set<String> protectedPackages = getProtectedPackages(context);
        List<CacheAppInfo> result = new ArrayList<>(installed.size());
        ExecutorService workers = Executors.newFixedThreadPool(2);
        CompletionService<CacheAppInfo> completion = new ExecutorCompletionService<>(workers);
        try {
            for (ApplicationInfo app : installed) {
                completion.submit(() -> {
                    String pkg = app.packageName;
                    long cacheBytes = 0L;
                    try {
                        StorageStats stats = statsManager.queryStatsForPackage(
                                app.storageUuid == null ? StorageManager.UUID_DEFAULT : app.storageUuid, pkg, user);
                        cacheBytes = stats.getCacheBytes();
                    } catch (Exception ignored) {
                        // Some OEM/system packages do not expose stats; keep them listed at zero.
                    }
                    String label;
                    try { label = pm.getApplicationLabel(app).toString(); }
                    catch (RuntimeException e) { label = pkg; }
                    return new CacheAppInfo(pkg, label, null, cacheBytes,
                            (app.flags & ApplicationInfo.FLAG_SYSTEM) != 0,
                            protectedPackages.contains(pkg) || isProtected(pkg));
                });
            }
            for (int completed = 1; completed <= installed.size(); completed++) {
                try { result.add(completion.take().get()); }
                catch (ExecutionException e) { /* Skip a package whose metadata cannot be read. */ }
                if (listener != null) listener.onProgress(completed, installed.size(), "");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("La lectura de caché fue interrumpida.", e);
        } finally {
            workers.shutdownNow();
        }
        Collections.sort(result, (left, right) -> {
            int byCache = Long.compare(right.cacheBytes, left.cacheBytes);
            return byCache != 0 ? byCache : left.label.compareToIgnoreCase(right.label);
        });
        loadIconsForCandidates(pm, result);
        return result;
    }

    /**
     * Carga iconos solo para las apps con caché medible y con un tope de 80 iconos.
     * Antes se cargaba el icono de todas las apps instaladas: en equipos con muchas
     * apps eso era la causa del lag al abrir la lista.
     */
    private static void loadIconsForCandidates(PackageManager pm, List<CacheAppInfo> apps) {
        List<CacheAppInfo> candidates = new ArrayList<>();
        for (CacheAppInfo app : apps) {
            if (app.cacheBytes < ICON_LOAD_MIN_CACHE_BYTES) continue;
            candidates.add(app);
            if (candidates.size() >= ICON_LOAD_LIMIT) break;
        }
        if (candidates.isEmpty()) return;
        ExecutorService iconWorkers = Executors.newFixedThreadPool(2);
        CompletionService<IconResult> iconJobs = new ExecutorCompletionService<>(iconWorkers);
        try {
            for (final CacheAppInfo app : candidates) {
                iconJobs.submit(() -> {
                    android.graphics.drawable.Drawable icon = null;
                    try { icon = pm.getApplicationIcon(app.packageName); }
                    catch (RuntimeException ignored) { }
                    return new IconResult(app.packageName, icon);
                });
            }
            Map<String, android.graphics.drawable.Drawable> loaded = new HashMap<>();
            for (int i = 0; i < candidates.size(); i++) {
                try {
                    IconResult result = iconJobs.take().get();
                    if (result != null && result.icon != null) loaded.put(result.packageName, result.icon);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (ExecutionException ignored) {
                    // Un icono que no se puede leer no bloquea la lista.
                }
            }
            for (int i = 0; i < apps.size(); i++) {
                CacheAppInfo app = apps.get(i);
                android.graphics.drawable.Drawable icon = loaded.get(app.packageName);
                if (icon == null) continue;
                apps.set(i, new CacheAppInfo(app.packageName, app.label, icon, app.cacheBytes,
                        app.systemApp, app.protectedApp));
            }
        } finally {
            iconWorkers.shutdownNow();
        }
    }

    private static final class IconResult {
        final String packageName;
        final android.graphics.drawable.Drawable icon;

        IconResult(String packageName, android.graphics.drawable.Drawable icon) {
            this.packageName = packageName;
            this.icon = icon;
        }
    }

    /** Refreshes cached-byte estimates immediately before a deep-clean operation. */
    public static List<CacheAppInfo> recalculateCacheSizes(Context context, List<CacheAppInfo> apps)
            throws Exception {
        return recalculateCacheSizes(context, apps, null);
    }

    /** Recalculate with incremental progress so large app lists never look frozen. */
    public static List<CacheAppInfo> recalculateCacheSizes(Context context, List<CacheAppInfo> apps,
                                                            MeasurementProgressListener listener)
            throws Exception {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O)
            throw new IllegalStateException("La medición de caché requiere Android 8.0 o posterior.");
        if (!hasUsageAccess(context))
            throw new SecurityException("Activa el acceso al uso para volver a medir la caché.");

        PackageManager pm = context.getPackageManager();
        StorageStatsManager statsManager = (StorageStatsManager)
                context.getSystemService(Context.STORAGE_STATS_SERVICE);
        if (statsManager == null) throw new IllegalStateException("Las estadísticas de almacenamiento no están disponibles.");
        UserHandle user = Process.myUserHandle();
        List<CacheAppInfo> refreshed = new ArrayList<>(apps.size());
        List<CacheAppInfo> candidates = new ArrayList<>();
        for (CacheAppInfo app : apps) {
            if (isDeepCleanCandidate(app)) candidates.add(app);
            else refreshed.add(app);
        }
        if (candidates.isEmpty()) return refreshed;
        int completed = 0;
        for (CacheAppInfo app : candidates) {
            long cacheBytes = 0L;
            try {
                ApplicationInfo applicationInfo = pm.getApplicationInfo(app.packageName, 0);
                StorageStats stats = statsManager.queryStatsForPackage(
                        applicationInfo.storageUuid == null ? StorageManager.UUID_DEFAULT : applicationInfo.storageUuid,
                        app.packageName, user);
                cacheBytes = stats.getCacheBytes();
            } catch (Exception ignored) {
                // Treat unavailable/stale stats as zero so they cannot enter the deep-clean target set.
            }
            refreshed.add(new CacheAppInfo(app.packageName, app.label, app.icon, cacheBytes,
                    app.systemApp, app.protectedApp));
            completed++;
            if (listener != null) listener.onProgress(completed, candidates.size(), app.packageName);
        }
        Collections.sort(refreshed, (left, right) -> {
            int byCache = Long.compare(right.cacheBytes, left.cacheBytes);
            return byCache != 0 ? byCache : left.label.compareToIgnoreCase(right.label);
        });
        return refreshed;
    }

    public static boolean isProtected(String packageName) {
        if (packageName == null || PROTECTED_PACKAGES.contains(packageName)) return true;
        return packageName.startsWith("com.android.providers.")
                || packageName.startsWith("com.google.android.providers.")
                || packageName.startsWith("com.google.android.webview")
                || packageName.startsWith("com.android.webview")
                || packageName.startsWith("com.google.android.trichromelibrary")
                || packageName.startsWith("org.chromium.webview_shell");
    }

    public static Set<String> getProtectedPackages(Context context) {
        Set<String> result = new HashSet<>(PROTECTED_PACKAGES);
        PackageManager pm = context.getPackageManager();
        try {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                android.content.pm.ResolveInfo resolved = pm.resolveActivity(home,
                        PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY));
                if (resolved != null && resolved.activityInfo != null)
                    result.add(resolved.activityInfo.packageName);
            } else {
                //noinspection deprecation
                android.content.pm.ResolveInfo resolved = pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
                if (resolved != null && resolved.activityInfo != null)
                    result.add(resolved.activityInfo.packageName);
            }
        } catch (RuntimeException ignored) {}
        try {
            TelecomManager telecom = (TelecomManager) context.getSystemService(Context.TELECOM_SERVICE);
            if (telecom != null && telecom.getDefaultDialerPackage() != null)
                result.add(telecom.getDefaultDialerPackage());
        } catch (RuntimeException ignored) {}
        try {
            String sms = Telephony.Sms.getDefaultSmsPackage(context);
            if (sms != null) result.add(sms);
        } catch (RuntimeException ignored) {}
        try {
            String ime = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            if (ime != null && ime.contains("/")) result.add(ime.substring(0, ime.indexOf('/')));
        } catch (RuntimeException ignored) {}
        return result;
    }

    public static boolean isShizukuReady() {
        return CodeSuEmbeddedServer.isAuthorized();
    }

    /** Compatibilidad para llamadores antiguos: toda limpieza privilegiada usa Cache Engine. */
    public static ClearResult clearEligibleCaches(Context context, List<CacheAppInfo> apps, ProgressListener listener)
            throws Exception {
        return clearEligibleCaches(context, apps, listener, null);
    }

    public static ClearResult clearEligibleCaches(Context context, List<CacheAppInfo> apps,
                                                    ProgressListener listener,
                                                    CancellationCheck cancellation) throws Exception {
        return com.codehub.app.codesu.engine.CacheEngine.run(context, apps, listener, cancellation);
    }

    public static String formatBytes(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1048576.0);
        return String.format(java.util.Locale.ROOT, "%.2f GB", bytes / 1073741824.0);
    }

    /** Limpia apps de usuario y de sistema, excepto paquetes críticos/protegidos. */
    public static boolean isDeepCleanCandidate(CacheAppInfo app) {
        return app != null && app.cacheBytes > DEEP_CLEAN_MIN_CACHE_BYTES && !app.protectedApp
                && !isProtected(app.packageName)
                && !CacheSafety.isCritical(app.packageName);
    }

    /**
     * Plan de Cache Engine: TODAS las apps con más de 1 MB de caché que no sean críticas
     * ni estén protegidas, de mayor a menor. La seguridad ya no depende de topes de apps o
     * bytes: Cache Engine procesa por lotes con pausas y se detiene por calor o batería.
     */
    public static List<CacheAppInfo> buildCleanupPlan(List<CacheAppInfo> apps) {
        List<CacheAppInfo> plan = new ArrayList<>();
        if (apps == null) return plan;
        Set<String> seen = new HashSet<>();
        for (CacheAppInfo app : apps) {
            if (!isDeepCleanCandidate(app)) continue;
            if (!seen.add(app.packageName)) continue;
            plan.add(app);
        }
        java.util.Collections.sort(plan, (a, b) -> Long.compare(b.cacheBytes, a.cacheBytes));
        return plan;
    }

    /** Bytes objetivo de un plan. */
    public static long planBytes(List<CacheAppInfo> plan) {
        long total = 0L;
        if (plan == null) return total;
        for (CacheAppInfo app : plan) total += app.cacheBytes;
        return total;
    }

    public static long queryCacheBytes(Context context, String packageName) throws Exception {
        PackageManager pm = context.getPackageManager();
        ApplicationInfo app = pm.getApplicationInfo(packageName, 0);
        StorageStatsManager statsManager = (StorageStatsManager)
                context.getSystemService(Context.STORAGE_STATS_SERVICE);
        if (statsManager == null) throw new IllegalStateException("Las estadísticas de almacenamiento no están disponibles.");
        StorageStats stats = statsManager.queryStatsForPackage(
                app.storageUuid == null ? StorageManager.UUID_DEFAULT : app.storageUuid,
                packageName, Process.myUserHandle());
        return Math.max(0L, stats.getCacheBytes());
    }

    public interface ProgressListener {
        void onProgress(int completed, int total, String packageName, boolean finished, boolean cleared,
                        long verifiedFreedBytes, int unmeasuredApps);
    }

    public interface CancellationCheck {
        boolean isCancelled();
    }

    public interface MeasurementProgressListener {
        void onProgress(int completed, int total, String packageName);
    }

    public static boolean looksEffective(String detail) {
        if (detail == null) return false;
        String d = detail.trim();
        return "ok".equalsIgnoreCase(d) || "success".equalsIgnoreCase(d);
    }

    public static final class ClearResult {
        public final int cleared;
        public final int failed;
        public final long verifiedFreedBytes;
        public final int unmeasuredApps;
        public final long targetBytes;
        public final String failureSummary;
        public ClearResult(int cleared, int failed, long verifiedFreedBytes, int unmeasuredApps, long targetBytes,
                    String failureSummary) {
            this.cleared = cleared;
            this.failed = failed;
            this.verifiedFreedBytes = verifiedFreedBytes;
            this.unmeasuredApps = unmeasuredApps;
            this.targetBytes = targetBytes;
            this.failureSummary = failureSummary == null ? "" : failureSummary;
        }
    }

}
