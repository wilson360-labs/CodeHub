package com.codehub.app.codesu.util;

import android.app.ActivityManager;
import android.app.NotificationManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

import com.codehub.app.codesu.model.AppInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Motor de sesiones de juego de CodeSu (Modo Auto recomendado y Modo Manual).
 *
 * <p>Solo usa mecanismos oficiales y reversibles: Game Mode oficial de Android
 * ({@code cmd game}), liberación suave de procesos en segundo plano
 * ({@code killBackgroundProcesses}, igual que {@code am kill}; nunca
 * {@code force-stop} ni suspensión de paquetes) y No molestar opcional guardando
 * el filtro original. Nunca toca brillo, DPI, resolución global, governor,
 * frecuencias, FPS override ni mitigación térmica.</p>
 *
 * <p>Todo trabajo con Binder, Room o Disco corre en un único hilo serial propio
 * ({@link #EXEC}); ningún método llamado desde la UI toma locks ni espera Binder.</p>
 */
public final class GameSessionManager {

    public static final String PREFS = "settings";
    public static final String MODE_AUTO = "auto";
    public static final String MODE_MANUAL = "manual";

    public static final String PROFILE_STABLE = "stable";
    public static final String PROFILE_PERF = "perf";
    public static final String PROFILE_BATTERY = "battery";

    private static final String PREF_SESSION_MODE = "gameSessionMode";
    private static final String PREF_MANUAL_PROFILE = "gameManualProfile";
    private static final String PREF_MANUAL_GAME_MODE = "gameManualUseGameMode";
    private static final String PREF_MANUAL_TRIM = "gameManualTrimRam";

    private static final String GS_ACTIVE = "gsActive";
    private static final String GS_ACTIVE_PKG = "gsActivePkg";
    private static final String GS_MODE_CHANGED = "gsModeChanged";
    private static final String GS_ORIG_MODE_PKG = "gsOrigModePkg";
    private static final String GS_ORIG_MODE = "gsOrigMode";
    private static final String GS_DND_APPLIED = "gsDndApplied";
    private static final String GS_ORIG_DND = "gsOrigDnd";
    private static final String GS_SUMMARY = "gsSummary";

    private static final long SUPPORT_OK_TTL_MS = 30L * 60L * 1000L;
    private static final long SUPPORT_FAIL_TTL_MS = 45L * 1000L;
    private static final long AUTO_MAINTENANCE_INTERVAL_MS = 120L * 1000L;
    private static final long WATCHER_INTERVAL_SEC = 15L;

    /** Executor único serial: todas las tareas de sesión se ejecutan en orden aquí. */
    private static final ScheduledExecutorService EXEC =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "codesu-game-engine");
                t.setDaemon(true);
                return t;
            });

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<String, SupportInfo> SUPPORT_CACHE = new ConcurrentHashMap<>();

    // Solo se tocan dentro de EXEC (salvo flags volátiles marcados abajo):
    private static long lastMaintenanceAtMs = 0L;
    private static String lastAutoPreparedPkg = "";
    private static int foregroundMissTicks = 0;
    private static boolean watcherScheduled = false;
    private static int modeRestoreFailures = 0;

    // Visibles desde main thread sin bloqueo (solo control de encolado):
    private static final AtomicLong LAST_AUTO_ENQUEUE_MS = new AtomicLong(0L);
    private static volatile String autoEnqueuedPkg = "";
    private static volatile String manualSuppressedPkg = "";

    private GameSessionManager() {}

    public static final class SessionResult {
        public final boolean ok;
        public final String message;
        SessionResult(boolean ok, String message) { this.ok = ok; this.message = message; }
    }

    private static final class SupportInfo {
        final boolean ok;
        final String current;
        final Set<String> available;
        final String error;
        final long fetchedAt;
        SupportInfo(boolean ok, String current, Set<String> available, String error) {
            this.ok = ok;
            this.current = current;
            this.available = available;
            this.error = error;
            this.fetchedAt = System.currentTimeMillis();
        }
    }

    /** Foto del estado físico actual del teléfono usada para decidir en Modo Auto. */
    public static final class DeviceSnapshot {
        public long totalRamMb;
        public long availRamMb;
        public int cores;
        public int sdk;
        public int thermalStatus = -1; // -1 = desconocido (API < 29 o sin sensor)
        public float thermalHeadroom = -1f;
        public boolean powerSave;
        public int batteryPct = -1;
        public boolean charging;
        public boolean batteryProfileSaver;
        public String autoMode = "standard";
        public String autoModeLabel = "Estándar";
        public final List<String> autoReasons = new ArrayList<>();
    }

    // ───────────────────────── Configuración persistente ─────────────────────────

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String getSessionMode(Context context) {
        return MODE_MANUAL.equals(prefs(context).getString(PREF_SESSION_MODE, MODE_AUTO))
                ? MODE_MANUAL : MODE_AUTO;
    }

    public static void setSessionMode(Context context, String mode) {
        if (context == null) return;
        String clean = MODE_MANUAL.equals(mode) ? MODE_MANUAL : MODE_AUTO;
        Context app = context.getApplicationContext();
        prefs(app).edit().putString(PREF_SESSION_MODE, clean).apply();
        String active = activePackage(app);
        if (!active.isEmpty()) prepareAsync(app, active, null);
    }

    public static String getManualProfile(Context context) {
        String p = prefs(context).getString(PREF_MANUAL_PROFILE, PROFILE_STABLE);
        if (PROFILE_PERF.equals(p) || PROFILE_BATTERY.equals(p) || PROFILE_STABLE.equals(p)) return p;
        return PROFILE_STABLE;
    }

    /** Guarda el perfil manual y fija sus ajustes base (el usuario aún puede tocar los switches). */
    public static void setManualProfile(Context context, String profile) {
        if (context == null) return;
        String clean = PROFILE_PERF.equals(profile) || PROFILE_BATTERY.equals(profile)
                ? profile : PROFILE_STABLE;
        Context app = context.getApplicationContext();
        prefs(app).edit()
                .putString(PREF_MANUAL_PROFILE, clean)
                .putBoolean(PREF_MANUAL_GAME_MODE, true)
                .putBoolean(PREF_MANUAL_TRIM, true)
                .apply();
        String active = activePackage(app);
        if (!active.isEmpty() && MODE_MANUAL.equals(getSessionMode(app)))
            prepareAsync(app, active, null);
    }

    public static boolean isManualGameModeEnabled(Context context) {
        return prefs(context).getBoolean(PREF_MANUAL_GAME_MODE, true);
    }

    public static void setManualGameModeEnabled(Context context, boolean enabled) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        prefs(app).edit().putBoolean(PREF_MANUAL_GAME_MODE, enabled).apply();
        String active = activePackage(app);
        if (!active.isEmpty() && MODE_MANUAL.equals(getSessionMode(app)))
            prepareAsync(app, active, null);
    }

    public static boolean isManualTrimEnabled(Context context) {
        return prefs(context).getBoolean(PREF_MANUAL_TRIM, true);
    }

    public static void setManualTrimEnabled(Context context, boolean enabled) {
        if (context == null) return;
        prefs(context).edit().putBoolean(PREF_MANUAL_TRIM, enabled).apply();
    }

    /** No molestar es opt-in en ambos modos; nunca se enciende sin consentimiento y permiso. */
    public static boolean isDndEnabled(Context context) {
        return CodeEngine.isDndAllowed(context);
    }

    public static void setDndEnabled(Context context, boolean enabled) {
        if (context == null) return;
        final Context app = context.getApplicationContext();
        // Solo guardamos preferencia: GameSessionManager gestiona su propio DND con
        // claves propias sin disparar el applyDnd de CodeEngine.
        prefs(app).edit().putBoolean(CodeEngine.PREF_ALLOW_DND, enabled).apply();
        EXEC.execute(() -> {
            try {
                if (activePackage(app).isEmpty() && !prefs(app).getBoolean(GS_DND_APPLIED, false)) return;
                applyDndForSession(app, enabled);
            } catch (RuntimeException ignored) { }
        });
    }

    public static boolean isActive(Context context) {
        return context != null && prefs(context).getBoolean(GS_ACTIVE, false);
    }

    public static String activePackage(Context context) {
        if (context == null) return "";
        String p = prefs(context).getString(GS_ACTIVE_PKG, "");
        return p == null ? "" : p;
    }

    public static String lastSummary(Context context) {
        if (context == null) return "";
        String s = prefs(context).getString(GS_SUMMARY, "");
        return s == null ? "" : s;
    }

    // ───────────────────────── Análisis del dispositivo ─────────────────────────

    public static DeviceSnapshot analyzeDevice(Context context) {
        DeviceSnapshot snap = new DeviceSnapshot();
        Context app = context.getApplicationContext();
        snap.sdk = Build.VERSION.SDK_INT;
        snap.cores = Runtime.getRuntime().availableProcessors();

        try {
            ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                snap.totalRamMb = mi.totalMem / (1024L * 1024L);
                snap.availRamMb = mi.availMem / (1024L * 1024L);
            }
        } catch (RuntimeException ignored) { }

        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            try { snap.powerSave = pm.isPowerSaveMode(); } catch (RuntimeException ignored) { }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try { snap.thermalStatus = pm.getCurrentThermalStatus(); }
                catch (RuntimeException ignored) { snap.thermalStatus = -1; }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    float headroom = pm.getThermalHeadroom(0);
                    if (headroom > 0f && !Float.isNaN(headroom) && !Float.isInfinite(headroom))
                        snap.thermalHeadroom = headroom;
                } catch (RuntimeException ignored) { }
            }
        }

        try {
            Intent battery = app.registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery != null) {
                int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                if (level >= 0 && scale > 0) snap.batteryPct = Math.round(level * 100f / scale);
                int status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                snap.charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL
                        || battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            }
        } catch (RuntimeException ignored) { }

        String baseProfile = CodeEngine.baseProfile(app);
        snap.batteryProfileSaver = CodeEngine.PROFILE_ULTRA.equals(baseProfile)
                || CodeEngine.PROFILE_SAVER.equals(baseProfile);

        // Decisión Auto con guardas duras: rendimiento nunca pisa seguridad térmica ni batería.
        boolean hot = isHot(snap);
        boolean lowBattery = !snap.charging && snap.batteryPct >= 0 && snap.batteryPct <= 15;
        if (snap.powerSave || snap.batteryProfileSaver || lowBattery) {
            snap.autoMode = "battery";
            snap.autoModeLabel = "Ahorro de batería (Battery)";
            if (snap.powerSave) snap.autoReasons.add("Ahorro de batería del sistema activo");
            if (snap.batteryProfileSaver) snap.autoReasons.add("Tu perfil base de CodeSu es de ahorro");
            if (lowBattery) snap.autoReasons.add("Batería baja (" + snap.batteryPct + "% sin cargador)");
        } else if (hot) {
            snap.autoMode = "standard";
            snap.autoModeLabel = "Estándar térmico (Standard)";
            snap.autoReasons.add("Temperatura elevada: evito Performance para prevenir throttling y caída de FPS");
        } else {
            snap.autoMode = "performance";
            snap.autoModeLabel = "Rendimiento (Performance)";
            snap.autoReasons.add("Sin throttling térmico moderado, sin ahorro de batería y batería suficiente");
        }
        if (snap.thermalStatus == PowerManager.THERMAL_STATUS_LIGHT
                && "performance".equals(snap.autoMode)) {
            snap.autoReasons.add("Throttling térmico leve, dentro del rango normal de Android");
        }
        return snap;
    }

    private static boolean isHot(DeviceSnapshot snap) {
        return snap.thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
                || (snap.thermalHeadroom > 0f && snap.thermalHeadroom < 0.35f);
    }

    public static String thermalLabel(int status) {
        switch (status) {
            case PowerManager.THERMAL_STATUS_NONE: return "Normal (sin throttling)";
            case PowerManager.THERMAL_STATUS_LIGHT: return "Leve (uso normal)";
            case PowerManager.THERMAL_STATUS_MODERATE: return "Moderado (riesgo de bajada de FPS)";
            case PowerManager.THERMAL_STATUS_SEVERE: return "Alto (throttling severo)";
            case PowerManager.THERMAL_STATUS_CRITICAL:
            case PowerManager.THERMAL_STATUS_EMERGENCY:
            case PowerManager.THERMAL_STATUS_SHUTDOWN:
                return "Crítico";
            default: return "Sin dato de sensor (API < 29 o no expuesto)";
        }
    }

    public static String buildRecommendationText(Context context) {
        return buildRecommendationText(context, null);
    }

    public static String buildRecommendationText(Context context, String selectedGamePkg) {
        if (context == null) return "Sin contexto del dispositivo.";
        Context app = context.getApplicationContext();
        StringBuilder sb = new StringBuilder();
        DeviceSnapshot snap = analyzeDevice(app);
        sb.append("Análisis del dispositivo:\n");
        sb.append("• RAM: ").append(snap.availRamMb).append(" MB libres de ")
                .append(snap.totalRamMb).append(" MB · ").append(snap.cores)
                .append(" núcleos · Android API ").append(snap.sdk).append('\n');
        sb.append("• Térmica: ").append(thermalLabel(snap.thermalStatus));
        if (snap.thermalHeadroom > 0f) {
            sb.append(String.format(Locale.ROOT, " (margen %.0f%%)", snap.thermalHeadroom * 100f));
        }
        sb.append('\n');
        sb.append("• Batería: ").append(snap.batteryPct >= 0 ? snap.batteryPct + "%" : "N/D")
                .append(snap.charging ? " (cargando)" : " (sin cargador)")
                .append(snap.powerSave ? " · Ahorro del sistema activo" : "").append("\n\n");

        boolean manual = MODE_MANUAL.equals(getSessionMode(app));
        if (!manual) {
            sb.append("Modo Automático (recomendado) elegiría: ")
                    .append(snap.autoModeLabel).append('\n');
            for (String r : snap.autoReasons) sb.append("• ").append(r).append('\n');
            sb.append("• Aplica Game Mode solo si Android lo ofrece para ese juego y libera RAM suave una vez al entrar.\n");
        } else {
            String profile = getManualProfile(app);
            String label = PROFILE_PERF.equals(profile) ? "Rendimiento"
                    : PROFILE_BATTERY.equals(profile) ? "Ahorro en juego" : "Equilibrado (estable)";
            sb.append("Modo Manual · perfil ").append(label).append(":\n");
            sb.append("• Game Mode oficial: ")
                    .append(isManualGameModeEnabled(app)
                            ? desiredManualModeLabel(profile, snap) : "desactivado por ti").append('\n');
            sb.append("• Liberar RAM al entrar: ")
                    .append(isManualTrimEnabled(app) ? "sí (cierre suave, sin force-stop)" : "no").append('\n');
            if (PROFILE_PERF.equals(profile) && isHot(snap))
                sb.append("• Guarda térmica activa ahora: Performance bajará a Standard para no perjudicar FPS.\n");
        }
        sb.append("• No molestar: ").append(isDndEnabled(app)
                ? (CodeEngine.hasDndAccess(app) ? "sí (con permiso)" : "pendiente permiso de acceso") : "no").append('\n');
        sb.append("• Al salir del juego se restauran el modo original y el filtro de notificaciones.");

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            sb.append("\n• Android < 12: Game Mode oficial no existe en este sistema; Auto usa liberación suave de RAM y guardas térmicas.");
        } else if (selectedGamePkg != null && GameList.validPackage(selectedGamePkg)) {
            SupportInfo support = SUPPORT_CACHE.get(selectedGamePkg);
            if (support != null && support.ok) {
                sb.append("\n• Juego seleccionado: Game Mode actual ")
                        .append(support.current.isEmpty() ? "estándar" : support.current)
                        .append(" · modos disponibles: ")
                        .append(join(new ArrayList<>(support.available), ", "));
            } else if (support != null && !support.ok) {
                sb.append("\n• Juego seleccionado: Android no expone Game Mode oficial para él; se aplicará liberación suave de RAM y seguirá protegido.");
            }
        }
        return sb.toString();
    }

    private static String desiredManualModeLabel(String profile, DeviceSnapshot snap) {
        String target = desiredManualMode(profile);
        if ("performance".equals(target) && isHot(snap))
            return "Rendimiento → bajará a Estándar por temperatura";
        if ("performance".equals(target)) return "Rendimiento (Performance)";
        if ("battery".equals(target)) return "Ahorro (Battery)";
        return "Estándar (Standard)";
    }

    private static String desiredManualMode(String profile) {
        if (PROFILE_PERF.equals(profile)) return "performance";
        if (PROFILE_BATTERY.equals(profile)) return "battery";
        return "standard";
    }

    public static String profileLabel(String profile) {
        if (PROFILE_PERF.equals(profile)) return "Rendimiento (Performance)";
        if (PROFILE_BATTERY.equals(profile)) return "Ahorro en juego (Battery)";
        return "Equilibrado (Standard, estable)";
    }

    public static List<String> manualProfiles() {
        return Arrays.asList(PROFILE_STABLE, PROFILE_PERF, PROFILE_BATTERY);
    }

    // ───────────────────────── API pública no bloqueante (serial en EXEC) ─────────────────────────

    private static void postResult(Consumer<SessionResult> done, SessionResult result) {
        if (done == null) return;
        MAIN.post(() -> done.accept(result));
    }

    /** Preparación explícita del usuario (slider o botón abrir). No exige el toggle de detección. */
    public static void prepareAsync(Context context, String gamePackage, Consumer<SessionResult> done) {
        if (context == null || !GameList.validPackage(gamePackage)) {
            postResult(done, new SessionResult(false, "Paquete de juego no válido."));
            return;
        }
        final Context app = context.getApplicationContext();
        final String pkg = gamePackage.trim();
        if (manualSuppressedPkg.equals(pkg)) manualSuppressedPkg = "";
        LAST_AUTO_ENQUEUE_MS.set(System.currentTimeMillis());
        autoEnqueuedPkg = pkg;
        EXEC.execute(() -> {
            SessionResult result;
            try {
                // Trigger explícito: permite liberar RAM al entrar/preparar, pero nunca
                // libera RAM de nuevo si ya estábamos en sesión para este mismo juego.
                boolean alreadyActive = prefs(app).getBoolean(GS_ACTIVE, false)
                        && pkg.equals(prefs(app).getString(GS_ACTIVE_PKG, ""));
                result = prepareInternal(app, pkg, !alreadyActive);
            } catch (RuntimeException e) {
                result = new SessionResult(false, "No se pudo preparar la sesión: "
                        + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
            postResult(done, result);
        });
    }

    /** Llamado desde el monitor de juegos (hilo UI): nunca bloquea; solo programa trabajo si toca. */
    public static void onGameStarted(Context context, String gamePackage) {
        if (context == null || gamePackage == null || gamePackage.isEmpty()) return;
        final String pkg = gamePackage.trim();
        if (!GameList.validPackage(pkg)) return;
        if (manualSuppressedPkg.equals(pkg)) return;
        final Context app = context.getApplicationContext();
        if (!CodeEngine.isGameDetectionEnabled(app)) return;

        long now = System.currentTimeMillis();
        boolean sameQueued = pkg.equals(autoEnqueuedPkg);
        if (sameQueued && now - LAST_AUTO_ENQUEUE_MS.get() < AUTO_MAINTENANCE_INTERVAL_MS) return;
        LAST_AUTO_ENQUEUE_MS.set(now);
        autoEnqueuedPkg = pkg;

        EXEC.execute(() -> {
            try {
                if (!CodeEngine.isGameDetectionEnabled(app)) return;
                if (manualSuppressedPkg.equals(pkg)) return;
                boolean alreadyActive = prefs(app).getBoolean(GS_ACTIVE, false)
                        && pkg.equals(prefs(app).getString(GS_ACTIVE_PKG, ""));
                long sinceMaint = now - lastMaintenanceAtMs;
                // Mantenimiento liviano como máximo cada 2 min (solo revisión térmica/Game Mode,
                // NUNCA volver a cerrar apps en mitad de una partida).
                if (alreadyActive && pkg.equals(lastAutoPreparedPkg)
                        && sinceMaint < AUTO_MAINTENANCE_INTERVAL_MS) return;
                prepareInternal(app, pkg, !alreadyActive);
                lastMaintenanceAtMs = System.currentTimeMillis();
                lastAutoPreparedPkg = pkg;
            } catch (RuntimeException ignored) { }
        });
    }

    /** Salida del juego en primer plano (tras margen de tolerancia del monitor). */
    public static void onGameStopped(Context context) {
        manualSuppressedPkg = "";
        LAST_AUTO_ENQUEUE_MS.set(0L);
        autoEnqueuedPkg = "";
        endSessionAsync(context, null);
    }

    /** Botón «Terminar sesión y restaurar ajustes»: además inhibe re-aplicación automática hasta salir del juego. */
    public static void endSessionManualAsync(Context context, Consumer<String> done) {
        endSessionAsyncInternal(context, true, done);
    }

    public static void endSessionAsync(Context context, Consumer<String> done) {
        endSessionAsyncInternal(context, false, done);
    }

    private static void endSessionAsyncInternal(Context context, boolean suppressAuto, Consumer<String> done) {
        if (context == null) {
            if (done != null) MAIN.post(() -> done.accept(""));
            return;
        }
        final Context app = context.getApplicationContext();
        if (suppressAuto) {
            String active = activePackage(app);
            if (!active.isEmpty()) manualSuppressedPkg = active;
        }
        LAST_AUTO_ENQUEUE_MS.set(0L);
        autoEnqueuedPkg = "";
        EXEC.execute(() -> {
            String summary;
            try {
                if (!hasPendingWork(prefs(app))) summary = "";
                else summary = endSessionInternal(app);
            } catch (RuntimeException e) {
                summary = "Error restaurando sesión: "
                        + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
            if (done != null) {
                final String msg = summary;
                MAIN.post(() -> done.accept(msg));
            }
        });
    }

    // ───────────────────────── Lógica interna (SOLO en hilo EXEC) ─────────────────────────

    private static SessionResult prepareInternal(Context app, String pkg, boolean allowRamTrim) {
        lastAppContext = app.getApplicationContext();
        SharedPreferences prefs = prefs(app);
        boolean sessionAlreadyActive = prefs.getBoolean(GS_ACTIVE, false);
        boolean samePkg = sessionAlreadyActive && pkg.equals(prefs.getString(GS_ACTIVE_PKG, ""));

        // Cambio a otro juego distinto: restaurar primero lo del juego anterior.
        if (sessionAlreadyActive && !samePkg) {
            endSessionInternal(app);
            prefs = prefs(app);
        }

        String mode = getSessionMode(app);
        DeviceSnapshot snap = analyzeDevice(app);
        List<String> notes = new ArrayList<>();
        boolean anyFailed = false;

        // 1) No molestar (local, no necesita CodeService).
        if (isDndEnabled(app)) {
            if (!CodeEngine.hasDndAccess(app)) {
                notes.add("No molestar pendiente: falta conceder «Acceso a No molestar» en Ajustes");
            } else {
                applyDndForSession(app, true);
                notes.add("No molestar activo (se restaurará al salir)");
            }
        } else {
            applyDndForSession(app, false);
        }

        // 2) Ajustes que usan CodeService AIDL (modo juego oficial y liberación suave RAM).
        boolean useGameMode;
        String wantedMode = null;
        if (MODE_AUTO.equals(mode)) {
            useGameMode = true;
            wantedMode = snap.autoMode;
        } else {
            useGameMode = isManualGameModeEnabled(app);
            wantedMode = desiredManualMode(getManualProfile(app));
        }

        boolean serviceReady = ShizukuPlusUtils.isCodeServiceConnected()
                || CodeSuEmbeddedServer.isAuthorized();
        boolean modeApplied = false;
        String appliedModeLabel = "";

        if (useGameMode) {
            if (!serviceReady) {
                anyFailed = true;
                notes.add("Game Mode omitido: inicia y autoriza CodeService");
            } else {
                SupportInfo support = queryGameSupport(pkg);
                if (!support.ok) {
                    notes.add(Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                            ? "Game Mode oficial requiere Android 12+; se mantiene perfil del sistema"
                            : "Game Mode oficial no disponible para este juego");
                } else {
                    String chosen = pickSafeMode(app, wantedMode, support.available);
                    if (chosen == null) {
                        notes.add("Modo deseado no disponible para este juego; sin cambios");
                    } else if (chosen.equals(support.current) && !prefs.getBoolean(GS_MODE_CHANGED, false)) {
                        modeApplied = true;
                        appliedModeLabel = gameModeLabel(chosen);
                        notes.add("Game Mode ya estaba en " + appliedModeLabel);
                    } else {
                        // Capturar original SOLO si aún no lo tenemos guardado para este paquete.
                        boolean alreadyCaptured = prefs.getBoolean(GS_MODE_CHANGED, false)
                                && pkg.equals(prefs.getString(GS_ORIG_MODE_PKG, ""));
                        if (!alreadyCaptured) {
                            prefs.edit()
                                    .putBoolean(GS_MODE_CHANGED, true)
                                    .putString(GS_ORIG_MODE_PKG, pkg)
                                    .putString(GS_ORIG_MODE, normalizeRestoreMode(support.current))
                                    .apply();
                        }
                        String err = ShizukuPlusUtils.setGameMode(pkg, chosen);
                        if (err.isEmpty()) {
                            modeApplied = true;
                            modeRestoreFailures = 0;
                            appliedModeLabel = gameModeLabel(chosen);
                            notes.add("Game Mode: " + appliedModeLabel);
                        } else {
                            if (!alreadyCaptured && chosen.equals(support.current)) {
                                clearModeSaved(prefs);
                            }
                            notes.add("Game Mode no aplicado: " + shortError(err));
                        }
                    }
                }
            }
        } else if (prefs.getBoolean(GS_MODE_CHANGED, false)) {
            restoreSavedGameMode(prefs);
        }

        boolean trimDone = false;
        boolean trimWanted = MODE_AUTO.equals(mode) || isManualTrimEnabled(app);
        if (trimWanted) {
            if (!serviceReady) {
                notes.add(allowRamTrim ? "Liberar RAM omitido: inicia CodeService" : "Liberar RAM omitido (sin CodeService)");
            } else if (allowRamTrim) {
                int trimmed = softTrimBackground(app, pkg);
                trimDone = trimmed >= 0;
                if (trimmed > 0) notes.add("RAM: liberación suave aplicada a " + trimmed + " apps de fondo");
                else if (trimmed == 0) notes.add("RAM: sin apps de fondo elegibles que cerrar");
            } else {
                notes.add("RAM ya preparada al entrar (sin nuevos cierres en partida)");
            }
        }

        String modeSummary = modeApplied ? "Game Mode " + appliedModeLabel.toLowerCase(Locale.ROOT)
                : useGameMode ? "sin cambio de Game Mode" : "Game Mode sin tocar";
        String prefix = MODE_AUTO.equals(mode) ? "Auto (recomendado)" : "Manual · "
                + profileLabel(getManualProfile(app));
        String summary = "Sesión preparada [" + prefix + "] · " + modeSummary
                + (notes.isEmpty() ? "." : ": " + join(notes, "; ") + ".");

        foregroundMissTicks = 0;
        prefs.edit()
                .putBoolean(GS_ACTIVE, true)
                .putString(GS_ACTIVE_PKG, pkg)
                .putString(GS_SUMMARY, summary)
                .apply();
        scheduleWatcher(app);

        boolean essentialOk = modeApplied || trimDone || (isDndEnabled(app) && CodeEngine.hasDndAccess(app))
                || (!useGameMode && !trimWanted);
        return new SessionResult(!anyFailed || essentialOk, summary);
    }

    private static String pickSafeMode(Context app, String wanted, Set<String> available) {
        if (wanted == null) return null;
        String target = wanted;
        // Guarda térmica absoluta en cualquier modo (incluido Manual Performance):
        // nunca forzar performance con throttling moderado o superior.
        if ("performance".equals(target) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
                if (pm != null && pm.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_MODERATE)
                    target = "standard";
            } catch (RuntimeException ignored) { }
        }
        if (available.contains(target)) return target;
        // AOSP `runSetGameMode` siempre permite `standard` aunque no aparezca en la lista.
        return "standard";
    }

    private static String normalizeRestoreMode(String current) {
        if ("custom".equals(current) && Build.VERSION.SDK_INT >= 34) return "custom";
        if ("standard".equals(current) || "performance".equals(current)
                || "battery".equals(current)) return current;
        // `cmd game` no acepta «unsupported» al escribir; el default de AOSP es standard.
        return "standard";
    }

    private static String gameModeLabel(String mode) {
        if ("performance".equals(mode)) return "Rendimiento";
        if ("battery".equals(mode)) return "Ahorro (Battery)";
        if ("custom".equals(mode)) return "Personalizado";
        return "Estándar";
    }

    private static SupportInfo queryGameSupport(String pkg) {
        SupportInfo cached = SUPPORT_CACHE.get(pkg);
        if (cached != null) {
            long ttl = cached.ok ? SUPPORT_OK_TTL_MS : SUPPORT_FAIL_TTL_MS;
            if (System.currentTimeMillis() - cached.fetchedAt < ttl) return cached;
        }
        JSONObject json = ShizukuPlusUtils.getGameModes(pkg);
        SupportInfo info;
        if (json != null && json.optBoolean("ok", false)) {
            String current = json.optString("current", "standard");
            Set<String> avail = new HashSet<>();
            JSONArray arr = json.optJSONArray("available");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String v = arr.optString(i, "");
                    if (!v.isEmpty()) avail.add(v);
                }
            }
            info = new SupportInfo(true, current, avail, "");
        } else {
            String err = json == null ? "" : json.optString("error", "");
            info = new SupportInfo(false, "", new HashSet<String>(), err == null ? "" : err);
        }
        SUPPORT_CACHE.put(pkg, info);
        return info;
    }

    private static int softTrimBackground(Context app, String keepPkg) {
        try {
            List<AppInfo> candidates = AppListHelper.getFilteredAppsList(app, true);
            List<String> packages = new ArrayList<>();
            for (AppInfo info : candidates) {
                if (info == null || info.getPkgName() == null) continue;
                String p = info.getPkgName();
                if (p.equals(keepPkg) || GameList.isGame(app, p)) continue;
                if (p.startsWith("com.android.") || p.startsWith("com.google.android.")) continue;
                packages.add(p);
                if (packages.size() >= 40) break;
            }
            if (packages.isEmpty()) return 0;
            return ShizukuPlusUtils.trimGameMemory(packages);
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static void applyDndForSession(Context app, boolean wanted) {
        SharedPreferences prefs = prefs(app);
        NotificationManager manager = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        boolean applied = prefs.getBoolean(GS_DND_APPLIED, false);
        try {
            if (wanted) {
                if (!CodeEngine.hasDndAccess(app)) return;
                if (!applied) {
                    int original = manager.getCurrentInterruptionFilter();
                    prefs.edit().putInt(GS_ORIG_DND, original).putBoolean(GS_DND_APPLIED, true).apply();
                }
                manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS);
            } else if (applied) {
                restoreDnd(prefs, manager);
            }
        } catch (RuntimeException ignored) { }
    }

    private static void restoreDnd(SharedPreferences prefs, NotificationManager manager) {
        try {
            int original = prefs.getInt(GS_ORIG_DND, NotificationManager.INTERRUPTION_FILTER_ALL);
            if (original < 0 || original > 4) original = NotificationManager.INTERRUPTION_FILTER_ALL;
            manager.setInterruptionFilter(original);
        } catch (RuntimeException ignored) { }
        prefs.edit().putBoolean(GS_DND_APPLIED, false).remove(GS_ORIG_DND).apply();
    }

    /** Restaura el modo original. Solo olvida el pendiente si CodeService confirmó o rechazó de forma permanente. */
    private static boolean restoreSavedGameMode(SharedPreferences prefs) {
        String origPkg = prefs.getString(GS_ORIG_MODE_PKG, "");
        String origMode = normalizeRestoreMode(prefs.getString(GS_ORIG_MODE, "standard"));
        if (origPkg == null || !GameList.validPackage(origPkg)) {
            clearModeSaved(prefs);
            return true;
        }
        String err = ShizukuPlusUtils.setGameMode(origPkg, origMode);
        if (err.isEmpty()) {
            clearModeSaved(prefs);
            modeRestoreFailures = 0;
            return true;
        }
        // Si CodeService está conectado y aun así rechaza (p. ej. juego desinstalado),
        // reintentar 5 veces como máximo y soltar bandera para no quedar en bucle eterno.
        if (ShizukuPlusUtils.isCodeServiceConnected()) {
            modeRestoreFailures++;
            if (modeRestoreFailures >= 5) {
                clearModeSaved(prefs);
                modeRestoreFailures = 0;
                return true;
            }
        }
        return false;
    }

    private static void clearModeSaved(SharedPreferences prefs) {
        prefs.edit().putBoolean(GS_MODE_CHANGED, false)
                .remove(GS_ORIG_MODE_PKG).remove(GS_ORIG_MODE).apply();
    }

    private static boolean hasPendingWork(SharedPreferences prefs) {
        return prefs.getBoolean(GS_ACTIVE, false)
                || prefs.getBoolean(GS_MODE_CHANGED, false)
                || prefs.getBoolean(GS_DND_APPLIED, false);
    }

    private static String endSessionInternal(Context app) {
        lastAppContext = app.getApplicationContext();
        SharedPreferences prefs = prefs(app);
        boolean hadPending = hasPendingWork(prefs);
        if (!hadPending) return "";

        prefs.edit().putBoolean(GS_ACTIVE, false).putString(GS_ACTIVE_PKG, "").apply();
        if (prefs.getBoolean(GS_MODE_CHANGED, false)) restoreSavedGameMode(prefs);
        if (prefs.getBoolean(GS_DND_APPLIED, false)) {
            NotificationManager manager = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) restoreDnd(prefs, manager);
        }
        boolean pending = hasPendingWork(prefs);
        String summary = pending
                ? "Sesión terminada. Queda pendiente restaurar Game Mode (CodeService desconectado); se reintentará solo al volver."
                : "Sesión de juego finalizada: Game Mode y No molestar restaurados.";
        prefs.edit().putString(GS_SUMMARY, summary).apply();
        scheduleWatcher(app);
        return summary;
    }

    // ───────────────────────── Watcher serial en EXEC (sin bloquear main) ─────────────────────────

    private static Context lastAppContext;

    private static void scheduleWatcher(Context app) {
        if (app == null) return;
        lastAppContext = app.getApplicationContext();
        if (watcherScheduled || !hasPendingWork(prefs(lastAppContext))) return;
        watcherScheduled = true;
        EXEC.schedule(() -> {
            Context ctx = lastAppContext;
            boolean again = false;
            try {
                if (ctx != null) {
                    watcherTick(ctx);
                    again = hasPendingWork(prefs(ctx));
                }
            } catch (RuntimeException ignored) {
                try { again = ctx != null && hasPendingWork(prefs(ctx)); } catch (RuntimeException e) { again = false; }
            }
            watcherScheduled = false;
            if (again && ctx != null) scheduleWatcher(ctx);
        }, WATCHER_INTERVAL_SEC, TimeUnit.SECONDS);
    }

    private static void watcherTick(Context app) {
        SharedPreferences prefs = prefs(app);
        boolean active = prefs.getBoolean(GS_ACTIVE, false);

        if (prefs.getBoolean(GS_DND_APPLIED, false)
                && (!active || !isDndEnabled(app))) {
            NotificationManager manager = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) restoreDnd(prefs, manager);
        }

        if (active) {
            String pkg = prefs.getString(GS_ACTIVE_PKG, "");
            // Si el usuario encendió detección automática y el juego sigue delante,
            // re-aplicar configuración si cambió ajuste manual en caliente.
            if (pkg != null && !pkg.isEmpty() && !isPackageInForeground(app, pkg)) {
                foregroundMissTicks++;
                // 3 lecturas seguidas fuera del juego (~45 s) evitan cortes falsos por diálogos/overlay.
                if (foregroundMissTicks >= 3) {
                    lastAutoPreparedPkg = "";
                    manualSuppressedPkg = "";
                    endSessionInternal(app);
                    return;
                }
            } else {
                foregroundMissTicks = 0;
            }
        }

        if (!prefs.getBoolean(GS_ACTIVE, false)
                && prefs.getBoolean(GS_MODE_CHANGED, false)) {
            restoreSavedGameMode(prefs);
        }
    }

    /** true si el paquete sigue en primer plano o no hay permiso para saberlo (seguro: no corta). */
    private static boolean isPackageInForeground(Context app, String pkg) {
        try {
            if (!CacheCleaner.hasUsageAccess(app)) return true;
            UsageStatsManager usm = (UsageStatsManager) app.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return true;
            long now = System.currentTimeMillis();
            UsageEvents events = usm.queryEvents(Math.max(0L, now - 30L * 60L * 1000L), now);
            UsageEvents.Event ev = new UsageEvents.Event();
            String lastFg = null;
            boolean anyEvent = false;
            while (events != null && events.hasNextEvent()) {
                anyEvent = true;
                events.getNextEvent(ev);
                String p = ev.getPackageName();
                if (p == null || isTransientOverlay(p)) continue;
                int t = ev.getEventType();
                if (t == UsageEvents.Event.MOVE_TO_FOREGROUND
                        || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        && t == UsageEvents.Event.ACTIVITY_RESUMED)) {
                    lastFg = p;
                } else if (t == UsageEvents.Event.MOVE_TO_BACKGROUND) {
                    if (p.equals(lastFg)) lastFg = "";
                }
            }
            if (pkg.equals(lastFg)) return true;
            // Respaldo por lastTimeUsed cuando la ventana no tuvo eventos recientes de cambio.
            if (lastFg == null || !anyEvent) {
                List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY,
                        now - 5L * 60L * 1000L, now);
                long bestTime = 0L;
                String bestPkg = null;
                if (stats != null) {
                    for (UsageStats st : stats) {
                        if (st == null || st.getPackageName() == null) continue;
                        if (isTransientOverlay(st.getPackageName())) continue;
                        if (st.getLastTimeUsed() > bestTime) {
                            bestTime = st.getLastTimeUsed();
                            bestPkg = st.getPackageName();
                        }
                    }
                }
                if (pkg.equals(bestPkg)) return true;
            }
            return false;
        } catch (RuntimeException e) {
            return true; // ante duda, no restaurar en mitad de una partida
        }
    }

    private static boolean isTransientOverlay(String pkg) {
        if (pkg == null) return true;
        return pkg.contains("permissioncontroller")
                || pkg.contains("packageinstaller");
    }

    private static String shortError(String err) {
        if (err == null) return "";
        String clean = err.replace('\n', ' ').trim();
        return clean.length() > 90 ? clean.substring(0, 90) + "…" : clean;
    }

    private static String join(List<String> items, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(items.get(i));
        }
        return sb.toString();
    }
}
