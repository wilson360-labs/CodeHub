package com.codehub.app.codesu.util;

import android.app.AppOpsManager;
import android.content.Context;
import android.os.Build;
import android.os.Process;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Small compatibility helpers still used by CodeSu's app-management actions. */
public final class CacheCleaner {
    private static final Set<String> PROTECTED_PACKAGES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "android", "com.codehub.app", "moe.shizuku.privileged.api", "com.android.systemui",
            "com.android.settings", "com.android.shell", "com.android.phone", "com.android.packageinstaller",
            "com.android.permissioncontroller", "com.google.android.gms", "com.google.android.gsf",
            "com.google.android.ims", "com.google.android.setupwizard", "com.google.android.vending"
    )));

    private CacheCleaner() { }

    public static boolean hasUsageAccess(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false;
        try {
            AppOpsManager appOps = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            if (appOps == null) return false;
            int mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(), context.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Retained for CodeSu's separate per-app management action, not used by ACC's cleaner. */
    public static boolean isProtected(String packageName) {
        if (packageName == null || PROTECTED_PACKAGES.contains(packageName)) return true;
        return packageName.startsWith("com.android.providers.")
                || packageName.startsWith("com.google.android.providers.")
                || packageName.startsWith("com.google.android.webview")
                || packageName.startsWith("com.android.webview")
                || packageName.startsWith("com.google.android.trichromelibrary")
                || packageName.startsWith("org.chromium.webview_shell");
    }
}
