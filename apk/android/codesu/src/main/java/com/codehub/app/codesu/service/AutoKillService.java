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
import com.codehub.app.codesu.util.CodeSuEmbeddedServer;
import com.codehub.app.codesu.util.GameList;
import com.codehub.app.codesu.util.GameSessionManager;
import com.codehub.app.codesu.util.PowerGuard;
import com.codehub.app.codesu.util.ShizukuPlusUtils;

public class AutoKillService extends Service {

    public static final String ACTION_CANCEL_SCREEN_OFF_KILL = "com.codehub.app.codesu.action.CANCEL_SCREEN_OFF_KILL";
    public static final String ACTION_SKIP_SCHEDULED_FALLBACK = "com.codehub.app.codesu.action.SKIP_SCHEDULED_FALLBACK";
    private static final String CHANNEL_ID = "auto_kill_channel_v2";
    private static final int NOTIF_ID = 1001;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable killRunnable;
    private Runnable gameMonitorRunnable;
    private Runnable codeServiceMonitorRunnable;
    private PowerManager.WakeLock currentWakeLock;
    private long gameEventsFromMs;
    private long lastRecognizedGameAtMs;
    private String foregroundPackage = "";
    private String preparedGamePackage = "";
    private boolean codeServiceBindInProgress;
    private boolean serviceDestroyed;
    private final java.util.concurrent.ExecutorService gamePollExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "codesu-game-detect");
                t.setDaemon(true);
                return t;
            });
    private final java.util.concurrent.atomic.AtomicBoolean gamePollInFlight =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private long lastFallbackUsageQueryMs;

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
        boolean screenOffEnabled = App.settings.getBoolean(App.SCREEN_OFF_AUTO_KILL, false);
        boolean scheduledEnabled = App.settings.getBoolean(App.SCHEDULED_AUTO_KILL, false);
        boolean powerGuardEnabled = PowerGuard.isAnyModeEnabled();
        boolean gameDetectionEnabled = CodeEngine.isGameDetectionEnabled(this);
        boolean codeServiceKeepAlive = CodeEngine.isCodeServiceKeepAliveEnabled(this);
        String action = intent != null ? intent.getAction() : null;
        boolean shouldRunService = screenOffEnabled || scheduledEnabled || powerGuardEnabled || gameDetectionEnabled
                || codeServiceKeepAlive;

        // STICKY restart entrega intent == null: si alguna función sigue activa, el
        // servicio debe seguir vivo (CodeService siempre en línea y tareas gaming).
        if (!shouldRunService) {
            cancelScreenOffCountdown();
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }

        try {
            createNotificationChannel();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, buildNotification());
            }
        } catch (RuntimeException e) {
            // Android 12+/14+ can deny FGS start from background/restricted states.
            // Never crash: stop quietly and let the next legitimate start retry.
            android.util.Log.w("AutoKillService", "FGS start denied; stopping service", e);
            cancelScreenOffCountdown();
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }

        if (gameDetectionEnabled) startGameMonitor();
        else stopGameMonitor();
        if (codeServiceKeepAlive) startCodeServiceMonitor();
        else stopCodeServiceMonitor();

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
        gameEventsFromMs = System.currentTimeMillis() - 60_000L;
        lastRecognizedGameAtMs = 0L;
        gameMonitorRunnable = new Runnable() {
            @Override
            public void run() {
                if (serviceDestroyed || !CodeEngine.isGameDetectionEnabled(AutoKillService.this)) {
                    stopGameMonitor();
                    return;
                }
                scheduleForegroundGameDetection();
                if (gameMonitorRunnable != null && !serviceDestroyed)
                    handler.postDelayed(this, 2_000L);
            }
        };
        handler.post(gameMonitorRunnable);
    }

    private void scheduleForegroundGameDetection() {
        if (serviceDestroyed || !gamePollInFlight.compareAndSet(false, true)) return;
        try {
            gamePollExecutor.execute(() -> {
                try {
                    if (!serviceDestroyed) detectForegroundGame();
                } catch (RuntimeException ignored) {
                } finally {
                    gamePollInFlight.set(false);
                }
            });
        } catch (RuntimeException rejected) {
            gamePollInFlight.set(false);
        }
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
            GameSessionManager.endSessionAsync(this, null);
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
            // Respaldo si el juego ya estaba abierto desde hace rato y no emitió eventos recientes.
            if (foregroundPackage.isEmpty() && now - lastFallbackUsageQueryMs >= 10_000L) {
                lastFallbackUsageQueryMs = now;
                java.util.List<android.app.usage.UsageStats> stats = manager.queryUsageStats(
                        UsageStatsManager.INTERVAL_BEST, now - 120_000L, now);
                long best = 0L;
                String candidate = "";
                if (stats != null) {
                    for (android.app.usage.UsageStats st : stats) {
                        if (st == null || st.getPackageName() == null) continue;
                        if (st.getLastTimeUsed() > best) {
                            best = st.getLastTimeUsed();
                            candidate = st.getPackageName();
                        }
                    }
                }
                if (!candidate.isEmpty()) foregroundPackage = candidate;
            }
        } catch (RuntimeException error) {
            App.settings.edit().putBoolean(CodeEngine.PREF_GAME_DETECTION, false).apply();
            GameSessionManager.endSessionAsync(this, null);
            stopGameMonitor();
            AutoKillHelper.syncServiceState();
            return;
        }

        // Todo silencioso: la notificación del servicio nunca cambia al detectar juegos,
        // preparar sesión ni reconectar CodeService.
        if (GameList.isGame(this, foregroundPackage)) {
            lastRecognizedGameAtMs = now;
            if (!foregroundPackage.equals(preparedGamePackage)) {
                preparedGamePackage = foregroundPackage;
            }
            GameSessionManager.onGameStarted(getApplicationContext(), foregroundPackage);
        } else if (lastRecognizedGameAtMs > 0L && now - lastRecognizedGameAtMs >= 12_000L) {
            // Ignore brief UsageStats gaps caused by permission dialogs, overlays,
            // and game launch transitions; GameSessionManager restaura al salir de verdad.
            preparedGamePackage = "";
            lastRecognizedGameAtMs = now;
            GameSessionManager.onGameStopped(getApplicationContext());
        }
    }

    private void startCodeServiceMonitor() {
        if (codeServiceMonitorRunnable != null) return;
        codeServiceMonitorRunnable = new Runnable() {
            @Override public void run() {
                if (serviceDestroyed || !CodeEngine.isCodeServiceKeepAliveEnabled(AutoKillService.this)) {
                    stopCodeServiceMonitor();
                    return;
                }
                if (ShizukuPlusUtils.isCodeServiceConnected()) {
                    handler.postDelayed(this, 15_000L);
                    return;
                }
                if (codeServiceBindInProgress) return;
                codeServiceBindInProgress = true;
                new Thread(() -> {
                    // Re-enlaza AIDL. Revive auto solo por Root guardado (sin WiFi/prompt).
                    // ADB guardado NO se reconecta en bucle background (Android muestra notificacion ADB por intento).
                    // 100% silencioso: sin notificaciones de desconexión ni reconexión.
                    boolean ready = CodeSuEmbeddedServer.isAuthorized();
                    if (!ready && CodeSuEmbeddedServer.isRootAutostartEnabled(getApplicationContext())) {
                        ready = CodeSuEmbeddedServer.ensureStarted(getApplicationContext(), false);
                    }
                    boolean connected = ready && ShizukuPlusUtils.startCodeSuService();
                    handler.post(() -> {
                        codeServiceBindInProgress = false;
                        if (serviceDestroyed || !CodeEngine.isCodeServiceKeepAliveEnabled(AutoKillService.this)) return;
                        if (codeServiceMonitorRunnable != null) handler.postDelayed(this, connected ? 15_000L : 60_000L);
                    });
                }, "codeservice-keepalive-bind").start();
            }
        };
        handler.post(codeServiceMonitorRunnable);
    }

    private void stopCodeServiceMonitor() {
        if (codeServiceMonitorRunnable != null) handler.removeCallbacks(codeServiceMonitorRunnable);
        codeServiceMonitorRunnable = null;
        codeServiceBindInProgress = false;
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
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationChannel notificationChannel = new NotificationChannel(
                CHANNEL_ID,
                "CodeSu · servicio en segundo plano",
                NotificationManager.IMPORTANCE_MIN
        );
        notificationChannel.setDescription("Estado silencioso del servicio de CodeSu necesario para mantener las tareas automáticas activas.");
        notificationChannel.setSound(null, null);
        notificationChannel.enableVibration(false);
        notificationChannel.enableLights(false);
        notificationChannel.setShowBadge(false);
        notificationChannel.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
        NotificationManager notificationManager = getSystemService(NotificationManager.class);
        if (notificationManager != null)
            notificationManager.createNotificationChannel(notificationChannel);
    }

    private Notification buildNotification() {
        return buildNotification("Tareas en segundo plano activas");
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
                .setContentTitle("CodeSu")
                .setContentText(status)
                .setSmallIcon(R.drawable.ic_codesu_bolt)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setLocalOnly(true)
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        serviceDestroyed = true;
        cancelScreenOffCountdown();
        stopGameMonitor();
        try { gamePollExecutor.shutdownNow(); } catch (RuntimeException ignored) { }
        stopCodeServiceMonitor();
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
