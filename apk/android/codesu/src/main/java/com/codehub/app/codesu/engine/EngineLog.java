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
