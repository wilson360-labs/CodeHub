package com.codehub.app.codesu;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.room.Room;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.codehub.app.codesu.data.Database;
import com.codehub.app.codesu.util.AutoKillHelper;
import com.codehub.app.codesu.util.PowerGuard;
import com.codehub.app.codesu.util.CodeEngine;

/**
 * CodeSu vive dentro de CodeHub (com.codehub.app): ya no es una Application
 * propia. {@link CodeHubApp} llama a {@link #init(Context)} desde su onCreate
 * para inicializar la Room DB, las settings, el executor y los servicios de
 * auto-kill de este módulo.
 */
public class App {

    private static final String DATABASE_NAME = "database";

    public static final String THEME_MODE = "themeMode";
    public static final String KILLER_MODE = "killerMode";
    public static final String KILLER_LEVEL = "killLevel";
    public static final String LIST_MODE = "listMode";
    public static final String SELECTION_MODE = "selectionMode";
    public static final String HIDE_KILL_MY_APPS = "hideKillMyApps";
    public static final String HIDE_DEFAULT_LAUNCHER = "hideDefaultLauncher";
    public static final String HIDE_DEFAULT_ALARM = "hideDefaultAlarm";
    public static final String HIDE_DEFAULT_KEYBOARD = "hideDefaultKeyboard";
    public static final String HIDE_DEFAULT_DIALER = "hideDefaultDialer";
    public static final String HIDE_DEFAULT_SMS = "hideDefaultSMS";
    public static final String HIDE_CRITICAL_SYSTEM_APPS = "hideCriticalSystemApps";
    public static final String SHOW_PKG_NAME = "showPkgName";
    public static final String CLICK_TO_APP_INFO = "clickToAppInfo";
    public static final String LONG_CLICK_TO_MENU = "longClickToMenu";
    public static final String SHOW_SCROLL_ANIMATION = "showScrollAnimation";
    public static final String SCREEN_OFF_AUTO_KILL = "screenOffAutoKill";
    public static final String SCREEN_OFF_AUTO_KILL_DELAY = "screenOffAutoKillDelay";
    public static final String SCREEN_OFF_AUTO_KILL_START_TIME = "screenOffAutoKillStartTime";
    public static final String SCHEDULED_AUTO_KILL = "scheduledTimeAutoKill";
    public static final String SCHEDULED_AUTO_KILL_HOUR = "scheduledTimeAutoKillHour";
    public static final String SCHEDULED_AUTO_KILL_MINUTE = "scheduledTimeAutoKillMinute";
    public static final String SCHEDULED_AUTO_KILL_DATE = "scheduledTimeAutoKillDate";

    public static Database database;
    public static SharedPreferences settings;
    public static Context context;
    public static ExecutorService executorService;
    public static Handler handler;
    public static boolean isFirstRun;

    /** Inicializa el módulo CodeSu dentro del proceso de CodeHub. Idempotente. */
    public static void init(Context appContext) {
        if (database != null)
            return;
        context = appContext.getApplicationContext();
        cleanupLegacyArtifacts(context);
        com.codehub.app.codesu.util.HiddenApiHelper.ensureExemptions();
        database = buildDatabase(context);
        settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE);
        executorService = Executors.newSingleThreadExecutor();
        handler = new Handler(Looper.getMainLooper());
        isFirstRun = settings.getBoolean("isFirstRun", true);
        if (isFirstRun)
            settings.edit().putBoolean("isFirstRun", false).apply();
        CodeEngine.disableLegacyGameAutomation(context);
        initAutoKillServices();
        PowerGuard.initialize(context);
    }

    /** Removes private files left by the retired Samsung engine on app upgrade. */
    private static void cleanupLegacyArtifacts(Context context) {
        try {
            context.getSharedPreferences("codesu_samsung_root", Context.MODE_PRIVATE)
                    .edit().clear().apply();
        } catch (RuntimeException ignored) {
        }
        try {
            File files = context.getFilesDir();
            File packageRoot = files == null ? null : files.getParentFile();
            if (packageRoot == null) return;
            File canonicalRoot = packageRoot.getCanonicalFile();
            for (String name : new String[]{"b", "srvcmd"}) {
                File artifact = new File(packageRoot, name);
                if (artifact.isFile()
                        && canonicalRoot.equals(artifact.getCanonicalFile().getParentFile())) {
                    // These names were private payload files and are no longer used by CodeSu.
                    //noinspection ResultOfMethodCallIgnored
                    artifact.delete();
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static Database buildDatabase(Context context) {
        return Room.databaseBuilder(context, Database.class, DATABASE_NAME)
                .fallbackToDestructiveMigration()
                .build();
    }

    public static synchronized Database getDatabase() {
        return database;
    }

    /**
     * Recreates the Room file after corruption. The damaged files are renamed,
     * never deleted, so the exclusion list can still be recovered manually.
     * Transient I/O errors are not treated as corruption: they never wipe data.
     */
    public static synchronized boolean recoverDatabase(Throwable cause) {
        if (context == null || !isDatabaseCorruption(cause)) return false;
        try {
            if (database != null) database.close();
        } catch (RuntimeException ignored) {
        }
        database = null;
        File db = context.getDatabasePath(DATABASE_NAME);
        String suffix = ".corrupt-" + System.currentTimeMillis();
        if (db.exists() && !db.renameTo(new File(db.getPath() + suffix))) {
            // Could not preserve the file; do not destroy it.
            database = buildDatabase(context);
            return false;
        }
        moveOrDelete(new File(db.getPath() + "-wal"), suffix);
        moveOrDelete(new File(db.getPath() + "-shm"), suffix);
        moveOrDelete(new File(db.getPath() + "-journal"), suffix);
        database = buildDatabase(context);
        return true;
    }

    /** True only for errors that mean the database file itself is unusable. */
    public static boolean isDatabaseCorruption(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < 8; depth++) {
            String message = current.getMessage();
            if (message != null) {
                String lower = message.toLowerCase(java.util.Locale.US);
                if (lower.contains("malformed")
                        || lower.contains("not a database")
                        || lower.contains("sqlite_corrupt")
                        || lower.contains("database corrupt")
                        || lower.contains("no such table")
                        || lower.contains("cannot verify the data integrity")) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }

    private static void moveOrDelete(File file, String suffix) {
        if (!file.exists()) return;
        if (!file.renameTo(new File(file.getPath() + suffix))) {
            // Sidecars cannot be reused with the fresh database.
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    public static void setAppThemeMode() {
        int themeMode = App.settings.getInt(App.THEME_MODE, 0);
        if (themeMode == 0)
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        else if (themeMode == 1)
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        else if (themeMode == 2)
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
    }

    public static void initAutoKillServices() {
        // Foreground services run even when POST_NOTIFICATIONS is denied;
        // Android only hides their notification.
        if (settings.getBoolean(SCREEN_OFF_AUTO_KILL, false))
            AutoKillHelper.enableScreenOffKill();
        else
            AutoKillHelper.disableScreenOffKill();
        if (settings.getBoolean(SCHEDULED_AUTO_KILL, false))
            AutoKillHelper.initializeScheduledKill();
        else
            AutoKillHelper.disableScheduledKill();
    }
}
