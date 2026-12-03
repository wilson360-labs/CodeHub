package com.codehub.app.codesu.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.codehub.app.codesu.App;
import com.codehub.app.codesu.MainActivity;
import com.codehub.app.codesu.R;
import com.codehub.app.codesu.util.AutoKillHelper;
import com.codehub.app.codesu.util.CodeEngine;
import com.codehub.app.codesu.util.GameList;
import com.codehub.app.codesu.util.PowerGuard;

public class AutoKillService extends Service {

    public static final String ACTION_CANCEL_SCREEN_OFF_KILL = "com.codehub.app.codesu.action.CANCEL_SCREEN_OFF_KILL";
    public static final String ACTION_SKIP_SCHEDULED_FALLBACK = "com.codehub.app.codesu.action.SKIP_SCHEDULED_FALLBACK";
    private static final String CHANNEL_ID = "auto_kill_channel";
    private static final int NOTIF_ID = 1001;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable killRunnable;
    private Runnable gameMonitorRunnable;
    private PowerManager.WakeLock currentWakeLock;
    private long gameEventsFromMs;
    private long lastRecognizedGameAtMs;
    private String foregroundPackage = "";
    private String preparedGamePackage = "";

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                if (App.settings.getBoolean(App.SCREEN_OFF_AUTO_KILL, false))
                    startScreenOffCountdown();
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                cancelScreenOffCountdown();
                clearPersistedScreenOffStartTime();
                runScheduledKillFallbackIfNeeded();
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
        PowerGuard.start(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        createNotificationChannel();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            startForeground(NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else
            startForeground(NOTIF_ID, buildNotification());

        boolean screenOffEnabled = App.settings.getBoolean(App.SCREEN_OFF_AUTO_KILL, false);
        boolean scheduledEnabled = App.settings.getBoolean(App.SCHEDULED_AUTO_KILL, false);
        boolean powerGuardEnabled = PowerGuard.isAnyModeEnabled();
        boolean gameDetectionEnabled = CodeEngine.isGameDetectionEnabled(this);
        if (!screenOffEnabled && !scheduledEnabled && !powerGuardEnabled && !gameDetectionEnabled) {
            cancelScreenOffCountdown();
            stopSelf();
            return START_NOT_STICKY;
        }

        if (gameDetectionEnabled) startGameMonitor();
        else stopGameMonitor();

        String action = intent != null ? intent.getAction() : null;
        if (ACTION_CANCEL_SCREEN_OFF_KILL.equals(action)) {
            cancelScreenOffCountdown();
        } else if (screenOffEnabled) {
            restoreScreenOffCountdownIfNeeded();
        }
        if (isDisplayInteractive() && !ACTION_SKIP_SCHEDULED_FALLBACK.equals(action))
            runScheduledKillFallbackIfNeeded();

        return START_STICKY;
    }

    private boolean isDisplayInteractive() {
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        return powerManager == null || powerManager.isInteractive();
    }

    private void startScreenOffCountdown() {
        if (!App.settings.getBoolean(App.SCREEN_OFF_AUTO_KILL, false))
            return;

        long startedAt = System.currentTimeMillis();
        App.settings.edit()
                .putLong(App.SCREEN_OFF_AUTO_KILL_START_TIME, startedAt)
                .apply();
        scheduleScreenOffKill(startedAt);
    }

    private void restoreScreenOffCountdownIfNeeded() {
        if (!App.settings.getBoolean(App.SCREEN_OFF_AUTO_KILL, false))
            return;

        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        if (powerManager == null)
            return;

        if (powerManager.isInteractive()) {
            cancelScreenOffCountdown();
            clearPersistedScreenOffStartTime();
            return;
        }

        long startedAt = App.settings.getLong(App.SCREEN_OFF_AUTO_KILL_START_TIME, -1L);
        if (startedAt <= 0L) {
            startedAt = System.currentTimeMillis();
            App.settings.edit()
                    .putLong(App.SCREEN_OFF_AUTO_KILL_START_TIME, startedAt)
                    .apply();
        }
        scheduleScreenOffKill(startedAt);
    }

    private void scheduleScreenOffKill(long startedAt) {
        cancelScreenOffCountdown();

        long delayMillis = App.settings.getInt(App.SCREEN_OFF_AUTO_KILL_DELAY, 0) * 60 * 1000L;
        long elapsedMillis = Math.max(0L, System.currentTimeMillis() - startedAt);
        long remainingMillis = Math.max(0L, delayMillis - elapsedMillis);

        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        PowerManager.WakeLock wakeLock = null;
        if (powerManager != null) {
            wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "CodeSu:ScreenOffWakeLock"
            );
            wakeLock.acquire(remainingMillis + 10000L);
        }
        currentWakeLock = wakeLock;
        final PowerManager.WakeLock activeLock = wakeLock;

        killRunnable = new Runnable() {
            @Override
            public void run() {
                killRunnable = null;
                clearPersistedScreenOffStartTime();
                AutoKillHelper.executeScreenOffKill(() -> {
                    releaseWakeLock(activeLock);
                    if (currentWakeLock == activeLock)
                        currentWakeLock = null;
                });
            }
        };
        handler.postDelayed(killRunnable, remainingMillis);
    }

    private void cancelScreenOffCountdown() {
        if (killRunnable != null) {
            handler.removeCallbacks(killRunnable);
            killRunnable = null;
        }
        releaseWakeLock(currentWakeLock);
        currentWakeLock = null;
    }

    private void clearPersistedScreenOffStartTime() {
        App.settings.edit().remove(App.SCREEN_OFF_AUTO_KILL_START_TIME).apply();
    }

    private void runScheduledKillFallbackIfNeeded() {
        AutoKillHelper.executeScheduledKillIfMissedToday();
    }

    private void startGameMonitor() {
        if (gameMonitorRunnable != null) return;
        gameEventsFromMs = System.currentTimeMillis() - 10_000L;
        gameMonitorRunnable = new Runnable() {
            @Override
            public void run() {
                if (!CodeEngine.isGameDetectionEnabled(AutoKillService.this)) {
                    stopGameMonitor();
                    return;
                }
                detectForegroundGame();
                if (gameMonitorRunnable != null) handler.postDelayed(this, 1_200L);
            }
        };
        handler.post(gameMonitorRunnable);
    }

    private void stopGameMonitor() {
        if (gameMonitorRunnable != null) handler.removeCallbacks(gameMonitorRunnable);
        gameMonitorRunnable = null;
        foregroundPackage = "";
        preparedGamePackage = "";
        lastRecognizedGameAtMs = 0L;
    }

    /** Usage Events gives external launches a low-cost foreground signal without polling processes. */
    private void detectForegroundGame() {
        if (!com.codehub.app.codesu.util.CacheCleaner.hasUsageAccess(this)) {
            App.settings.edit().putBoolean(CodeEngine.PREF_GAME_DETECTION, false).apply();
            setForegroundStatus("Modo juego pausado · falta Acceso de uso");
            stopGameMonitor();
            AutoKillHelper.syncServiceState();
            return;
        }

        UsageStatsManager manager = (UsageStatsManager) getSystemService(USAGE_STATS_SERVICE);
        if (manager == null) return;
        long now = System.currentTimeMillis();
        long from = Math.max(0L, gameEventsFromMs - 1_000L);
        try {
            UsageEvents events = manager.queryEvents(from, now);
            UsageEvents.Event event = new UsageEvents.Event();
            while (events != null && events.hasNextEvent()) {
                events.getNextEvent(event);
                String packageName = event.getPackageName();
                if (packageName == null || packageName.isEmpty()) continue;
                int type = event.getEventType();
                if (type == UsageEvents.Event.MOVE_TO_FOREGROUND
                        || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        && type == UsageEvents.Event.ACTIVITY_RESUMED)) {
                    foregroundPackage = packageName;
                } else if (type == UsageEvents.Event.MOVE_TO_BACKGROUND
                        || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        && type == UsageEvents.Event.ACTIVITY_PAUSED)) {
                    if (packageName.equals(foregroundPackage)) foregroundPackage = "";
                }
            }
            gameEventsFromMs = now;
        } catch (RuntimeException error) {
            App.settings.edit().putBoolean(CodeEngine.PREF_GAME_DETECTION, false).apply();
            setForegroundStatus("Modo juego desactivado · Android no permitió leer Acceso de uso");
            stopGameMonitor();
            AutoKillHelper.syncServiceState();
            return;
        }

        if (GameList.isGame(this, foregroundPackage)) {
            lastRecognizedGameAtMs = now;
            if (!foregroundPackage.equals(preparedGamePackage)) {
                preparedGamePackage = foregroundPackage;
                final String game = foregroundPackage;
                setForegroundStatus("Juego detectado · CodeService prepara " + game);
                PowerGuard.killBackgroundApps(getApplicationContext(), game,
                        "detección automática de juego", success -> {
                            if (CodeEngine.isGameDetectionEnabled(AutoKillService.this)) setForegroundStatus(success
                                    ? "Preparación de apps completada · " + game
                                    : "CodeService no confirmó el cierre de apps · " + game);
                        });
            }
        } else if (preparedGamePackage != null && !preparedGamePackage.isEmpty()
                && lastRecognizedGameAtMs > 0L && now - lastRecognizedGameAtMs >= 10_000L) {
            // Ignore brief UsageStats gaps caused by permission dialogs, overlays,
            // and game launch transitions; otherwise we'd re-run the task on return.
            preparedGamePackage = "";
            lastRecognizedGameAtMs = 0L;
            setForegroundStatus("Modo juego activo · esperando un juego reconocido");
        }
    }

    private void setForegroundStatus(String text) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.notify(NOTIF_ID, buildNotification(text));
    }

    private void releaseWakeLock(PowerManager.WakeLock lock) {
        if (lock != null && lock.isHeld()) {
            try {
                lock.release();
            } catch (Exception ignored) {
            }
        }
    }

    private void createNotificationChannel() {
        NotificationChannel notificationChannel = new NotificationChannel(
                CHANNEL_ID,
                "Auto Kill Service",
                NotificationManager.IMPORTANCE_MIN
        );
        notificationChannel.setDescription("Keeps the auto kill service active to detect screen lock events.");
        NotificationManager notificationManager = getSystemService(NotificationManager.class);
        if (notificationManager != null)
            notificationManager.createNotificationChannel(notificationChannel);
    }

    private Notification buildNotification() {
        String status = CodeEngine.isGameDetectionEnabled(this)
                ? "CodeService detecta juegos en primer plano"
                : "CodeSu gestiona las tareas automáticas activadas";
        return buildNotification(status);
    }

    private Notification buildNotification(String status) {
        Intent intent = new Intent(this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);

        PendingIntent pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("CodeSu · automatización activa")
                .setContentText(status)
                .setSmallIcon(R.drawable.ic_codesu_bolt)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        cancelScreenOffCountdown();
        stopGameMonitor();
        super.onDestroy();
        try {
            unregisterReceiver(screenReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        PowerGuard.stop(this);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
