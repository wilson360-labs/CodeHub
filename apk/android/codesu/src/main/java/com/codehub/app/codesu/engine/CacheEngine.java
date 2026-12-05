package com.codehub.app.codesu.engine;

import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.codehub.app.codesu.model.CacheAppInfo;
import com.codehub.app.codesu.util.CacheCleaner;
import com.codehub.app.codesu.util.CacheSafety;
import com.codehub.app.codesu.util.ShizukuPlusUtils;

/**
 * Cache Engine: procesador de caché por lotes con medición real.
 *
 * Etapas (todas por el AIDL de CodeService, que corre con permisos shell):
 *  1. LECTURA   – tamaño fresco de cada app (StorageStats) y espacio libre real del equipo.
 *  2. LIMPIEZA  – deepClearApp en paralelo y por lotes: pm clear --cache-only + borrado
 *                 físico de la caché externa, midiendo bytes en disco.
 *  3. MEDICIÓN  – una sola pasada masiva tras asentar el sistema; solo cuenta lo que bajó.
 *  4. ESCALADO  – lo no confirmado se repite con force-stop (libera archivos abiertos).
 *  5. RECORTE   – lo que aún queda se pide al sistema con trim-caches hasta el espacio exacto
 *                 necesario (libre actual + bytes pendientes), no una purga abierta.
 *
 * Nada se declara limpio sin una reducción medida o bytes borrados comprobados en disco.
 */
public final class CacheEngine {

    private static final int PARALLEL = 3;
    private static final int BATCH = 9;
    private static final long MIN_REAL_DROP = 64L * 1024L;
    private static final long NEAR_EMPTY = 4096L;

    /** Espacio libre real ganado por la última ejecución (StatFs de /data). */
    public static volatile long lastDeviceFreedBytes = 0L;

    private CacheEngine() { }

    /**
     * `trim-caches` global: desactivado. Pide al sistema purgar cachés de todo el equipo y es
     * el principal sospechoso de los reinicios del móvil. Actívalo solo para pruebas.
     */
    private static final boolean ENABLE_GLOBAL_TRIM = false;

    /** Envoltorio: marca la ejecución (detecta reinicios), reporta cada fallo y envía el resumen al bot. */
    public static CacheCleaner.ClearResult run(Context context, List<CacheAppInfo> apps,
                                               CacheCleaner.ProgressListener listener,
                                               CacheCleaner.CancellationCheck cancel) throws Exception {
        EngineLog.beginRun();
        BotReporter.markRunStart(context, Build.MANUFACTURER + " " + Build.MODEL + " sdk=" + Build.VERSION.SDK_INT
                + " apps=" + (apps == null ? 0 : apps.size()));
        try {
            CacheCleaner.ClearResult r = runInternal(context, apps, listener, cancel);
            sendSummary(context, r, null);
            return r;
        } catch (InterruptedException e) {
            EngineLog.log(context, "CANCELADO " + e.getMessage());
            throw e;
        } catch (Throwable t) {
            EngineLog.error(context, "CE-900", "Cache Engine abortó", t);
            sendSummary(context, null, t);
            if (t instanceof Exception) throw (Exception) t;
            throw new RuntimeException(t);
        } finally {
            BotReporter.markRunEnd(context);
        }
    }

    /** Un solo mensaje con todos los códigos de error de la ejecución + bitácora. */
    private static void sendSummary(Context context, CacheCleaner.ClearResult r, Throwable fatal) {
        try {
            List<String> errors = EngineLog.runErrors();
            if (errors.isEmpty() && fatal == null && r != null && r.failed == 0) return;
            Map<String, Integer> counts = new LinkedHashMap<>();
            for (String e : errors) {
                String code = e.split(" ", 2)[0];
                Integer n = counts.get(code);
                counts.put(code, n == null ? 1 : n + 1);
            }
            StringBuilder sb = new StringBuilder();
            if (r != null) sb.append("limpias=").append(r.cleared).append(" fallidas=").append(r.failed)
                    .append(" liberado=").append(CacheCleaner.formatBytes(r.verifiedFreedBytes)).append('\n');
            sb.append("CÓDIGOS: ").append(counts).append("\n--- errores ---\n");
            int shown = 0;
            for (String e : errors) { if (shown++ >= 12) break; sb.append(e).append('\n'); }
            sb.append("--- bitácora ---\n").append(EngineLog.tail(context, 1500));
            BotReporter.report(context, "CE-RESUMEN", "Resumen Cache Engine · " + counts.size() + " tipos de error",
                    sb.toString(), fatal != null, true);
        } catch (Throwable ignored) { }
    }

    private static CacheCleaner.ClearResult runInternal(Context context, List<CacheAppInfo> apps,
                                               CacheCleaner.ProgressListener listener,
                                               CacheCleaner.CancellationCheck cancel) throws Exception {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
            throw new IllegalStateException("Cache Engine requiere Android 11 o posterior.");
        if (!CacheCleaner.isShizukuReady())
            throw new SecurityException("CodeService no está activo o CodeHub no tiene autorización.");
        if (!ShizukuPlusUtils.startCodeSuService()) {
            String detail = ShizukuPlusUtils.getLastServiceError().trim();
            throw new IllegalStateException("CodeService no pudo iniciar su servicio AIDL"
                    + (detail.isEmpty() ? "." : ": " + detail));
        }
        String blocked = CacheSafety.blockingReason(context);
        if (blocked != null) throw new IllegalStateException(blocked);

        Set<String> protectedPkgs = CacheCleaner.getProtectedPackages(context);
        List<CacheAppInfo> targets = new ArrayList<>();
        for (CacheAppInfo app : CacheCleaner.buildCleanupPlan(apps)) {
            if (protectedPkgs.contains(app.packageName) || CacheSafety.isCritical(app.packageName)) continue;
            targets.add(app);
        }
        lastDeviceFreedBytes = 0L;
        if (targets.isEmpty()) return new CacheCleaner.ClearResult(0, 0, 0L, 0, 0L, "");

        final int total = targets.size();
        long availBefore = availableBytes();
        Map<String, Long> before = new LinkedHashMap<>();
        long targetBytes = 0L;
        for (CacheAppInfo app : targets) {
            long bytes = Math.max(0L, app.cacheBytes);
            try { bytes = Math.max(bytes, CacheCleaner.queryCacheBytes(context, app.packageName)); }
            catch (Exception ignored) { }
            before.put(app.packageName, bytes);
            targetBytes += bytes;
        }
        EngineLog.log(context, "RUN apps=" + total + " objetivo=" + CacheCleaner.formatBytes(targetBytes)
                + " libre=" + CacheCleaner.formatBytes(availBefore) + " " + Build.MANUFACTURER + " "
                + Build.MODEL + " sdk=" + Build.VERSION.SDK_INT);

        Map<String, Long> extFreed = new HashMap<>();
        Map<String, String> notes = new HashMap<>();
        Map<String, Long> freedByApp = new HashMap<>();
        long[] freedTotal = {0L};
        int[] unmeasured = {0};
        int[] doneCount = {0};
        List<CacheAppInfo> pending = new ArrayList<>(targets);
        long startedAt = SystemClock.elapsedRealtime();
        ExecutorService pool = Executors.newFixedThreadPool(PARALLEL, r -> {
            Thread t = new Thread(r, "cache-engine-worker");
            t.setDaemon(true);
            return t;
        });
        try {
            for (int level = 0; level < 2 && !pending.isEmpty(); level++) {
                boolean force = level == 1;
                if (force) {
                    List<CacheAppInfo> retry = new ArrayList<>();
                    for (CacheAppInfo app : pending) {
                        String n = notes.get(app.packageName);
                        if (n != null && n.contains("restricted")) continue; // el sistema lo bloquea: reintentar no sirve
                        retry.add(app);
                    }
                    pending = retry;
                    if (pending.isEmpty()) break;
                }
                issue(context, pool, pending, force, extFreed, notes, listener, cancel, total, doneCount, freedTotal, unmeasured);
                sleepChecked(2_000L, cancel);
                pending = measure(context, pending, before, extFreed, freedByApp, freedTotal, unmeasured,
                        listener, cancel, total, doneCount, level == 0 ? 90 : 45);
                guard(context, startedAt);
            }

            if (!pending.isEmpty() && !ENABLE_GLOBAL_TRIM) {
                EngineLog.log(context, "TRIM global omitido (pendientes=" + pending.size()
                        + "); se reportan como fallidas en lugar de purgar el sistema");
            }
            if (!pending.isEmpty() && ENABLE_GLOBAL_TRIM) {
                long needed = 0L;
                for (CacheAppInfo app : pending) needed += before.get(app.packageName);
                String err = ShizukuPlusUtils.trimCachesBy(needed + 32L * 1024L * 1024L);
                EngineLog.log(context, "TRIM pendientes=" + pending.size() + " bytes="
                        + CacheCleaner.formatBytes(needed) + " -> " + (err.isEmpty() ? "ok" : err));
                if (!err.isEmpty()) {
                    for (CacheAppInfo app : pending) notes.put(app.packageName, "trim-caches: " + err);
                }
                sleepChecked(3_000L, cancel);
                pending = measure(context, pending, before, extFreed, freedByApp, freedTotal, unmeasured,
                        listener, cancel, total, doneCount, 3);
            }
        } finally {
            pool.shutdownNow();
        }

        // Lo que sigue pendiente: aceptado solo si hay bytes realmente borrados en disco.
        List<String> failures = new ArrayList<>();
        int cleared = doneCount[0];
        int failed = 0;
        for (CacheAppInfo app : pending) {
            long ext = extFreed.containsKey(app.packageName) ? extFreed.get(app.packageName) : 0L;
            if (ext > 0L) {
                cleared++;
                freedTotal[0] += ext;
                freedByApp.put(app.packageName, ext);
                if (listener != null) listener.onProgress(cleared + failed, total, app.packageName, true, true, freedTotal[0], unmeasured[0]);
                continue;
            }
            failed++;
            long now = -1L;
            try { now = CacheCleaner.queryCacheBytes(context, app.packageName); } catch (Exception ignored) { }
            String note = notes.get(app.packageName);
            String reason = "la caché sigue en " + (now < 0 ? "tamaño no medible" : CacheCleaner.formatBytes(now))
                    + " (antes " + CacheCleaner.formatBytes(before.get(app.packageName)) + ")"
                    + (note == null || note.isEmpty() ? "" : " · " + note)
                    + " · queda para Accesibilidad";
            if (failures.size() < 6) failures.add(app.label + " (" + app.packageName + "): " + reason);
            String failNote = note == null ? "" : note;
            String failCode = failNote.contains("INTERNAL_DELETE_CACHE_FILES") ? "CE-106"
                    : failNote.contains("restricted") ? "CE-102"
                    : failNote.contains("superó") ? "CE-101"
                    : failNote.contains("omitido") ? "CE-103"
                    : failNote.contains("binder") ? "CE-104"
                    : failNote.contains("no respondió") ? "CE-105" : "CE-110";
            EngineLog.error(context, failCode, app.packageName + " " + reason);
            if (listener != null) listener.onProgress(cleared + failed, total, app.packageName, true, false, freedTotal[0], unmeasured[0]);
        }

        sleepQuiet(1_500L);
        lastDeviceFreedBytes = Math.max(0L, availableBytes() - availBefore);
        EngineLog.log(context, "END limpias=" + cleared + " fallidas=" + failed + " liberado="
                + CacheCleaner.formatBytes(freedTotal[0]) + " libreRealGanado="
                + CacheCleaner.formatBytes(lastDeviceFreedBytes));
        return new CacheCleaner.ClearResult(cleared, failed, freedTotal[0], unmeasured[0], targetBytes,
                android.text.TextUtils.join("\n", failures));
    }

    // ------------------------------------------------------------------ etapas

    private static void issue(Context context, ExecutorService pool, List<CacheAppInfo> list, boolean force,
                              Map<String, Long> extFreed, Map<String, String> notes,
                              CacheCleaner.ProgressListener listener, CacheCleaner.CancellationCheck cancel,
                              int total, int[] doneCount, long[] freedTotal, int[] unmeasured)
            throws InterruptedException {
        for (int from = 0; from < list.size(); from += BATCH) {
            checkCancel(cancel);
            String blocked = CacheSafety.blockingReason(context);
            if (blocked != null) throw new IllegalStateException(blocked);
            List<CacheAppInfo> batch = list.subList(from, Math.min(list.size(), from + BATCH));
            Map<CacheAppInfo, Future<JSONObject>> futures = new LinkedHashMap<>();
            for (CacheAppInfo app : batch) {
                if (listener != null) listener.onProgress(doneCount[0], total, app.packageName, false, false,
                        freedTotal[0], unmeasured[0]);
                futures.put(app, pool.submit(() -> ShizukuPlusUtils.deepClearApp(app.packageName, force)));
            }
            for (Map.Entry<CacheAppInfo, Future<JSONObject>> entry : futures.entrySet()) {
                checkCancel(cancel);
                String pkg = entry.getKey().packageName;
                try {
                    JSONObject r = entry.getValue().get(150L, TimeUnit.SECONDS);
                    String error = r.optString("error", "");
                    long ext = Math.max(0L, r.optLong("extFreed", 0L));
                    Long prev = extFreed.get(pkg);
                    extFreed.put(pkg, (prev == null ? 0L : prev) + ext);
                    String note = error.isEmpty()
                            ? "pm=" + (r.optString("pm", "").isEmpty() ? "Success" : r.optString("pm"))
                            + " ext=" + CacheCleaner.formatBytes(ext) + (force ? " force-stop" : "")
                            : error;
                    String pmField = r.optString("pm", "");
                    String binderField = r.optString("binder", "");
                    if (!pmField.isEmpty()) note += " | " + pmField;
                    if (!binderField.isEmpty()) note += " | binder: " + binderField;
                    notes.put(pkg, note);
                    EngineLog.log(context, (force ? "FORCE " : "CLEAN ") + pkg + " " + note);
                    // Cada fallo de la llamada llega al bot con su código (el detalle va en el resumen).
                    if (!error.isEmpty()) EngineLog.error(context, "CE-120", pkg + " " + error);
                    else if (pmField.contains("superó")) EngineLog.error(context, "CE-101", pkg + " " + pmField);
                    else if (pmField.contains("restricted")) EngineLog.error(context, "CE-102", pkg + " " + pmField);
                    else if (pmField.contains("omitido")) EngineLog.error(context, "CE-103", pkg + " " + pmField);
                    if (!binderField.isEmpty()) EngineLog.error(context, "CE-104", pkg + " " + binderField);
                } catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException e) {
                    notes.put(pkg, "CodeService no respondió a tiempo");
                    EngineLog.error(context, "CE-105", "CodeService no respondió para " + pkg, e);
                }
            }
            if (from + BATCH < list.size()) sleepChecked(CacheSafety.MIN_PAUSE_MS, cancel);
        }
    }

    /** Mide todas las apps de una vez; devuelve las que siguen sin reducción real. */
    private static List<CacheAppInfo> measure(Context context, List<CacheAppInfo> list, Map<String, Long> before,
                                              Map<String, Long> extFreed, Map<String, Long> freedByApp,
                                              long[] freedTotal, int[] unmeasured,
                                              CacheCleaner.ProgressListener listener,
                                              CacheCleaner.CancellationCheck cancel, int total, int[] doneCount,
                                              int attempts) throws InterruptedException {
        List<CacheAppInfo> pending = new ArrayList<>(list);
        // El Package Manager borra en una cola serial: se espera mientras haya progreso real
        // (menos apps pendientes o más espacio libre) y se corta si pasa ~15 s sin avance.
        int idle = 0;
        int lastPending = pending.size();
        long lastFree = availableBytes();
        for (int attempt = 0; attempt < attempts && !pending.isEmpty(); attempt++) {
            if (attempt > 0) sleepChecked(1_000L, cancel);
            long free = availableBytes();
            if (attempt > 0 && attempt % 5 == 0)
                EngineLog.log(context, "ESPERA t=" + attempt + "s pendientes=" + pending.size()
                        + " libre=" + CacheCleaner.formatBytes(free));
            List<CacheAppInfo> next = new ArrayList<>();
            for (CacheAppInfo app : pending) {
                checkCancel(cancel);
                long start = before.get(app.packageName);
                long now;
                try { now = CacheCleaner.queryCacheBytes(context, app.packageName); }
                catch (Exception e) { now = -1L; }
                long ext = extFreed.containsKey(app.packageName) ? extFreed.get(app.packageName) : 0L;
                boolean dropped = now >= 0L && (now <= NEAR_EMPTY || start - now >= MIN_REAL_DROP);
                boolean unmeasurable = now < 0L && ext > 0L;
                if (dropped || unmeasurable) {
                    long freed = Math.max(Math.max(0L, start - Math.max(0L, now)), ext);
                    freedByApp.put(app.packageName, freed);
                    freedTotal[0] += freed;
                    if (freed <= 0L || unmeasurable) unmeasured[0]++;
                    doneCount[0]++;
                    if (listener != null) listener.onProgress(doneCount[0], total, app.packageName, true, true,
                            freedTotal[0], unmeasured[0]);
                } else {
                    next.add(app);
                }
            }
            pending = next;
            long freeNow = availableBytes();
            if (pending.size() < lastPending || freeNow - lastFree > 256L * 1024L) idle = 0; else idle++;
            lastPending = pending.size();
            lastFree = Math.max(lastFree, freeNow);
            if (idle >= 15) break;
        }
        return pending;
    }

    // ------------------------------------------------------------------ utilidades

    private static void guard(Context context, long startedAt) {
        if (SystemClock.elapsedRealtime() - startedAt > CacheSafety.MAX_RUN_MS)
            throw new IllegalStateException("Cache Engine alcanzó el límite de tiempo de seguridad.");
        String blocked = CacheSafety.blockingReason(context);
        if (blocked != null) throw new IllegalStateException(blocked);
    }

    private static long availableBytes() {
        try { return new StatFs(Environment.getDataDirectory().getPath()).getAvailableBytes(); }
        catch (RuntimeException e) { return 0L; }
    }

    private static void checkCancel(CacheCleaner.CancellationCheck cancel) throws InterruptedException {
        if (cancel != null && cancel.isCancelled()) throw new InterruptedException("Limpieza cancelada por el usuario.");
    }

    private static void sleepChecked(long ms, CacheCleaner.CancellationCheck cancel) throws InterruptedException {
        long end = SystemClock.elapsedRealtime() + ms;
        while (SystemClock.elapsedRealtime() < end) {
            checkCancel(cancel);
            Thread.sleep(Math.min(250L, Math.max(1L, end - SystemClock.elapsedRealtime())));
        }
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
