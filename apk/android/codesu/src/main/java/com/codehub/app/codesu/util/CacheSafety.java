package com.codehub.app.codesu.util;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;

import androidx.annotation.Keep;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Reglas de seguridad del limpiador de caché de CodeSu.
 *
 * Reglas duras:
 *  - omite paquetes críticos de framework/OEM/IMS, pero permite otras apps de sistema;
 *  - nunca borrar datos, cuentas, sesiones ni code_cache: solo la caché de la app;
 *  - cada tanda tiene límites de apps, bytes, duración y pausas entre operaciones;
 *  - con el equipo caliente o la batería baja, la tarea se detiene antes de tocar el sistema.
 *
 * La app de referencia "Cache Cleaner" invoca IPackageManager directamente
 * mediante Shizuku. Este archivo añade límites de seguridad y verificación.
 */
@Keep
public final class CacheSafety {

    /** Recorte global: nunca por debajo de 64 MB ni por encima de 1 GB. */
    public static final long MIN_TRIM_BYTES = 64L * 1024L * 1024L;
    public static final long MAX_TRIM_BYTES = 1024L * 1024L * 1024L;
    public static final long DEFAULT_TRIM_BYTES = 256L * 1024L * 1024L;

    /** Tope de una tanda de limpieza por app. */
    public static final int MAX_APPS_PER_RUN = 25;
    public static final long MAX_BYTES_PER_RUN = 512L * 1024L * 1024L;
    /** Permite verificar hasta 25 solicitudes asíncronas sin cortar la tanda. */
    public static final long MAX_RUN_MS = 15L * 60L * 1000L;
    public static final long MIN_PAUSE_MS = 400L;
    public static final long MAX_PAUSE_MS = 1200L;

    /** Paquetes que nunca se limpian: framework, OEM, IMS y motor de permisos. */
    private static final Set<String> CRITICAL_PACKAGES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "android",
            "com.codehub.app",
            "moe.shizuku.privileged.api",
            "com.topjohnwu.magisk",
            "eu.chainfire.supersu",
            "com.koushikdutta.superbackup",
            "com.android.systemui",
            "com.android.settings",
            "com.android.shell",
            "com.android.phone",
            "com.android.packageinstaller",
            "com.android.permissioncontroller",
            "com.android.bluetooth",
            "com.android.nfc",
            "com.android.se",
            "com.android.se.secure",
            "com.android.keychain",
            "com.android.location.fused",
            "com.android.location.provider",
            "com.android.printspooler",
            "com.android.externalstorage",
            "com.android.vending",
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.google.android.ims",
            "com.google.android.vending",
            "com.google.android.dialer",
            "com.google.android.apps.messaging",
            "com.google.android.webview",
            "com.google.android.trichromelibrary",
            "com.google.android.apps.nexuslauncher",
            "com.google.android.setupwizard",
            "com.google.android.packageinstaller",
            "com.google.android.inputmethod.latin",
            "com.samsung.android.dialer",
            "com.samsung.android.messaging",
            "com.samsung.android.honeyboard",
            "com.miui.home",
            "com.oppo.launcher",
            "com.huawei.android.launcher",
            "com.motorola.launcher3",
            "com.vivo.launcher",
            "com.bbk.launcher2",
            "com.asus.launcher",
            "com.zui.launcher",
            "com.android.contacts",
            "com.android.mms",
            "com.google.android.speechservices",
            "com.google.android.tts",
            "org.chromium.webview_shell"
    )));

    /** Familias críticas concretas; no bloquear el prefijo completo `com.android.` ni OEM. */
    private static final String[] CRITICAL_PREFIXES = {
            "com.android.providers.",
            "com.google.android.providers.",
            "com.google.android.inputmethod.",
            "com.google.android.ims.",
            "com.google.android.webview",
            "com.android.webview",
            "com.google.android.trichromelibrary",
            "org.chromium.webview_shell"
    };

    private CacheSafety() {}

    /** true cuando el paquete no debe limpiarse bajo ninguna circunstancia. */
    public static boolean isCritical(String packageName) {
        if (packageName == null) return true;
        String pkg = packageName.trim();
        if (pkg.isEmpty()) return true;
        if (CRITICAL_PACKAGES.contains(pkg)) return true;
        for (String prefix : CRITICAL_PREFIXES) {
            if (pkg.startsWith(prefix)) return true;
        }
        return false;
    }

    /** Acota el recorte global para que nunca se pida una purga desbocada. */
    public static long clampTrimBytes(long bytes) {
        if (bytes <= 0L) return DEFAULT_TRIM_BYTES;
        if (bytes < MIN_TRIM_BYTES) return MIN_TRIM_BYTES;
        if (bytes > MAX_TRIM_BYTES) return MAX_TRIM_BYTES;
        return bytes;
    }

    /** Pausa proporcional al tamaño: las apps grandes necesitan más margen para el sistema. */
    public static long pauseFor(long cacheBytes) {
        long pause = MIN_PAUSE_MS + (Math.max(0L, cacheBytes) / (32L * 1024L * 1024L)) * 200L;
        return Math.min(MAX_PAUSE_MS, pause);
    }

    /**
     * Motivo para detener la tarea, o null si el equipo está en condiciones normales.
     * Calor extremo o batería muy baja: seguir limpiando arriesga el reinicio del móvil.
     */
    public static String blockingReason(Context context) {
        if (context == null) return null;
        try {
            PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (power == null) return null;
            int battery = batteryPercent(context);
            boolean saving = power.isPowerSaveMode();
            if (battery > 0 && battery < 15 && !saving) {
                return "Batería al " + battery + "%. Conecta el cargador antes de limpiar la caché.";
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                int thermal = power.getCurrentThermalStatus();
                if (thermal >= PowerManager.THERMAL_STATUS_SEVERE) {
                    return "El equipo está demasiado caliente. Espera a que se enfríe antes de limpiar.";
                }
            }
        } catch (RuntimeException ignored) {
            // Sin lectura de energía o temperatura: seguir con los límites normales.
        }
        return null;
    }

    /**
     * Porcentaje de batería (0-100) o -1 si no se puede leer.
     * `PowerManager.getBatteryPercent()` no es API pública: el nivel real se
     * obtiene del broadcast pegajoso ACTION_BATTERY_CHANGED.
     */
    private static int batteryPercent(Context context) {
        try {
            Intent status = context.registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (status == null) return -1;
            int level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if (level < 0 || scale <= 0) return -1;
            return Math.round(level * 100f / scale);
        } catch (RuntimeException ignored) {
            return -1;
        }
    }
}
