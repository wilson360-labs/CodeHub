package com.codehub.app.codesu;

import com.codehub.app.codesu.ICacheClearCallback;

interface IKillAppService {

    boolean killApp(String pkgName, int level);

    int killListOfApps(in List<String> packages, int level);

    int clearAppCache(String pkgName);

    String clearAppCacheDetailed(String pkgName);

    String clearAppCacheDetailedWithEstimate(String pkgName, long estimatedCacheBytes);

    void clearAppCacheAsync(String pkgName, ICacheClearCallback callback);

    void cancelCurrentCacheClear();

    String manageSystemApp(String packageName, int action);

    String clearAppCacheBinder(String pkgName);

    String clearAppCacheShell(String pkgName, String user, long estimatedCacheBytes);

    String stopCodeSuServer();

    String freeStorageAndNotify();

    String trimCaches(long bytes);

    String getSystemSetting(String namespace, String key);

    String setSystemSetting(String namespace, String key, String value);

    String forceDeviceIdle(boolean force);

    /** Borra solo la caché con IPackageManager y, si falla, con "pm clear --cache-only". "" = OK. */
    String clearAppCacheWithFallback(String pkgName, int userId);

    /**
     * Limpieza profunda de UNA app: (opcional) force-stop, "pm clear --cache-only" y borrado
     * físico de /Android/data/<pkg>/cache, midiendo bytes reales antes/después. Devuelve JSON.
     */
    String deepClearApp(String pkgName, int userId, boolean forceStop);

    /** Escanea basura real en almacenamiento compartido. Devuelve JSON {items:[{id,label,bytes,files,safe}]}. */
    String scanJunk(int userId);

    /** Borra las categorías indicadas (ids separados por coma). Devuelve JSON con bytes liberados reales. */
    String cleanJunk(int userId, String idsCsv);

    /** Diagnóstico real del dispositivo para Cache Engine (JSON). */
    String engineProbe();

    /** Pide al sistema liberar exactamente "extraBytes" más que el espacio libre actual (acotado). "" = OK. */
    String trimCachesBy(long extraBytes);
}
