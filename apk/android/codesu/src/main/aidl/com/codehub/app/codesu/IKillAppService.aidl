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

    /** Legacy transaction slot retained for existing CodeService clients. */
    String engineProbe();

    /** Legacy transaction slot retained for existing CodeService clients. */
    String trimCachesBy(long extraBytes);

    /** Ejecuta exclusivamente el script de limpieza ACC incluido en el APK. */
    String runAccCleanupScript(String script);

    /** Grants Usage Stats only to the hosting CodeHub package for ACC's scanner. */
    String grantAccUsageStatsAccess();

    /** Grants ACC's own accessibility service the secure-settings permission. */
    String grantAccSecureSettings();

    /** Consulta `cmd game list-modes <pkg>`. Devuelve JSON {ok, current, available[], error}. */
    String getGameModes(String packageName);

    /** Aplica `cmd game mode <standard|performance|battery> <pkg>` si está soportado. "" = OK. */
    String setGameMode(String packageName, String mode);

    /** Cierre suave `am kill` (sin force-stop) solo de paquetes no protegidos. Devuelve cantidad enviada o -1. */
    int trimGameMemory(in List<String> packages);
}
