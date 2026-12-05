package com.codehub.app.codesu.engine;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Bitácora local del Cache Engine: cada estrategia deja su resultado real para diagnosticar. */
public final class EngineLog {

    private static final String FILE = "cache_engine.log";
    private static final long MAX_BYTES = 160L * 1024L;
    private static final Object LOCK = new Object();

    private EngineLog() { }

    /** Errores de la ejecución en curso (código + mensaje): alimenta el resumen enviado al bot. */
    private static final java.util.List<String> RUN_ERRORS = new java.util.ArrayList<>();

    public static void beginRun() { synchronized (RUN_ERRORS) { RUN_ERRORS.clear(); } }

    public static java.util.List<String> runErrors() {
        synchronized (RUN_ERRORS) { return new java.util.ArrayList<>(RUN_ERRORS); }
    }

    /** Registra el error en la bitácora, lo guarda para el resumen y lo envía al bot con su código. */
    public static void error(Context context, String code, String message) {
        log(context, "ERR[" + code + "] " + message);
        synchronized (RUN_ERRORS) { if (RUN_ERRORS.size() < 200) RUN_ERRORS.add(code + " " + message); }
        BotReporter.report(context, code, message, tail(context, 1800));
    }

    public static void error(Context context, String code, String message, Throwable t) {
        log(context, "ERR[" + code + "] " + message + " · " + t);
        synchronized (RUN_ERRORS) { if (RUN_ERRORS.size() < 200) RUN_ERRORS.add(code + " " + message + " · " + t); }
        BotReporter.reportThrowable(context, code, message, t);
    }

    public static void log(Context context, String message) {
        if (context == null || message == null) return;
        synchronized (LOCK) {
            try {
                File file = new File(context.getFilesDir(), FILE);
                if (file.length() > MAX_BYTES) file.delete();
                String line = new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(new Date())
                        + " " + message + "\n";
                try (FileOutputStream out = new FileOutputStream(file, true)) {
                    out.write(line.getBytes(StandardCharsets.UTF_8));
                    out.getFD().sync(); // sobrevive a un reinicio brusco del equipo
                }
            } catch (IOException | RuntimeException ignored) {
                // La bitácora nunca interrumpe la limpieza.
            }
        }
    }

    public static String tail(Context context, int maxChars) {
        synchronized (LOCK) {
            try {
                File file = new File(context.getFilesDir(), FILE);
                if (!file.exists()) return "(sin registros todavía)";
                byte[] data = new byte[(int) Math.min(file.length(), 200_000L)];
                try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
                    long skip = file.length() - data.length;
                    if (skip > 0) in.skip(skip);
                    int read = in.read(data);
                    String text = new String(data, 0, Math.max(0, read), StandardCharsets.UTF_8);
                    return text.length() <= maxChars ? text : text.substring(text.length() - maxChars);
                }
            } catch (IOException | RuntimeException e) {
                return "(no se pudo leer la bitácora)";
            }
        }
    }
}
