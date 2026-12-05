package com.codehub.app.codesu.util;

import android.os.Build;
import android.util.Log;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Acceso a APIs ocultas de Android (IPackageManager) para CodeService.
 *
 * Sin la exención, ART filtra de getMethods() los métodos ocultos del proxy
 * IPackageManager y la limpieza fallaba con
 * "deleteApplicationCacheFilesAsUser no está disponible".
 */
public final class HiddenApiHelper {

    private static final String TAG = "CodeSuHiddenApi";
    private static volatile boolean exempted = false;

    private HiddenApiHelper() { }

    /** Idempotente y seguro de llamar desde cualquier hilo. */
    public static synchronized void ensureExemptions() {
        if (exempted) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            exempted = true;
            return;
        }
        try {
            exempted = HiddenApiBypass.addHiddenApiExemptions("L");
        } catch (Throwable error) {
            Log.w(TAG, "No se pudo aplicar la exención de APIs ocultas", error);
        }
    }

    /**
     * Todos los métodos con ese nombre: primero los públicos del objeto y, si no
     * aparece ninguno, los declarados por su clase y por sus interfaces (IPackageManager).
     */
    public static List<Method> findMethods(Object target, String name) {
        ensureExemptions();
        List<Method> found = new ArrayList<>();
        if (target == null) return found;
        try {
            for (Method m : target.getClass().getMethods())
                if (name.equals(m.getName())) found.add(m);
        } catch (Throwable ignored) { }
        if (!found.isEmpty()) return found;
        Class<?> type = target.getClass();
        while (type != null && found.isEmpty()) {
            collectDeclared(type, name, found);
            for (Class<?> iface : type.getInterfaces()) collectDeclared(iface, name, found);
            type = type.getSuperclass();
        }
        return found;
    }

    private static void collectDeclared(Class<?> type, String name, List<Method> out) {
        try {
            for (Method m : type.getDeclaredMethods())
                if (name.equals(m.getName())) out.add(m);
        } catch (Throwable ignored) { }
    }
}
