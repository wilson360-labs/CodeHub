package com.codehub.app.codesu.util;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.app.ActivityManager;
import android.os.Handler;
import android.os.Looper;

import androidx.core.content.ContextCompat;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import com.codehub.app.codesu.App;
import com.codehub.app.codesu.worker.PowerCheckWorker;

import java.util.concurrent.TimeUnit;

/**
 * Puente para comprobaciones de batería, tareas manuales y preparación
 * automática optativa cuando un juego reconocido pasa a primer plano.
 */
public final class PowerGuard {

    public static final String PREF_BATTERY_SAVER = CodeEngine.PREF_BATTERY_DETECTION;
    public static final String PREF_GAME_MODE = CodeEngine.PREF_GAME_DETECTION;
    public static final String PREF_MODE = CodeEngine.PREF_PROFILE;
    public static final String MODE_NORMAL = CodeEngine.PROFILE_BALANCED;
    public static final String MODE_SAVER = CodeEngine.PROFILE_SAVER;
    public static final String MODE_GAME = CodeEngine.PROFILE_PERFORMANCE;

    public static final String ACTION_CHECK_NOW = "com.codehub.app.codesu.action.POWER_CHECK_NOW";
    public static final String ACTION_RUN_KILL = "com.codehub.app.codesu.action.POWER_RUN_KILL";

    private static final String WORK_NAME = "codesu_power_check";

    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static final Object LOCK = new Object();
    private static int clients;
    private static volatile boolean registered;

    private static final BroadcastReceiver BATTERY_RECEIVER = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (Intent.ACTION_BATTERY_CHANGED.equals(action)
                    || Intent.ACTION_BATTERY_LOW.equals(action)
                    || ACTION_CHECK_NOW.equals(action)) {
                evaluateBattery(context, intent);
            }
        }
    };

    private PowerGuard() {}

    public static boolean isBatterySaverEnabled() {
        return App.context != null && CodeEngine.isBatteryDetectionEnabled(App.context);
    }

    public static boolean isGameModeEnabled() {
        return App.context != null && CodeEngine.isGameDetectionEnabled(App.context);
    }

    public static boolean isAnyModeEnabled() {
        return isBatterySaverEnabled() || isGameModeEnabled();
    }

    public static String currentMode(Context context) {
        return CodeEngine.currentProfile(context);
    }

    /** Programa una comprobación de batería incluso con la app cerrada. */
    public static void initialize(Context context) {
        if (context == null) return;
        try {
            PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(
                    PowerCheckWorker.class, 15L, TimeUnit.MINUTES)
                    .setConstraints(new Constraints.Builder().build())
                    .build();
            WorkManager.getInstance(context.getApplicationContext()).enqueueUniquePeriodicWork(
                    WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request);
        } catch (RuntimeException ignored) {
            // WorkManager puede no estar disponible en builds exóticos: el receiver sigue activo.
        }
        evaluateBattery(context.getApplicationContext(), null);
    }

    /** Registra el monitor en primer plano; varias pantallas/servicios pueden compartirlo. */
    public static void start(Context context) {
        if (context == null) return;
        synchronized (LOCK) {
            clients++;
            if (registered) return;
            IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            filter.addAction(Intent.ACTION_BATTERY_LOW);
            filter.addAction(ACTION_CHECK_NOW);
            try {
                ContextCompat.registerReceiver(context.getApplicationContext(), BATTERY_RECEIVER,
                        filter, ContextCompat.RECEIVER_NOT_EXPORTED);
                registered = true;
            } catch (RuntimeException ignored) {
                registered = false;
            }
        }
        evaluateBattery(context.getApplicationContext(), null);
    }

    public static void stop(Context context) {
        synchronized (LOCK) {
            clients = Math.max(0, clients - 1);
            if (clients > 0 || !registered) return;
            registered = false;
            if (context != null) {
                try {
                    context.getApplicationContext().unregisterReceiver(BATTERY_RECEIVER);
                } catch (IllegalArgumentException ignored) {
                    // Ya desregistrado por el sistema.
                }
            }
        }
    }

    /** Compatibilidad para Worker y receiver de arranque; solo evalúa batería. */
    public static void evaluateNow(Context context) {
        if (context == null) return;
        evaluateBattery(context.getApplicationContext(), null);
    }

    /** Evalúa batería con el Intent sticky o, si no hay, con BatteryManager directo. */
    public static void evaluateBattery(Context context, Intent batteryIntent) {
        if (context == null) return;
        int level;
        boolean charging;
        if (batteryIntent != null && batteryIntent.hasExtra(BatteryManager.EXTRA_LEVEL)) {
            int scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            level = scale <= 0 ? 0
                    : batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / scale;
            int plugged = batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            charging = plugged != 0;
        } else {
            BatteryManager manager = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
            level = manager == null ? -1 : manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            charging = manager != null && manager.isCharging();
        }
        if (level < 0) return;
        CodeEngine.onBattery(context.getApplicationContext(), level, charging);
    }

    /** Acción explícita del receiver; mantiene la preferencia de engine del usuario. */
    public static void killBackgroundApps(Context context, String keepPackage, String reason,
                                          java.util.function.Consumer<Boolean> done) {
        Runnable task = () -> {
            boolean ok = CodeEngine.killBackgroundApps(context, keepPackage, -1);
            HANDLER.post(() -> {
                if (done != null) done.accept(ok);
            });
        };
        if (App.executorService != null)
            App.executorService.execute(task);
        else
            new Thread(task, "codesu-power-kill").start();
    }

    /** Uses a gentle stop level on devices with under 4 GiB RAM during game prep. */
    public static void prepareGameSession(Context context, String keepPackage,
                                          java.util.function.Consumer<Boolean> done) {
        if (context == null) {
            if (done != null) HANDLER.post(() -> done.accept(false));
            return;
        }
        Context app = context.getApplicationContext();
        ActivityManager manager = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        if (manager != null) manager.getMemoryInfo(memory);
        int level = manager != null && memory.totalMem < 4L * 1024L * 1024L * 1024L ? 0 : -1;
        Runnable task = () -> {
            boolean ok = CodeEngine.killBackgroundApps(app, keepPackage, level);
            HANDLER.post(() -> {
                if (done != null) done.accept(ok);
            });
        };
        if (App.executorService != null) App.executorService.execute(task);
        else new Thread(task, "codesu-game-prepare").start();
    }
}
