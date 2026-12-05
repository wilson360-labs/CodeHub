package com.codehub.app.codesu.worker;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.work.Data;
import androidx.work.ForegroundInfo;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import androidx.work.WorkManager;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;

import com.codehub.app.codesu.R;
import com.codehub.app.codesu.model.CacheAppInfo;
import com.codehub.app.codesu.util.CacheCleaner;

/** User-started cache operation that remains alive when CodeSu leaves the foreground. */
public final class CacheCleanerWorker extends Worker {
    public static final String UNIQUE_NAME = "codesu_global_cache_clean";
    public static final String TAG = "codesu_cache_clean";
    public static final String KEY_PERCENT = "percent";
    public static final String KEY_PHASE = "phase";
    public static final String KEY_CURRENT = "current";
    public static final String KEY_CLEARED = "cleared";
    public static final String KEY_FAILED = "failed";
    public static final String KEY_FREED = "freed";
    public static final String KEY_TARGET = "target";
    public static final String KEY_ERROR = "error";
    public static final String PREFS = "codesu_cache_privileged_results";
    public static final String KEY_RESULTS = "results";
    public static final String KEY_SNAPSHOT_ID = "snapshot_id";
    public static final String KEEP_SCREEN_ON = "keep_screen_on_during_cleanup";
    private static final String CHANNEL_ID = "codesu_cache_cleanup";
    private static final int NOTIFICATION_ID = 7421;

    public CacheCleanerWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        String snapshotId = getInputData().getString(KEY_SNAPSHOT_ID);
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
                return failure("La limpieza protegida requiere Android 11 o posterior.");
            if (!CacheCleaner.hasUsageAccess(context))
                return failure("Activa el acceso al uso para verificar los bytes liberados.");
            if (!CacheCleaner.isShizukuReady())
                return failure("CodeService está fuera de línea o CodeHub no tiene autorización.");
            setForegroundAsync(foregroundInfo(0, "Preparando limpieza segura…")).get();
            List<CacheAppInfo> apps = CacheCleaner.loadCleanupSnapshot(context, snapshotId);
            Map<String, CacheAppInfo> byPackage = new HashMap<>();
            int eligible = 0;
            for (CacheAppInfo app : apps) {
                if (CacheCleaner.isDeepCleanCandidate(app)) eligible++;
                byPackage.put(app.packageName, app);
            }
            if (eligible == 0) return failure("Ninguna app elegible supera 1 MB de caché.");

            SharedPreferences livePrefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            livePrefs.edit().putString(KEY_RESULTS, "[]").apply();
            publish(5, "Cache Engine", "Leyendo " + eligible + " apps con más de 1 MB", 0, eligible, 0L, 0L);
            CacheCleaner.ClearResult result = com.codehub.app.codesu.engine.CacheEngine.run(context, apps,
                    (completed, total, packageName, finished, accepted, freed, unmeasured) -> {
                        int percent = total == 0 ? 95 : 5 + (int) (completed * 90L / total);
                        String phase;
                        if (!finished) {
                            phase = "EJECUTANDO · Package Manager";
                        } else if (accepted) {
                            phase = "Package Manager confirmó la limpieza";
                        } else {
                            phase = "Package Manager rechazó la limpieza";
                        }
                        if (finished && packageName != null && !packageName.isEmpty()) {
                            appendLiveResult(context, livePrefs, byPackage.get(packageName),
                                    packageName, accepted);
                        }
                        publish(percent, phase, packageName, completed, total, freed, 0L);
                    }, this::isStopped);
            int attempted = result.cleared + result.failed;
            int successRate = attempted == 0 ? 0 : Math.round(result.cleared * 100f / attempted);
            int spaceRate = result.targetBytes <= 0 ? 0
                    : Math.min(100, Math.round(result.verifiedFreedBytes * 100f / result.targetBytes));
            context.getSharedPreferences("codesu_cache_cleaner", Context.MODE_PRIVATE).edit()
                    .putInt("last_success_rate", successRate)
                    .putInt("last_space_rate", spaceRate)
                    .putLong("last_freed_bytes", result.verifiedFreedBytes)
                    .apply();
            Data output = new Data.Builder()
                    .putInt(KEY_CLEARED, result.cleared)
                    .putInt(KEY_FAILED, result.failed)
                    .putLong(KEY_FREED, result.verifiedFreedBytes)
                    .putLong(KEY_TARGET, result.targetBytes)
                    .putInt("unmeasured", result.unmeasuredApps)
                    .putInt("success_rate", successRate)
                    .putInt("space_rate", spaceRate)
                    .putString(KEY_ERROR, result.failureSummary.isEmpty()
                            ? (result.cleared == 0 ? "Package Manager no confirmó ninguna limpieza." : "")
                            : result.failureSummary)
                    .build();
            publish(100, result.failed == 0 ? "Cache Engine completado" : "Cache Engine terminó con apps pendientes",
                    result.cleared + " apps limpias · espacio libre real +"
                            + CacheCleaner.formatBytes(com.codehub.app.codesu.engine.CacheEngine.lastDeviceFreedBytes),
                    result.cleared, result.failed,
                    result.verifiedFreedBytes, result.targetBytes);
            return result.cleared == 0 ? Result.failure(output) : Result.success(output);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return failure("Limpieza cancelada antes de iniciar la siguiente app.");
        } catch (SecurityException e) {
            return failure("CodeService perdió la autorización durante la limpieza. Vuelve a conectar el motor CodeSu.");
        } catch (Exception e) {
            com.codehub.app.codesu.engine.EngineLog.error(context, "CW-900", "Excepción en CacheCleanerWorker", e);
            String detail = e.getMessage();
            return failure(detail == null || detail.trim().isEmpty()
                    ? "Error inesperado durante la limpieza de caché." : detail);
        } finally {
            CacheCleaner.removeCleanupSnapshot(context, snapshotId);
        }
    }

    @Override
    public void onStopped() {
        super.onStopped();
        com.codehub.app.codesu.util.ShizukuPlusUtils.cancelCurrentCacheClear();
    }

    private Result failure(String message) {
        try { com.codehub.app.codesu.engine.BotReporter.report(getApplicationContext(), "CW-001",
                "Tarea de caché terminó con error: " + message, com.codehub.app.codesu.engine.EngineLog.tail(getApplicationContext(), 1800)); }
        catch (Throwable ignored) { }
        Data data = new Data.Builder().putString(KEY_ERROR, message).putInt(KEY_CLEARED, 0)
                .putInt(KEY_FAILED, 0).putLong(KEY_FREED, 0L).build();
        return Result.failure(data);
    }

    /** Escribe el resultado por app para que la lista de Cache Cleaner muestre el badge en vivo. */
    private void appendLiveResult(Context context, SharedPreferences prefs, CacheAppInfo app,
                                  String packageName, boolean accepted) {
        try {
            JSONArray rows = new JSONArray(prefs.getString(
                    KEY_RESULTS, "[]"));
            String label = app == null ? packageName : app.label;
            long before = app == null ? -1L : app.cacheBytes;
            long after = -1L;
            try {
                after = Math.max(0L, CacheCleaner.queryCacheBytes(context, packageName));
            } catch (Exception ignored) {
                // Sin estadísticas de uso el tamaño real no es medible; el badge sigue siendo útil.
            }
            JSONObject row = new JSONObject().put("pkg", packageName).put("label", label)
                    .put("status", accepted ? "cleared" : "failed")
                    .put("before", before).put("after", after)
                    .put("freed", after >= 0L && before >= 0L ? Math.max(0L, before - after) : 0L);
            rows.put(row);
            prefs.edit().putString(KEY_RESULTS, rows.toString()).apply();
        } catch (Exception ignored) {
            // Los resultados son informativos: nunca bloquean la limpieza.
        }
    }

    private void publish(int percent, String phase, String current, int completed, int total,
                         long freed, long target) {
        int bounded = Math.max(0, Math.min(100, percent));
        Data data = new Data.Builder().putInt(KEY_PERCENT, bounded).putString(KEY_PHASE, phase)
                .putString(KEY_CURRENT, current).putInt(KEY_CLEARED, completed)
                .putInt(KEY_FAILED, total).putLong(KEY_FREED, freed).putLong(KEY_TARGET, target).build();
        setProgressAsync(data);
        setForegroundAsync(foregroundInfo(bounded, phase + " · " + current));
    }

    private ForegroundInfo foregroundInfo(int progress, String text) {
        Context context = getApplicationContext();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null && manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(new NotificationChannel(CHANNEL_ID,
                        "Limpieza de caché CodeSu", NotificationManager.IMPORTANCE_LOW));
            }
        }
        Notification notification = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.codesu_ic_launcher_foreground)
                .setContentTitle("CodeSu · limpieza de caché")
                .setContentText(text)
                .setProgress(100, Math.max(0, Math.min(100, progress)), false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .build();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            return new ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        return new ForegroundInfo(NOTIFICATION_ID, notification);
    }
}
