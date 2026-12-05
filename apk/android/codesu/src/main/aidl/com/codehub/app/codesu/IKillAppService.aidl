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
}
