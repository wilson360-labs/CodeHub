package com.codehub.app;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;

/** One-time removal of private data written by the retired native assistant. */
final class LegacyAssistantCleanup {
    private static final String MIGRATION_PREFS = "codehub";
    private static final String MIGRATION_KEY = "assistant_legacy_data_removed_v1";

    private LegacyAssistantCleanup() {}

    static void run(Context context) {
        SharedPreferences marker = context.getSharedPreferences(MIGRATION_PREFS, Context.MODE_PRIVATE);
        if (marker.getBoolean(MIGRATION_KEY, false)) return;
        File sharedPrefs = new File(context.getApplicationInfo().dataDir, "shared_prefs");
        File[] files = sharedPrefs.listFiles();
        if (files != null) {
            for (File file : files) {
                String name = file.getName();
                if (name.startsWith("native_wile_chat") && name.endsWith(".xml")) {
                    context.getSharedPreferences(name.substring(0, name.length() - 4), Context.MODE_PRIVATE)
                        .edit().clear().commit();
                    // Android owns these XML files; clear through SharedPreferences, never delete them directly.
                }
            }
        }
        File[] cacheFiles = context.getCacheDir().listFiles();
        if (cacheFiles != null) for (File file : cacheFiles) {
            if (file.getName().startsWith("jarvis-voice-")) file.delete();
        }
        marker.edit().putBoolean(MIGRATION_KEY, true).apply();
    }
}
