package com.codehub.app;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import java.util.Arrays;

import com.codehub.app.codesu.ui.dialog.CodeSuDialog;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuApiConstants;

/** User-confirmed permission UI for apps requesting access from CodeSu's server. */
public final class CodeSuPermissionActivity extends Activity {

    public static final String ACTION_REQUEST_PERMISSION =
            "com.codehub.app.intent.action.REQUEST_PERMISSION";
    private static final String TAG = "CodeSuPermission";
    private boolean resolved;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!ACTION_REQUEST_PERMISSION.equals(getIntent().getAction())) {
            finish();
            return;
        }

        int uid = getIntent().getIntExtra("uid", -1);
        int pid = getIntent().getIntExtra("pid", -1);
        int requestCode = getIntent().getIntExtra("requestCode", -1);
        ApplicationInfo requestedApp = getRequestedApplicationInfo();
        if (uid < 0 || pid < 0 || requestCode < 0 || requestedApp == null
                || requestedApp.packageName == null || !uidOwnsPackage(uid, requestedApp.packageName)) {
            Log.w(TAG, "Rejected malformed or mismatched permission request");
            finish();
            return;
        }

        String label;
        try { label = String.valueOf(requestedApp.loadLabel(getPackageManager())); }
        catch (RuntimeException ignored) { label = requestedApp.packageName; }
        String message = label + " (" + requestedApp.packageName + ") pide acceso privilegiado a CodeService.\n\n"
                + "Con este permiso la app puede ejecutar comandos del sistema con los privilegios del "
                + "servidor CodeService. Concédelo solo si confías en ella.";

        android.graphics.drawable.Drawable appIcon = null;
        try { appIcon = requestedApp.loadIcon(getPackageManager()); }
        catch (RuntimeException ignored) { appIcon = null; }

        CodeSuDialog dialog =
                new CodeSuDialog(this)
                        .title("Solicitud de acceso de CodeService")
                        .message(message)
                        .primary("Permitir siempre", () -> resolve(uid, pid, requestCode, true, false))
                        .secondary("Solo esta vez", () -> resolve(uid, pid, requestCode, true, true))
                        .danger("Denegar", () -> resolve(uid, pid, requestCode, false, false));
        if (appIcon != null) dialog.iconDrawable(appIcon);
        dialog.setCancelable(false);
        dialog.show();
    }

    private ApplicationInfo getRequestedApplicationInfo() {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                return getIntent().getParcelableExtra("applicationInfo", ApplicationInfo.class);
            }
            //noinspection deprecation
            return getIntent().getParcelableExtra("applicationInfo");
        } catch (RuntimeException error) {
            return null;
        }
    }

    private boolean uidOwnsPackage(int uid, String packageName) {
        try {
            String[] packages = getPackageManager().getPackagesForUid(uid);
            return packages != null && Arrays.asList(packages).contains(packageName);
        } catch (RuntimeException error) {
            return false;
        }
    }

    private void resolve(int uid, int pid, int requestCode, boolean allowed, boolean oneTime) {
        if (resolved) return;
        resolved = true;
        try {
            // Solo hace falta que el servidor siga vivo. La decisión pertenece al
            // usuario: exigir el permiso de CodeHub descartaba aprobaciones
            // válidas y la app solicitante nunca quedaba con acceso privilegiado.
            if (!Shizuku.pingBinder()) {
                Toast.makeText(this, "CodeService ya no está activo; no se concedió el acceso.", Toast.LENGTH_LONG).show();
                return;
            }
            Bundle result = new Bundle();
            result.putBoolean(ShizukuApiConstants.REQUEST_PERMISSION_REPLY_ALLOWED, allowed);
            result.putBoolean(ShizukuApiConstants.REQUEST_PERMISSION_REPLY_IS_ONETIME, oneTime);
            Shizuku.dispatchPermissionConfirmationResult(uid, pid, requestCode, result);
            Toast.makeText(this, allowed
                    ? (oneTime ? "Acceso concedido por una vez." : "Acceso concedido a la app.")
                    : "Acceso denegado.", Toast.LENGTH_SHORT).show();
        } catch (RuntimeException error) {
            Log.e(TAG, "Could not return the permission decision to CodeService", error);
            Toast.makeText(this, "No se pudo aplicar la decisión: "
                    + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage()),
                    Toast.LENGTH_LONG).show();
        } finally {
            finish();
        }
    }
}
