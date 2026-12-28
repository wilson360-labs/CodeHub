package com.codehub.app.codesu.engine;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Envía al bot (POST /api/crash-report -> Telegram) cada error del servicio CodeSu con su
 * código. Los reportes se guardan primero en disco (sobreviven a un reinicio del equipo)
 * y se reintentan al abrir la app. Nunca lanza excepciones hacia el llamador.
 *
 * Códigos: CE heredados · CS servicio CodeSu.
 */
public final class BotReporter {

    private static final String ENDPOINT = "https://codehub-backend.tail3316ae.ts.net/api/crash-report";
    // Keep the on-disk filenames to deliver reports queued by previous CodeHub versions.
    private static final String PENDING_FILE = "cache_engine_pending_reports.jsonl";
    private static final String MARKER_FILE = "cache_engine_run.marker";
    private static final int MAX_PENDING = 60;
    private static final int MAX_PER_CODE = 4;      // por proceso; el resto va en el resumen
    private static final int MAX_STACK_CHARS = 3000;

    private static final Object LOCK = new Object();
    private static final Map<String, Integer> SENT_BY_CODE = new HashMap<>();
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cache-engine-bot");
        t.setDaemon(true);
        return t;
    });

    private BotReporter() { }

    /** Error con código. {@code detail} puede ser null. */
    public static void report(Context context, String code, String message, String detail) {
        report(context, code, message, detail, false, false);
    }

    public static void report(Context context, String code, String message, String detail,
                              boolean fatal, boolean force) {
        if (context == null) return;
        try {
            synchronized (SENT_BY_CODE) {
                Integer n = SENT_BY_CODE.get(code);
                n = n == null ? 1 : n + 1;
                SENT_BY_CODE.put(code, n);
                if (!force && n > MAX_PER_CODE) return;
            }
            final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            final JSONObject body = build(app, code, message, detail, fatal);
            IO.execute(() -> {
                try { enqueue(app, body); flush(app); } catch (Throwable ignored) { }
            });
        } catch (Throwable ignored) { }
    }

    public static void reportThrowable(Context context, String code, String message, Throwable t) {
        String detail = "";
        try {
            java.io.StringWriter sw = new java.io.StringWriter();
            t.printStackTrace(new java.io.PrintWriter(sw));
            detail = sw.toString();
        } catch (Throwable ignored) { }
        report(context, code, message + (t == null ? "" : " · " + t), detail, false, true);
    }

    /** Reintenta lo pendiente (llamar al abrir la app). */
    public static void flushAsync(Context context) {
        if (context == null) return;
        final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        IO.execute(() -> { try { flush(app); } catch (Throwable ignored) { } });
    }

    // ------------------------------------------------------------ marcador de ejecución

    /** Marca que el motor empezó; si el equipo se reinicia, el marcador queda en disco. */
    public static void markRunStart(Context context, String info) {
        try {
            File f = new File(context.getFilesDir(), MARKER_FILE);
            try (FileOutputStream out = new FileOutputStream(f, false)) {
                String s = System.currentTimeMillis() + "\n" + info + "\n";
                out.write(s.getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
        } catch (Throwable ignored) { }
    }

    public static void markRunEnd(Context context) {
        try { //noinspection ResultOfMethodCallIgnored
            new File(context.getFilesDir(), MARKER_FILE).delete(); } catch (Throwable ignored) { }
    }

    /**
     * Al abrir la app: si quedó un marcador, la tarea anterior no terminó
     * (crash, proceso muerto o reinicio del equipo). Se reporta con la bitácora completa.
     */
    public static void checkPreviousRun(Context context) {
        try {
            File f = new File(context.getFilesDir(), MARKER_FILE);
            if (!f.exists()) { flushAsync(context); return; }
            String startedAt = ""; String info = "";
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                startedAt = br.readLine(); info = br.readLine();
            }
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            long started = 0L;
            try { started = Long.parseLong(startedAt == null ? "0" : startedAt.trim()); } catch (NumberFormatException ignored) { }
            long bootTime = System.currentTimeMillis() - SystemClock.elapsedRealtime();
            boolean rebooted = started > 0L && bootTime > started;
            String code = rebooted ? "CE-901" : "CE-902";
            String msg = rebooted
                    ? "EL EQUIPO SE REINICIÓ durante una tarea CodeSu"
                    : "El proceso murió durante una tarea CodeSu (sin reinicio del equipo)";
            String detail = "inicio=" + started + " arranque_equipo=" + bootTime + "\n" + (info == null ? "" : info)
                    + "\n--- bitácora ---\n" + EngineLog.tail(context, 2200);
            report(context, code, msg, detail, true, true);
        } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------ internos

    private static JSONObject build(Context ctx, String code, String message, String detail, boolean fatal) throws Exception {
        JSONObject b = new JSONObject();
        b.put("fatal", fatal);
        b.put("tag", "cache-engine:" + code);
        b.put("exceptionClass", "CodeSu." + code);
        b.put("message", message == null ? "" : message);
        String d = detail == null ? "" : detail;
        if (d.length() > MAX_STACK_CHARS) d = d.substring(d.length() - MAX_STACK_CHARS);
        b.put("stackTrace", d);
        String versionName = "";
        try { versionName = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName; } catch (Throwable ignored) { }
        b.put("appVersion", versionName);
        b.put("platform", "android");
        b.put("deviceModel", Build.MANUFACTURER + " " + Build.MODEL);
        b.put("androidVersion", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        b.put("timestamp", System.currentTimeMillis());
        return b;
    }

    private static void enqueue(Context ctx, JSONObject body) throws Exception {
        synchronized (LOCK) {
            File f = new File(ctx.getFilesDir(), PENDING_FILE);
            List<String> lines = readLines(f);
            lines.add(body.toString().replace('\n', ' ').replace('\r', ' '));
            while (lines.size() > MAX_PENDING) lines.remove(0);
            writeLines(f, lines);
        }
    }

    private static void flush(Context ctx) throws Exception {
        synchronized (LOCK) {
            File f = new File(ctx.getFilesDir(), PENDING_FILE);
            List<String> lines = readLines(f);
            if (lines.isEmpty()) return;
            List<String> failed = new ArrayList<>();
            boolean offline = false;
            for (String line : lines) {
                if (offline) { failed.add(line); continue; }
                if (!post(line)) { failed.add(line); offline = true; }
            }
            if (failed.isEmpty()) //noinspection ResultOfMethodCallIgnored
                f.delete();
            else writeLines(f, failed);
        }
    }

    private static boolean post(String json) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(ENDPOINT).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setDoOutput(true);
            try (OutputStream os = conn.getOutputStream()) { os.write(json.getBytes(StandardCharsets.UTF_8)); }
            return conn.getResponseCode() == 200;
        } catch (Throwable t) {
            return false;
        } finally {
            if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) { }
        }
    }

    private static List<String> readLines(File f) {
        List<String> out = new ArrayList<>();
        if (!f.exists()) return out;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String l;
            while ((l = br.readLine()) != null) if (!l.trim().isEmpty()) out.add(l);
        } catch (Throwable ignored) { }
        return out;
    }

    private static void writeLines(File f, List<String> lines) throws Exception {
        try (FileOutputStream out = new FileOutputStream(f, false)) {
            for (String l : lines) out.write((l + "\n").getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
    }
}
