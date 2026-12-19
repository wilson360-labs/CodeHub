package com.codehub.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ComponentCallbacks2;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import android.widget.ImageView;
import android.widget.ScrollView;

import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.codehub.app.codesu.ui.dialog.CodeSuDialog;

import com.google.android.gms.location.CurrentLocationRequest;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.android.gms.tasks.CancellationTokenSource;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity {

    private static final String APP_URL = "https://wilson360-labs.vercel.app";
    private static final String CHANNEL_DEFAULT = "codehub_default";
    private static final int FILE_CHOOSER_REQUEST   = 100;
    static final int BACKUP_IMPORT_REQUEST  = 101;
    private static final int NATIVE_STORE_REQUEST = 102;
    private static final int NATIVE_MY_APPS_REQUEST = 103;
    private static final int NATIVE_COPILOT_REQUEST = 104;
    private static final int NATIVE_PROFILE_REQUEST = 105;
    private static final int NATIVE_AUTH_REQUEST = 106;
    private static final int PERMISSION_REQUEST_CODE = 200;
    private static final int WEB_PERMISSION_REQUEST_CODE = 201;
    static final int MICROPHONE_PERMISSION_REQUEST_CODE = 401;
    private static final int UPDATE_NOTIFICATION_PERMISSION_REQUEST_CODE = 402;
    public static final String EXTRA_OPEN_SELF_UPDATE_INSTALLER = "com.codehub.app.EXTRA_OPEN_SELF_UPDATE_INSTALLER";

    private WebView webView;
    private String pendingWebUrl;
    private boolean webViewInitScheduled;
    private NativeSplashView nativeSplash;
    private NativeHomeView nativeHome;
    private SwipeRefreshLayout swipeRefreshLayout;
    private ProgressBar progressBar;
    private CodeHubBridge bridge;
    private String pendingSharedText;
    private ValueCallback<Uri[]> fileUploadCallback;
    private GeolocationPermissions.Callback geoCallback;
    private String pendingGeoOrigin;
    private android.webkit.PermissionRequest pendingWebPermissionRequest;
    private FusedLocationProviderClient fusedLocation;
    /** Franja inferior reservada para el banner (nunca superpuesto al contenido). */
    private FrameLayout bannerSlot;
    private AppUpdateChecker.UpdateInfo pendingAppUpdate;
    private boolean appUpdateRunning;
    private boolean appUpdateAwaitingConfirmation;
    private Handler appUpdateUiHandler;
    private Runnable appUpdateSlowInstallRunnable;
    private AlertDialog updateDialog;
    private TextView updateDialogNotes;
    private TextView updateDialogTitle;
    private TextView updateDialogStatus;
    private TextView updateDialogPercent;
    private NativeProgressRail updateDialogProgress;
    private ImageView updateDialogMark;
    private View updateDialogVersion;
    private View updateDialogChangelogHeading;
    private View updateDialogChangelogScroll;
    private View updateDialogActions;
    private LinearLayout updateDialogPanel;
    private Button updateDialogAction;
    private String updateDialogShownFor = "";
    private String changelogLoadedFor = "";
    private String lastChangelogText = "";

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        updateDialogShownFor = getSharedPreferences(AppUpdateChecker.PREFS, MODE_PRIVATE)
                .getString("update_dialog_shown_version", "");

        swipeRefreshLayout = new SwipeRefreshLayout(this);
        swipeRefreshLayout.setColorSchemeColors(0xFF6366F1, 0xFF00E5FF, 0xFF6366F1);
        swipeRefreshLayout.setProgressBackgroundColorSchemeColor(0xFF141424);
        swipeRefreshLayout.setVisibility(View.GONE);
        swipeRefreshLayout.setOnRefreshListener(() -> {
            if (webView != null) webView.reload();
        });

        swipeRefreshLayout.setOnChildScrollUpCallback((parent, child) -> {
            return webView != null && webView.getScrollY() > 0;
        });

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            progressBar.setProgressTintList(ColorStateList.valueOf(0xFF6366F1));
        }
        int barHeight = (int) (3 * getResources().getDisplayMetrics().density);
        FrameLayout.LayoutParams pbParams = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, Math.max(barHeight, 6));
        progressBar.setLayoutParams(pbParams);
        progressBar.setVisibility(View.GONE);

        // La portada Kotlin es la pantalla inicial. Las secciones web se
        // abren fuera de la app con el navegador elegido por el usuario.
        LinearLayout rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setBackgroundColor(0xFF080B11);

        FrameLayout mainFrame = new FrameLayout(this);
        mainFrame.addView(swipeRefreshLayout, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mainFrame.addView(progressBar);
        nativeHome = new NativeHomeView(this, new NativeHomeView.Listener() {
            @Override public void onOpenStore() { openNativeStore(); }
            @Override public void onOpenMyApps() { openNativeMyApps(); }
            @Override public void onOpenCodeBeat() { openNativeCodeBeat(); }
            @Override public void onOpenCodeStream() { openNativeCodeStream(); }
            @Override public void onOpenCopilot() { openNativeCopilot(); }
            @Override public void onOpenProfile() { openNativeProfile(); }
            @Override public void onOpenWeather() { openNativeWeather(); }
            @Override public void onOpenCodeSu() { openNativeCodeSu(); }
            @Override public void onOpenUpdates() { openUpdates(); }
            @Override public void onEditShortcuts() { showShortcutEditor(); }
            @Override public void onManagePrivacyVpn(boolean start) {
                if (start) {
                    Intent intent = new Intent(MainActivity.this, CodeHubPrivacyActivity.class);
                    intent.putExtra(CodeHubPrivacyActivity.EXTRA_START, true);
                    startActivity(intent);
                } else {
                    Intent stop = new Intent(MainActivity.this, CodeHubDnsVpnService.class)
                        .setAction(CodeHubDnsVpnService.ACTION_STOP);
                    try { startService(stop); } catch (Exception ignored) {}
                    mainFrame.postDelayed(() -> { if (nativeHome != null) nativeHome.refreshPrivacyStatus(); }, 500);
                }
            }
            @Override public void onForceStopApp() { confirmForceStopApp(); }
            @Override public void onOpenWebsite(String path) {
                String suffix = path == null || path.isEmpty() ? "/" : path;
                openWebUrl(APP_URL + (suffix.startsWith("/") ? suffix : "/" + suffix));
            }
        });
        mainFrame.addView(nativeHome, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        nativeSplash = new NativeSplashView(this);
        nativeSplash.setOnDismissed(() -> nativeHome.playEntrance());
        mainFrame.addView(nativeSplash, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        rootLayout.addView(mainFrame, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        bannerSlot = new FrameLayout(this);
        bannerSlot.setVisibility(View.GONE);
        rootLayout.addView(bannerSlot, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(rootLayout);
        SystemBars.applyInsets(this);
        nativeSplash.setLoadProgress(100);
        nativeSplash.dismiss();

        try { setupStatusBar(); } catch (Throwable t) { crashLog("statusBar", t); }
        try { createNotificationChannels(); } catch (Throwable t) { crashLog("notifChannels", t); }
        try { WeatherNotificationProvider.refresh(this); } catch (Throwable t) { crashLog("wxNotif", t); }
        try { WeatherWidgetProvider.resumeUpdates(this); } catch (Throwable t) { crashLog("wxWidgetResume", t); }
        // Las funciones solicitan permisos al usarse; no bloquear el primer inicio con varios diálogos.
        try { initAdMob(); } catch (Throwable t) { crashLog("adMob", t); }
        try { registerFCMToken(); } catch (Throwable t) { crashLog("fcm", t); }
        // Chequeo nativo: las actualizaciones aparecen en la franja superior
        // de la portada y usan el descargador verificado de CodeHub Store.
        try { AppUpdateChecker.checkIfDue(this); } catch (Throwable t) { crashLog("updateCheck", t); }
        try { HomeShortcuts.apply(this); } catch (Throwable t) { crashLog("homeShortcuts", t); }

        // Sync en 2do plano vía WorkManager (token FCM + ubicación cada 15 min).
        // Ya NO se usa Foreground Service tipo dataSync: en Android 15/16 el
        // sistema lo mata por límite de tiempo y lanzaba excepciones que
        // tumbaban el proceso.
        try {
            CodeHubSyncScheduler.schedule(this);
            CodeHubSyncScheduler.syncNow(this);
        } catch (Throwable t) { crashLog("syncScheduler", t); }

        handleIntent(getIntent());
    }

    // ── Anuncios: consentimiento UMP + Unity Ads ──────────────────────
    // Nada de anuncios se pide antes de que UMP resuelva el consentimiento
    // (EEE/UK/Canadá). Fuera de esas regiones lookup UMP resuelve inmediato
    // con canRequestAds=true y no se bloquea ningún anuncio.
    private void initAdMob() {
        ConsentManager.init(this, () -> {
            runOnUiThread(() -> {
                boolean allowed = ConsentManager.canRequestAds();
                UnityAdsManager.setConsentState(true, allowed);
                if (!allowed) return;
                UnityAdsManager.init(MainActivity.this, bannerSlot);
            });
        });
    }

    private void crashLog(String tag, Throwable t) {
        String msg = tag + ": " + t.getClass().getSimpleName() + " — " + t.getMessage();
        android.util.Log.e("CodeHub", msg, t);
        CrashReporter.reportCaught(getApplicationContext(), tag, t);
        try {
            File f = new File(getFilesDir(), "crash.log");
            PrintWriter pw = new PrintWriter(new FileWriter(f, true));
            pw.println("[" + tag + "] " + System.currentTimeMillis());
            t.printStackTrace(pw);
            pw.println("---");
            pw.close();
        } catch (Exception ignored) {}
    }

    /**
     * Pantalla nativa de recuperación cuando el proveedor de WebView del
     * dispositivo falla al inicializarse (p. ej. "failed to redirect
     * ResourcesImpl" en Android 16 con Android System WebView dañado).
     * Evita que la Activity muera y ofrece reintentar sin salir de la app.
     */
    private void showWebViewUnavailable() {
        if (nativeHome != null) {
            final String retryUrl = pendingWebUrl;
            pendingWebUrl = null;
            nativeHome.setVisibility(View.VISIBLE);
            if (swipeRefreshLayout != null) swipeRefreshLayout.setVisibility(View.GONE);
            if (progressBar != null) progressBar.setVisibility(View.GONE);
            new CodeSuDialog(this)
                    .icon(com.codehub.app.codesu.R.drawable.codesu_ic_info)
                    .title("El visor web no está disponible")
                    .message("Actualiza Android System WebView y Chrome. El inicio nativo y la tienda siguen disponibles.")
                    .primary("Reintentar", () -> {
                        if (retryUrl != null) {
                            pendingWebUrl = retryUrl;
                            nativeHome.setVisibility(View.GONE);
                            if (swipeRefreshLayout != null) swipeRefreshLayout.setVisibility(View.VISIBLE);
                            initializeWebViewOnDemand();
                        }
                    })
                    .secondary("Seguir en inicio", null)
                    .show();
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(0xFF080B11);
        int pad = (int) (24 * density);
        box.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("No se pudo iniciar el visor web");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(20);
        title.setGravity(Gravity.CENTER);

        TextView msg = new TextView(this);
        msg.setText("Actualiza \"Android System WebView\" y \"Chrome\" desde Play Store, "
            + "luego vuelve a abrir CodeHub.");
        msg.setTextColor(0xFFB0B0C0);
        msg.setTextSize(14);
        msg.setGravity(Gravity.CENTER);
        int gap = (int) (16 * density);
        msg.setPadding(0, gap, 0, gap);

        Button retry = new Button(this);
        retry.setText("Reintentar");
        retry.setAllCaps(false);
        retry.setOnClickListener(v -> recreate());

        Button close = new Button(this);
        close.setText("Cerrar");
        close.setAllCaps(false);
        close.setOnClickListener(v -> finish());

        box.addView(title);
        box.addView(msg);
        box.addView(retry);
        box.addView(close);
        setContentView(box);
    }

    // ── STATUS BAR ──────────────────────────────────────────────
    private void setupStatusBar() {
        SystemBars.fit(this);
    }

    // ── NOTIFICATION CHANNELS ───────────────────────────────────
    private void createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm == null) return;

            NotificationChannel def = new NotificationChannel(CHANNEL_DEFAULT, "CodeHub", NotificationManager.IMPORTANCE_DEFAULT);
            def.setDescription("Notificaciones generales de CodeHub");

            NotificationChannel updates = new NotificationChannel("codehub_updates", "Actualizaciones", NotificationManager.IMPORTANCE_HIGH);
            updates.setDescription("Nuevas apps y actualizaciones del catálogo");

            NotificationChannel apkUpdates = new NotificationChannel("codehub_apk_updates", "Actualizaciones de CodeHub", NotificationManager.IMPORTANCE_DEFAULT);
            apkUpdates.setDescription("Confirmación de instalación de actualizaciones de CodeHub");

            NotificationChannel weather = new NotificationChannel("codehub_weather", "Clima", NotificationManager.IMPORTANCE_HIGH);
            weather.setDescription("Alertas de cambio de clima");

            nm.createNotificationChannel(def);
            nm.createNotificationChannel(updates);
            nm.createNotificationChannel(apkUpdates);
            nm.createNotificationChannel(weather);
        }
    }

    /** Única vista de actualización: el diálogo. No se muestra franja en el inicio. */
    void onAppUpdateAvailable(AppUpdateChecker.UpdateInfo info) {
        if (info == null || isFinishing()) return;
        pendingAppUpdate = info;
        // Sin banner de inicio, el diálogo es la única entrada: una versión
        // ya vista no debe dejar al usuario sin forma de actualizar.
        if (!info.required) updateDialogShownFor = "";
        loadUpdateChangelog(info);
    }

    /** Trae los cambios publicados en la web y los muestra en el diálogo de Updates. */
    private void loadUpdateChangelog(final AppUpdateChecker.UpdateInfo info) {
        final String key = info.versionCode + ":" + info.version;
        if (info.required) showUpdateDialog(info, lastChangelogText, true);
        if (key.equals(changelogLoadedFor)) {
            if (!info.required) showUpdateDialog(info, lastChangelogText, false);
            return;
        }
        changelogLoadedFor = key;
        new Thread(() -> {
            String remoteNotes = AppUpdateChecker.fetchChangelogText(
                    isEnglishDevice(), info.version, info.buildLabel);
            final String changelog = remoteNotes.trim().isEmpty()
                    ? releaseNotesForDialog(info.releaseNotes, isEnglishDevice()) : remoteNotes;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || pendingAppUpdate != info) return;
                lastChangelogText = changelog;
                if (updateDialog != null && updateDialog.isShowing()) {
                    updateDialogNotes(changelog);
                } else if (!info.required) {
                    showUpdateDialog(info, changelog, false);
                }
            });
        }, "codehub-changelog").start();
    }

    private void dismissUpdateDialog() {
        if (updateDialog != null) {
            if (updateDialog.isShowing()) updateDialog.dismiss();
            updateDialog = null;
        }
    }

    private void showUpdateDialog(AppUpdateChecker.UpdateInfo info, String changelog, boolean required) {
        if (info == null || isFinishing() || isDestroyed()) return;
        if (updateDialog != null && updateDialog.isShowing()) return;
        String key = info.versionCode + ":" + info.version;
        if (key.equals(updateDialogShownFor)) return;
        updateDialogShownFor = key;
        if (!required) {
            getSharedPreferences(AppUpdateChecker.PREFS, MODE_PRIVATE).edit()
                    .putString("update_dialog_shown_version", key).apply();
        }

        updateDialogNotes = null;
        updateDialogTitle = null;
        updateDialogStatus = null;
        updateDialogPercent = null;
        updateDialogProgress = null;
        updateDialogMark = null;
        updateDialogVersion = null;
        updateDialogChangelogHeading = null;
        updateDialogChangelogScroll = null;
        updateDialogActions = null;
        updateDialogPanel = null;
        updateDialogAction = null;
        updateDialog = new AlertDialog.Builder(this).setView(buildUpdateDialogView(info, changelog, required)).create();
        updateDialog.setCancelable(!required);
        updateDialog.setCanceledOnTouchOutside(!required);
        updateDialog.show();
        android.view.Window window = updateDialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            int width = Math.min(getResources().getDisplayMetrics().widthPixels - updateDp(40), updateDp(440));
            window.setLayout(Math.max(updateDp(280), width), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private boolean isEnglishDevice() {
        return "en".equalsIgnoreCase(java.util.Locale.getDefault().getLanguage());
    }

    private int updateDp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private GradientDrawable updateShape(int color, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(updateDp(22));
        if (stroke != 0) shape.setStroke(updateDp(1), stroke);
        return shape;
    }

    private View buildUpdateDialogView(AppUpdateChecker.UpdateInfo info, String changelog, boolean required) {
        final boolean en = isEnglishDevice();
        LinearLayout panel = new LinearLayout(this);
        updateDialogPanel = panel;
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(updateDp(24), updateDp(22), updateDp(24), updateDp(20));
        panel.setBackground(updateShape(0xFF111512, 0xFF52D486));

        ImageView mark = new ImageView(this);
        updateDialogMark = mark;
        mark.setImageResource(android.R.drawable.stat_sys_download_done);
        mark.setImageTintList(ColorStateList.valueOf(0xFF8FCDB5));
        panel.addView(mark, new LinearLayout.LayoutParams(updateDp(32), updateDp(32)));

        TextView title = new TextView(this);
        updateDialogTitle = title;
        title.setText(required ? (en ? "Update required" : "Actualización necesaria")
                : (en ? "A new update is ready" : "Hay una actualización disponible"));
        title.setTextColor(0xFFF1F4EE); title.setTextSize(22); title.setTypeface(null, android.graphics.Typeface.BOLD);
        panel.addView(title, new LinearLayout.LayoutParams(-1, -2) {{ topMargin = updateDp(14); }});

        TextView version = new TextView(this);
        updateDialogVersion = version;
        String versionLabel = "CodeHub  ·  v" + info.version
                + (info.buildLabel == null || info.buildLabel.trim().isEmpty() ? "" : "  ·  " + info.buildLabel)
                + (info.publishedDate == null || info.publishedDate.trim().isEmpty() ? "" : "\n" + info.publishedDate);
        version.setText(versionLabel); version.setTextColor(Color.WHITE); version.setTextSize(13);
        panel.addView(version, new LinearLayout.LayoutParams(-1, -2) {{ topMargin = updateDp(5); }});

        TextView what = new TextView(this);
        updateDialogChangelogHeading = what;
        what.setText(en ? "What's new:" : "Qué hay de nuevo:");
        what.setTextColor(0xFF8FCDB5); what.setTextSize(14); what.setTypeface(null, android.graphics.Typeface.BOLD);
        panel.addView(what, new LinearLayout.LayoutParams(-1, -2) {{ topMargin = updateDp(18); }});

        ScrollView scroll = new ScrollView(this);
        updateDialogChangelogScroll = scroll;
        scroll.setFillViewport(false); scroll.setVerticalScrollBarEnabled(false);
        updateDialogNotes = new TextView(this);
        updateDialogNotes.setTextColor(Color.WHITE); updateDialogNotes.setTextSize(14);
        updateDialogNotes.setLineSpacing(updateDp(3), 1f);
        updateDialogNotes.setText(changelogForDialog(changelog, en));
        updateDialogNotes.setPadding(0, updateDp(8), updateDp(4), updateDp(8));
        scroll.addView(updateDialogNotes);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, updateDp(210)) {{ topMargin = updateDp(3); }});

        updateDialogStatus = new TextView(this);
        updateDialogStatus.setText(en ? "Ready to download" : "Lista para descargar");
        updateDialogStatus.setTextColor(Color.WHITE); updateDialogStatus.setTextSize(12);
        panel.addView(updateDialogStatus, new LinearLayout.LayoutParams(-1, -2) {{ topMargin = updateDp(5); }});
        updateDialogProgress = new NativeProgressRail(this);
        updateDialogProgress.setIndicatorColor(0xFFEF4444);
        updateDialogProgress.setTrackColor(0xFF442326);
        updateDialogProgress.setVisibility(View.GONE);
        panel.addView(updateDialogProgress, new LinearLayout.LayoutParams(-1, updateDp(5)) {{ topMargin = updateDp(8); }});
        updateDialogPercent = new TextView(this);
        updateDialogPercent.setTextColor(0xFF8FCDB5); updateDialogPercent.setTextSize(12);
        updateDialogPercent.setVisibility(View.GONE);
        panel.addView(updateDialogPercent, new LinearLayout.LayoutParams(-1, -2) {{ topMargin = updateDp(4); }});

        LinearLayout actions = new LinearLayout(this);
        updateDialogActions = actions;
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        Button later = new Button(this);
        later.setText(required ? (en ? "Close CodeHub" : "Cerrar CodeHub") : (en ? "Later" : "Ahora no"));
        later.setAllCaps(false); later.setTextColor(0xFF52D486);
        later.setOnClickListener(v -> { if (required) finish(); else dismissUpdateDialog(); });
        updateDialogAction = new Button(this);
        updateDialogAction.setText(en ? "Download update" : "Descargar actualización");
        updateDialogAction.setAllCaps(false); updateDialogAction.setTextColor(Color.WHITE);
        updateDialogAction.setBackgroundTintList(ColorStateList.valueOf(0xFF167A49));
        updateDialogAction.setOnClickListener(v -> startAppUpdate());
        actions.addView(later);
        actions.addView(updateDialogAction, new LinearLayout.LayoutParams(-2, -2) {{ leftMargin = updateDp(8); }});
        panel.addView(actions, new LinearLayout.LayoutParams(-1, -2) {{ topMargin = updateDp(12); }});
        return panel;
    }

    private String changelogForDialog(String raw, boolean english) {
        String text = raw == null ? "" : raw.trim();
        text = text.replace("**", "").replace("\r", "");
        if (text.isEmpty()) return english ? "Release notes are not available yet." : "Las notas de esta versión aún no están disponibles.";
        StringBuilder formatted = new StringBuilder();
        for (String line : text.split("\n")) {
            String item = line.trim();
            if (item.isEmpty()) continue;
            if (item.startsWith("- ")) item = "•  " + item.substring(2);
            else if (item.startsWith("• ")) item = "•  " + item.substring(2);
            if (formatted.length() > 0) formatted.append('\n');
            formatted.append(item);
        }
        return formatted.toString();
    }

    /** Respaldo desde el cuerpo de la release, útil si Render aún no publicó el changelog. */
    private String releaseNotesForDialog(String body, boolean english) {
        if (body == null || body.trim().isEmpty()) return "";
        String heading = english ? "### What's new" : "### Novedades";
        StringBuilder section = new StringBuilder();
        boolean inside = false;
        for (String line : body.replace("\r", "").split("\n")) {
            String trimmed = line.trim();
            if (trimmed.equalsIgnoreCase(heading)) { inside = true; continue; }
            if (inside && trimmed.startsWith("### ")) break;
            if (inside && !trimmed.isEmpty()) {
                if (section.length() > 0) section.append('\n');
                section.append(trimmed);
            }
        }
        return section.toString();
    }

    private void updateDialogNotes(String changelog) {
        if (updateDialogNotes != null) updateDialogNotes.setText(changelogForDialog(changelog, isEnglishDevice()));
    }

    void onAppUpdateUnavailable() {
        if (pendingAppUpdate != null && pendingAppUpdate.required) return;
        if (appUpdateRunning || appUpdateAwaitingConfirmation) return;
        dismissUpdateDialog();
    }

    private void startAppUpdate() {
        if (pendingAppUpdate == null || appUpdateRunning) return;
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, UPDATE_NOTIFICATION_PERMISSION_REQUEST_CODE);
            return;
        }
        startAppUpdateDownload();
    }

    private void startAppUpdateDownload() {
        startAppUpdateDownload(false);
    }

    private void startAppUpdateDownload(boolean shizukuPermissionResolved) {
        final AppUpdateChecker.UpdateInfo update = pendingAppUpdate;
        if (update == null || appUpdateRunning) return;

        if (!shizukuPermissionResolved && ShizukuInstaller.isBinderAlive()
                && !ShizukuInstaller.hasPermission()) {
            appUpdateRunning = true;
            String authorize = isEnglishDevice() ? "Authorize CodeHub in the permission engine…" : "Autoriza CodeHub en el motor de permisos…";
            setUpdateDialogProgress(null, authorize);
            ShizukuInstaller.requestPermission(granted -> runOnUiThread(() -> {
                appUpdateRunning = false;
                startAppUpdateDownload(true);
            }));
            return;
        }

        boolean shizukuReady = ShizukuInstaller.isReady();
        if (!shizukuReady && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            setUpdateDialogStatus(isEnglishDevice() ? "Allow installs from CodeHub in Android settings, then retry." : "Permite instalaciones de CodeHub en Ajustes de Android y reintenta.");
            if (updateDialogAction != null) {
                updateDialogAction.setText(isEnglishDevice() ? "Retry" : "Reintentar");
                updateDialogAction.setEnabled(true);
            }
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                android.util.Log.w("CodeHubUpdater", "No se pudo abrir permiso de instalación", e);
            }
            return;
        }

        appUpdateRunning = true;
        appUpdateAwaitingConfirmation = false;
        cancelAppUpdateSlowInstallHint();
        String preparing = isEnglishDevice() ? "Preparing update…" : "Preparando actualización…";
        setUpdateDialogProgress(null, preparing);
        getSharedPreferences(AppUpdateChecker.PREFS, MODE_PRIVATE).edit()
            .putBoolean(AppUpdateChecker.PREF_UPDATE_PENDING, true)
            .putLong(AppUpdateChecker.PREF_UPDATE_PENDING_AT, System.currentTimeMillis())
            .putLong(AppUpdateChecker.PREF_UPDATE_PENDING_CODE, update.versionCode)
            .putString(AppUpdateChecker.PREF_UPDATE_PENDING_VERSION, update.version)
            .putString(AppUpdateChecker.PREF_UPDATE_PENDING_BUILD, update.buildLabel)
            .putBoolean(AppUpdateChecker.PREF_SELF_UPDATE_SHIZUKU, shizukuReady)
            .remove(AppUpdateChecker.PREF_SELF_UPDATE_RESTARTED)
            .apply();
        try {
            NativeStoreApkInstaller.start(
                this,
                update.apkUrl,
                AppUpdateChecker.SELF_UPDATE_ID,
                getPackageName(),
                true,
                "CodeHub",
                this,
                new NativeStoreApkInstaller.Listener() {
                    @Override public void onProgress(long downloadedBytes, long totalBytes) {
                        final Integer percent = totalBytes > 0
                                ? (int) Math.min(100L, downloadedBytes * 100L / totalBytes) : null;
                        runOnUiThread(() -> setUpdateDialogProgress(percent,
                                isEnglishDevice() ? "Downloading CodeHub…" : "Descargando CodeHub…"));
                    }

                    @Override public void onInstalling(String detail) {
                        runOnUiThread(() -> {
                            showUpdateInstallingSplash();
                            String msg = (detail == null || detail.isEmpty())
                                    ? (isEnglishDevice() ? "Installing with the permission engine…" : "Instalando con el motor de permisos…")
                                    : detail;
                            setUpdateDialogStatus(msg);
                            scheduleAppUpdateSlowInstallHint();
                        });
                    }

                    @Override public void onFinished(NativeStoreApkInstaller.Status status, String message) {
                        runOnUiThread(() -> {
                            cancelAppUpdateSlowInstallHint();
                            appUpdateRunning = false;
                            if (status != NativeStoreApkInstaller.Status.INSTALLED) restoreUpdateDialogDetails();
                            if (status == NativeStoreApkInstaller.Status.INSTALLED) {
                                setUpdateDialogProgress(100, isEnglishDevice() ? "Update installed. CodeHub is restarting." : "Actualización instalada. CodeHub se está iniciando de nuevo.");
                                if (updateDialogAction != null) { updateDialogAction.setText(isEnglishDevice() ? "Installed" : "Instalada"); updateDialogAction.setEnabled(false); }
                            } else if (status == NativeStoreApkInstaller.Status.INSTALLER_OPENED) {
                                appUpdateAwaitingConfirmation = true;
                                setUpdateDialogStatus(isEnglishDevice() ? "Confirm the install in Android's installer to finish." : "Confirma la instalación en Android para terminar.");
                                if (updateDialogAction != null) { updateDialogAction.setText(isEnglishDevice() ? "Installer opened" : "Instalador abierto"); updateDialogAction.setEnabled(false); }
                                if (message != null && !message.isEmpty())
                                    Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                            } else if (status == NativeStoreApkInstaller.Status.READY_BACKGROUND) {
                                appUpdateAwaitingConfirmation = true;
                                setUpdateDialogStatus(isEnglishDevice() ? "The package is ready. Finish in Android's installer." : "El paquete está listo. Finaliza en el instalador de Android.");
                                if (message != null && !message.isEmpty())
                                    Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                            } else if (status == NativeStoreApkInstaller.Status.SIGNATURE_MISMATCH) {
                                clearPendingSelfUpdate();
                                setUpdateDialogStatus(message == null ? (isEnglishDevice() ? "The signature changed. Review the message before reinstalling." : "La firma cambió. Revisa el mensaje antes de reinstalar.") : message);
                                if (updateDialogAction != null) { updateDialogAction.setText(isEnglishDevice() ? "Retry" : "Reintentar"); updateDialogAction.setEnabled(true); }
                            } else {
                                clearPendingSelfUpdate();
                                setUpdateDialogStatus(message == null ? (isEnglishDevice() ? "Update failed. Check your connection and retry." : "No se pudo actualizar. Revisa la conexión e inténtalo de nuevo.") : message);
                                if (updateDialogAction != null) { updateDialogAction.setText(isEnglishDevice() ? "Retry" : "Reintentar"); updateDialogAction.setEnabled(true); }
                            }
                        });
                    }
                },
                java.util.Collections.emptyList(),
                null,
                true,
                update.apkSha256
            );
        } catch (Throwable error) {
            cancelAppUpdateSlowInstallHint();
            appUpdateRunning = false;
            clearPendingSelfUpdate();
            android.util.Log.e("CodeHubUpdater", "No se pudo iniciar la actualización", error);
            setUpdateDialogStatus(error.getMessage());
            if (updateDialogAction != null) {
                updateDialogAction.setText(isEnglishDevice() ? "Retry" : "Reintentar");
                updateDialogAction.setEnabled(true);
            }
        }
    }

    private void clearPendingSelfUpdate() {
        cancelAppUpdateSlowInstallHint();
        getSharedPreferences(AppUpdateChecker.PREFS, MODE_PRIVATE).edit()
            .remove(AppUpdateChecker.PREF_UPDATE_PENDING)
            .remove(AppUpdateChecker.PREF_UPDATE_PENDING_AT)
            .remove(AppUpdateChecker.PREF_UPDATE_PENDING_CODE)
            .remove(AppUpdateChecker.PREF_UPDATE_PENDING_VERSION)
            .remove(AppUpdateChecker.PREF_UPDATE_PENDING_BUILD)
            .remove(AppUpdateChecker.PREF_SELF_UPDATE_SHIZUKU)
            .apply();
    }

    private void scheduleAppUpdateSlowInstallHint() {
        cancelAppUpdateSlowInstallHint();
        if (appUpdateUiHandler == null) appUpdateUiHandler = new Handler(Looper.getMainLooper());
        appUpdateSlowInstallRunnable = () -> {
            if (!appUpdateRunning || isFinishing() || isDestroyed()) return;
            setUpdateDialogStatus(isEnglishDevice()
                    ? "The permission engine is taking longer than usual… keep CodeHub open."
                    : "El motor de permisos está tardando más de lo normal… mantén CodeHub abierta.");
        };
        appUpdateUiHandler.postDelayed(appUpdateSlowInstallRunnable, 45_000L);
    }

    private void cancelAppUpdateSlowInstallHint() {
        if (appUpdateUiHandler != null && appUpdateSlowInstallRunnable != null) {
            appUpdateUiHandler.removeCallbacks(appUpdateSlowInstallRunnable);
        }
        appUpdateSlowInstallRunnable = null;
    }

    private void maybeShowCompletedSelfUpdate() {
        try {
            SharedPreferences prefs = getSharedPreferences(AppUpdateChecker.PREFS, MODE_PRIVATE);
            if (!prefs.getBoolean(AppUpdateChecker.PREF_SELF_UPDATE_SHIZUKU, false)) return;
            long expectedCode = prefs.getLong(AppUpdateChecker.PREF_UPDATE_PENDING_CODE, 0L);
            String expectedVersion = prefs.getString(AppUpdateChecker.PREF_UPDATE_PENDING_VERSION, "");
            long installedCode = AppUpdateChecker.localVersionCode(this);
            String installedVersion = "";
            try { installedVersion = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
            boolean expectedInstalled = expectedCode > 0L ? installedCode >= expectedCode
                    : (expectedVersion != null && !expectedVersion.isEmpty() && expectedVersion.equals(installedVersion));
            if (!expectedInstalled) return;
            String stamp = installedCode + ":" + installedVersion;
            if (stamp.equals(prefs.getString(AppUpdateChecker.PREF_SELF_UPDATE_RESTARTED, ""))) {
                clearPendingSelfUpdate();
                return;
            }
            prefs.edit().putString(AppUpdateChecker.PREF_SELF_UPDATE_RESTARTED, stamp).apply();
            clearPendingSelfUpdate();
            dismissUpdateDialog();
            Toast.makeText(this, isEnglishDevice()
                    ? "Update completed with the permission engine. CodeHub restarted."
                    : "Actualización completada con el motor de permisos. CodeHub se reinició.", Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {}
    }

    private void setUpdateDialogProgress(Integer percent, String status) {
        if (updateDialogProgress == null) return;
        updateDialogProgress.setVisibility(View.VISIBLE);
        updateDialogProgress.setProgress(percent == null ? -1 : Math.max(0, Math.min(100, percent)));
        if (status != null) setUpdateDialogStatus(status);
        if (updateDialogPercent != null) {
            updateDialogPercent.setVisibility(percent == null ? View.GONE : View.VISIBLE);
            if (percent != null) updateDialogPercent.setText(percent + "%");
        }
        if (updateDialogAction != null) {
            updateDialogAction.setEnabled(false);
            updateDialogAction.setText(percent == null
                    ? (isEnglishDevice() ? "Preparing…" : "Preparando…")
                    : (isEnglishDevice() ? "Downloading…" : "Descargando…"));
        }
        if (updateDialogStatus != null) updateDialogStatus.setTextColor(0xFF52D486);
    }

    private void setUpdateDialogStatus(String status) {
        if (updateDialogStatus != null && status != null) {
            updateDialogStatus.setText(status);
            String value = status.toLowerCase(java.util.Locale.ROOT);
            boolean inProgress = value.contains("descarg") || value.contains("prepar")
                    || value.contains("install") || value.contains("instal")
                    || value.contains("autoriza") || value.contains("confirm")
                    || value.contains("ready") || value.contains("lista")
                    || value.contains("actualización instalada") || value.contains("update installed");
            updateDialogStatus.setTextColor(inProgress ? 0xFF52D486 : Color.WHITE);
        }
    }

    private void showUpdateInstallingSplash() {
        if (updateDialog == null || updateDialogPanel == null) return;
        boolean en = isEnglishDevice();
        updateDialogTitle.setText(en ? "Updating CodeHub" : "Actualizando CodeHub");
        updateDialogTitle.setGravity(Gravity.CENTER);
        updateDialogMark.setImageResource(R.drawable.codehub_splash);
        updateDialogMark.setImageTintList(null);
        LinearLayout.LayoutParams markParams = (LinearLayout.LayoutParams) updateDialogMark.getLayoutParams();
        markParams.width = updateDp(76);
        markParams.height = updateDp(76);
        markParams.gravity = Gravity.CENTER_HORIZONTAL;
        updateDialogMark.setLayoutParams(markParams);
        updateDialogPanel.setGravity(Gravity.CENTER_HORIZONTAL);
        updateDialogPanel.setPadding(updateDp(28), updateDp(32), updateDp(28), updateDp(30));
        updateDialogPanel.setBackground(updateShape(0xFF111112, 0xFF52D486));
        updateDialogVersion.setVisibility(View.GONE);
        updateDialogChangelogHeading.setVisibility(View.GONE);
        updateDialogChangelogScroll.setVisibility(View.GONE);
        updateDialogActions.setVisibility(View.GONE);
        updateDialogStatus.setGravity(Gravity.CENTER);
        updateDialogStatus.setText(en ? "Installing the new version…" : "Instalando la nueva versión…");
        updateDialogPercent.setVisibility(View.GONE);
        updateDialogProgress.setVisibility(View.VISIBLE);
        updateDialogProgress.setProgress(-1);
        updateDialog.setCancelable(false);
        updateDialog.setCanceledOnTouchOutside(false);
    }

    private void restoreUpdateDialogDetails() {
        if (updateDialog == null || updateDialogPanel == null) return;
        boolean en = isEnglishDevice();
        boolean required = pendingAppUpdate != null && pendingAppUpdate.required;
        updateDialogTitle.setText(required ? (en ? "Update required" : "Actualización necesaria")
                : (en ? "A new update is ready" : "Hay una actualización disponible"));
        updateDialogTitle.setGravity(Gravity.START);
        updateDialogMark.setImageResource(android.R.drawable.stat_sys_download_done);
        updateDialogMark.setImageTintList(ColorStateList.valueOf(0xFF8FCDB5));
        LinearLayout.LayoutParams markParams = (LinearLayout.LayoutParams) updateDialogMark.getLayoutParams();
        markParams.width = updateDp(32);
        markParams.height = updateDp(32);
        markParams.gravity = Gravity.NO_GRAVITY;
        updateDialogMark.setLayoutParams(markParams);
        updateDialogPanel.setGravity(Gravity.START);
        updateDialogPanel.setPadding(updateDp(24), updateDp(22), updateDp(24), updateDp(20));
        updateDialogPanel.setBackground(updateShape(0xFF111512, 0xFF52D486));
        updateDialogVersion.setVisibility(View.VISIBLE);
        updateDialogChangelogHeading.setVisibility(View.VISIBLE);
        updateDialogChangelogScroll.setVisibility(View.VISIBLE);
        updateDialogActions.setVisibility(View.VISIBLE);
        updateDialogStatus.setGravity(Gravity.START);
        updateDialogProgress.setVisibility(View.GONE);
        updateDialogProgress.setProgress(0);
        updateDialogPercent.setVisibility(View.GONE);
        updateDialog.setCancelable(!required);
        updateDialog.setCanceledOnTouchOutside(!required);
    }

    // ── PERMISSIONS ─────────────────────────────────────────────
    private void startQuakeDetector() {
        try {
            SharedPreferences p = getSharedPreferences("codehub", MODE_PRIVATE);
            if (!p.getBoolean("quake_detector_enabled", true)) return;
            Intent i = new Intent(this, QuakeDetectorService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(i);
            } else {
                startService(i);
            }
        } catch (Exception ignored) {}
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == UPDATE_NOTIFICATION_PERMISSION_REQUEST_CODE) {
            // La notificación es deseada, pero no bloquea la actualización si
            // el usuario no la concede.
            startAppUpdateDownload();
            return;
        }
        if (requestCode == PERMISSION_REQUEST_CODE) {
            boolean locGranted = false;
            for (int i = 0; i < permissions.length; i++) {
                if ((permissions[i].equals(Manifest.permission.ACCESS_FINE_LOCATION) ||
                     permissions[i].equals(Manifest.permission.ACCESS_COARSE_LOCATION)) &&
                    grantResults[i] == PackageManager.PERMISSION_GRANTED) {
                    locGranted = true;
                }
            }
            boolean manualWeatherLocation = "manual".equals(
                getSharedPreferences("codehub", MODE_PRIVATE).getString("weather_location_source", "gps"));
            if (locGranted && !manualWeatherLocation) startLocationUpdates();
            if (geoCallback != null) {
                geoCallback.invoke(pendingGeoOrigin, locGranted, false);
                geoCallback = null;
                pendingGeoOrigin = null;
            }
            injectNativeFlags(webView);
        }
        if (requestCode == WEB_PERMISSION_REQUEST_CODE) {
            android.webkit.PermissionRequest pending = pendingWebPermissionRequest;
            pendingWebPermissionRequest = null;
            if (pending != null) {
                boolean cameraGranted = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
                boolean audioGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
                boolean approved = true;
                for (String resource : pending.getResources()) {
                    if (android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource) && !cameraGranted) approved = false;
                    if (android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource) && !audioGranted) approved = false;
                }
                try {
                    if (approved) pending.grant(pending.getResources()); else pending.deny();
                } catch (IllegalStateException ignored) {}
            }
            injectNativeFlags(webView);
        }
        // Location permission from CodeHubBridge.requestLocationPermission()
        if (requestCode == 400) {
            boolean granted = false;
            for (int i = 0; i < permissions.length; i++) {
                if ((permissions[i].equals(Manifest.permission.ACCESS_FINE_LOCATION) ||
                     permissions[i].equals(Manifest.permission.ACCESS_COARSE_LOCATION)) &&
                    grantResults[i] == PackageManager.PERMISSION_GRANTED) {
                    granted = true;
                }
            }
            try {
                if (bridge != null) bridge.onLocationPermissionResult(granted);
            } catch (Exception ignored) {}
        }
        if (requestCode == MICROPHONE_PERMISSION_REQUEST_CODE) {
            boolean granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
            try {
                if (bridge != null) bridge.onMicrophonePermissionResult(granted);
            } catch (Exception ignored) {}
        }
        injectNativeFlags(webView);
    }

    // ── NAVEGACIÓN A SECCIONES WEB ──────────────────────────────
    /** Open web-only sections in the user's browser; APK features stay native. */
    private void openWebUrl(String url) {
        if (!isAllowedUrl(url)) {
            Toast.makeText(this, "Enlace de CodeHub no válido.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, "No hay un navegador disponible para abrir CodeHub.", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            android.util.Log.e("CodeHub", "No se pudo abrir CodeHub en el navegador", e);
            Toast.makeText(this, "No se pudo abrir CodeHub en el navegador.", Toast.LENGTH_SHORT).show();
        }
    }

    /** Build WebView only when a web-only section is requested so native Inicio renders immediately. */
    private void initializeWebViewOnDemand() {
        if (webView != null || webViewInitScheduled || swipeRefreshLayout == null) return;
        webViewInitScheduled = true;
        swipeRefreshLayout.postDelayed(() -> {
            webViewInitScheduled = false;
            if (isFinishing() || isDestroyed() || webView != null) return;
            try {
                webView = new WebView(this);
                swipeRefreshLayout.addView(webView, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                setupWebView();
                injectNativeFlags(webView);
                String url = pendingWebUrl;
                pendingWebUrl = null;
                if (url != null) webView.loadUrl(url);
            } catch (Throwable t) {
                if (webView != null) {
                    if (webView.getParent() instanceof ViewGroup) {
                        ((ViewGroup) webView.getParent()).removeView(webView);
                    }
                    try { webView.destroy(); } catch (Throwable ignored) {}
                    webView = null;
                }
                bridge = null;
                crashLog("webViewCreate", t);
                showWebViewUnavailable();
            }
        }, 80L);
    }

    private boolean isOnline() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        NetworkInfo ni = cm.getActiveNetworkInfo();
        return ni != null && ni.isConnected();
    }

    // ── FCM TOKEN ──────────────────────────────────────────────
    private void registerFCMToken() {
        try {
            com.google.firebase.messaging.FirebaseMessaging.getInstance().getToken()
                .addOnCompleteListener(new com.google.android.gms.tasks.OnCompleteListener<String>() {
                    @Override
                    public void onComplete(com.google.android.gms.tasks.Task<String> task) {
                        try {
                            if (!task.isSuccessful() || task.getResult() == null) return;
                            final String token = task.getResult();
                            getSharedPreferences("codehub", MODE_PRIVATE).edit()
                                .putString("fcm_token", token).apply();
                            new Thread(new Runnable() {
                                @Override
                                public void run() {
                                    FcmHelper.registerToken(getApplicationContext(), token);
                                }
                            }).start();
                        } catch (Exception ignored) {}
                    }
                });
        } catch (Throwable ignored) {}
    }

    // ── LOCATION ────────────────────────────────────────────────
    // FusedLocationProviderClient (GPS + WiFi + red vía Google) en vez
    // de LocationManager crudo — misma fuente de precisión que usa
    // CodeHubBridge, para que no compitan entre sí con fixes distintos.
    private FusedLocationProviderClient getFused() {
        if (fusedLocation == null) fusedLocation = LocationServices.getFusedLocationProviderClient(this);
        return fusedLocation;
    }

    @SuppressLint("MissingPermission")
    private void startLocationUpdates() {
        boolean fine   = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        if (!fine && !coarse) return;
        try {
            getFused().getLastLocation()
                .addOnSuccessListener(this, loc -> { if (loc != null) saveLocation(loc); });

            CurrentLocationRequest request = new CurrentLocationRequest.Builder()
                    .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
                    .setMaxUpdateAgeMillis(0)
                    .build();
            CancellationTokenSource cts = new CancellationTokenSource();
            getFused().getCurrentLocation(request, cts.getToken())
                .addOnSuccessListener(this, loc -> { if (loc != null) saveLocation(loc); });
            new Handler(Looper.getMainLooper()).postDelayed(cts::cancel, 15000);
        } catch (Exception ignored) {}
    }

    private void saveLocation(Location loc) {
        final double lat = loc.getLatitude();
        final double lon = loc.getLongitude();
        SharedPreferences prefs = getSharedPreferences("codehub", MODE_PRIVATE);
        prefs.edit()
            .putLong("lat_bits", Double.doubleToRawLongBits(lat))
            .putLong("lon_bits", Double.doubleToRawLongBits(lon))
            .putString("weather_location_source", "gps")
            .apply();
        try { WeatherNotificationProvider.refresh(this); } catch (Throwable ignored) {}
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (webView == null) return;
                webView.loadUrl("javascript:(function(){try{" +
                    "localStorage.setItem('ch_user_lat','" + lat + "');" +
                    "localStorage.setItem('ch_user_lon','" + lon + "');" +
                    "}catch(e){}" +
                    "try{if(typeof chSavePushLocation==='function')chSavePushLocation(" + lat + "," + lon + ",'GPS','');}catch(e){}" +
                    "try{if(typeof chNotifWeatherCheck==='function')chNotifWeatherCheck(" + lat + "," + lon + ");}catch(e){}" +
                    "})()");
            }
        });
    }

    // ── WEBVIEW SETUP ───────────────────────────────────────────
    @SuppressLint("SetJavaScriptEnabled")
    private void setupWebView() {
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // The remote site doesn't need file:// access. Keep content:// enabled
        // because Android's document picker grants scoped upload URIs.
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setDatabaseEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setSupportZoom(false);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setGeolocationEnabled(true);
        // Mantener la protección de Safe Browsing para páginas sospechosas.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            s.setSafeBrowsingEnabled(true);
        }
        s.setBlockNetworkImage(false);
        s.setBlockNetworkLoads(false);
        s.setLoadsImagesAutomatically(true);

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        bridge = new CodeHubBridge(this, webView);
        webView.addJavascriptInterface(bridge, "CodeHubNative");

        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            if (url == null || url.isEmpty()) return;
            Uri downloadUri = Uri.parse(url);
            if (!"https".equalsIgnoreCase(downloadUri.getScheme())) {
                Toast.makeText(this, "Por seguridad, solo se permiten descargas HTTPS.", Toast.LENGTH_LONG).show();
                return;
            }
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            if (dm == null) return;
            try {
                DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                req.setMimeType(mimeType);
                String guessedName = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType);
                String safeFileName = guessedName
                    .replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_")
                    .replaceAll("\\.{2,}", "_")
                    .trim();
                if (safeFileName.isEmpty()) safeFileName = "download";
                final String destinationName = safeFileName;
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, destinationName);
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                req.setTitle(destinationName);
                req.setDescription("Descargando desde CodeHub");
                dm.enqueue(req);
                runOnUiThread(() -> Toast.makeText(this, "Descargando " + destinationName, Toast.LENGTH_SHORT).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Error al descargar: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                Uri uri = request.getUrl();
                String path = uri.getPath();
                if (path != null && path.length() > 1 && path.endsWith("/")) {
                    path = path.substring(0, path.length() - 1);
                }
                if ("wilson360-labs.vercel.app".equalsIgnoreCase(uri.getHost())
                        && ("/mis-apps".equals(path) || "/tienda".equals(path) || "/opensource".equals(path)
                            || "/pages/tienda.html".equals(path) || "/pages/opensource.html".equals(path))) {
                    if ("/mis-apps".equals(path)) openNativeMyApps();
                    else openNativeStore();
                    return true;
                }
                // Validación por HOST EXACTO (no contains): "wilson360-labs.
                // vercel.app.evil.com" no debe quedarse dentro del WebView.
                // about/data/blob: se dejan pasar (recursos internos).
                if (url.startsWith("about:") || url.startsWith("data:") || url.startsWith("blob:")) {
                    return false;
                }
                if (isAppHost(url)) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) {}
                return true;
            }

            /** true si el host es uno de los dominios de la app (comparación
             *  exacta de host, sin subdominios falsos). */
            private boolean isAppHost(String url) {
                try {
                    Uri uri = Uri.parse(url);
                    if (!"https".equalsIgnoreCase(uri.getScheme())) return false;
                    String host = uri.getHost();
                    if (host == null) return false;
                    return "wilson360-labs.vercel.app".equalsIgnoreCase(host)
                        || "codehub-98s6.onrender.com".equalsIgnoreCase(host);
                } catch (Exception e) { return false; }
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                if (nativeSplash != null) nativeSplash.setLoadProgress(8);
                if (progressBar != null) {
                    progressBar.setProgress(15);
                    progressBar.setVisibility(View.VISIBLE);
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
                if (progressBar != null) progressBar.setVisibility(View.GONE);
                if (nativeSplash != null) {
                    nativeSplash.setLoadProgress(100);
                    nativeSplash.dismiss();
                }
                injectNativeFlags(view);
                syncNativeSessionToWebView(view);
                if (pendingSharedText != null && bridge != null) {
                    String sharedText = pendingSharedText;
                    pendingSharedText = null;
                    view.postDelayed(() -> bridge.handleSharedText(sharedText), 250);
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
                if (progressBar != null) progressBar.setVisibility(View.GONE);
                if (request != null && request.isForMainFrame()) {
                    if (nativeSplash != null) nativeSplash.dismiss();
                    showOfflineFallback(view);
                }
            }

            @SuppressWarnings("deprecation")
            @Override
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                super.onReceivedError(view, errorCode, description, failingUrl);
                if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
                if (progressBar != null) progressBar.setVisibility(View.GONE);
                // BUG CORREGIDO: este overload se dispara para CADA request
                // de subrecurso que falla (tiles de mapa, JS, imágenes…), no
                // solo para la página principal. Antes, si un tile del mapa
                // fallaba (p.ej. MapTiler 403 o tile bloqueado por red), la
                // app mostraba la pantalla "Sin conexión" y DESTRUÍA todo el
                // contenido WebView — por eso las capas del mapa "no se
                // veían". Ahora solo actuamos si el fallo es del frame
                // principal; los errores de subrecursos se ignoran.
                if (failingUrl != null
                        && !failingUrl.equals(view.getUrl())
                        && !failingUrl.equals(view.getOriginalUrl())
                        && !failingUrl.equals("about:blank")
                        && !failingUrl.startsWith("data:")) {
                    return; // error de subrecurso → no tocar la interfaz
                }
                if (failingUrl != null && (failingUrl.startsWith("http://") || failingUrl.startsWith("https://"))) {
                    if (nativeSplash != null) nativeSplash.dismiss();
                    showOfflineFallback(view);
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                super.onProgressChanged(view, newProgress);
                if (nativeSplash != null) nativeSplash.setLoadProgress(newProgress);
                if (progressBar != null) {
                    progressBar.setProgress(newProgress);
                    if (newProgress >= 100) {
                        progressBar.setVisibility(View.GONE);
                        if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
                    } else {
                        progressBar.setVisibility(View.VISIBLE);
                    }
                }
            }

            @Override
            public void onPermissionRequest(final android.webkit.PermissionRequest request) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (request == null || isFinishing() || isDestroyed()) return;
                        java.util.ArrayList<String> missing = new java.util.ArrayList<>();
                        boolean needsCamera = false;
                        boolean needsAudio = false;
                        boolean unsupportedResource = false;
                        for (String resource : request.getResources()) {
                            if (android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)) needsCamera = true;
                            else if (android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) needsAudio = true;
                            else unsupportedResource = true;
                        }
                        if ((!needsCamera && !needsAudio) || unsupportedResource) {
                            request.deny();
                            return;
                        }
                        if (needsCamera && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                            missing.add(Manifest.permission.CAMERA);
                        }
                        if (needsAudio && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            missing.add(Manifest.permission.RECORD_AUDIO);
                        }
                        if (missing.isEmpty()) {
                            request.grant(request.getResources());
                            return;
                        }
                        if (pendingWebPermissionRequest != null) {
                            try { pendingWebPermissionRequest.deny(); } catch (IllegalStateException ignored) {}
                        }
                        pendingWebPermissionRequest = request;
                        requestPermissions(missing.toArray(new String[0]), WEB_PERMISSION_REQUEST_CODE);
                    }
                });
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                geoCallback = callback;
                pendingGeoOrigin = origin;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    boolean hasLocation = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                        || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
                    if (hasLocation) {
                        callback.invoke(origin, true, false);
                        geoCallback = null;
                        pendingGeoOrigin = null;
                    } else {
                        requestPermissions(new String[]{
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        }, PERMISSION_REQUEST_CODE);
                    }
                } else {
                    callback.invoke(origin, true, false);
                    geoCallback = null;
                    pendingGeoOrigin = null;
                }
            }

            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileUploadCallback != null) fileUploadCallback.onReceiveValue(null);
                fileUploadCallback = callback;
                try { startActivityForResult(params.createIntent(), FILE_CHOOSER_REQUEST); }
                catch (Exception e) { fileUploadCallback = null; return false; }
                return true;
            }
        });

        webView.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (keyCode == KeyEvent.KEYCODE_BACK && webView.canGoBack()) {
                    webView.goBack();
                    return true;
                }
                return false;
            }
        });
    }

    // ── INJECT NATIVE FLAGS ─────────────────────────────────────
    private void injectNativeFlags(WebView view) {
        if (view == null) return;
        String online = isOnline() ? "true" : "false";
        String versionName = "1.2.0";
        try { versionName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        String fcmToken = getSharedPreferences("codehub", MODE_PRIVATE).getString("fcm_token", "");
        NotificationManager notificationManager = getSystemService(NotificationManager.class);
        boolean notificationsGranted = (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
            || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
            && notificationManager != null && notificationManager.areNotificationsEnabled();
        boolean locationGranted = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean cameraGranted = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
        boolean microphoneGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        String js = "javascript:" +
            "window.__apkNative=true;" +
            "window.__apkOnline=" + online + ";" +
            "window.__apkVersion='" + versionName + "';" +
            "window.__apkFCMToken='" + fcmToken + "';" +
            "window.__apkPermissions={notifications:" + notificationsGranted + ",location:" + locationGranted +
                ",camera:" + cameraGranted + ",microphone:" + microphoneGranted +
                ",backgroundSync:true,periodicSync:true,internet:" + online + ",offline:true};" +
            "try{localStorage.setItem('pwa_installed','1');}catch(e){}" +
            // Reporta errores JS no atrapados y promesas rechazadas sin catch
            // al bridge nativo, que los reenvía a /api/crash-report (Telegram).
            // Se instala solo una vez por carga de página (flag __apkCrashHooked).
            "if(!window.__apkCrashHooked){window.__apkCrashHooked=true;" +
            "window.onerror=function(m,s,l,c,er){try{if(window.CodeHubNative&&CodeHubNative.reportJsError){" +
            "CodeHubNative.reportJsError(String(m),String(s||location.href),String(l||0),String(c||0),(er&&er.stack)?String(er.stack):'');" +
            "}}catch(e){}return false;};" +
            "window.addEventListener('unhandledrejection',function(ev){try{var r=ev.reason;" +
            "var msg=(r&&r.message)?r.message:String(r);var st=(r&&r.stack)?String(r.stack):'';" +
            "if(window.CodeHubNative&&CodeHubNative.reportJsError){" +
            "CodeHubNative.reportJsError('UnhandledRejection: '+msg,location.href,'0','0',st);" +
            "}}catch(e){}});}";
        view.loadUrl(js);
    }

    // ── INTENT FROM NOTIFICATION / DEEP LINK / SHARE ────────
    private void handleIntent(Intent intent) {
        if (intent == null) return;

        if (intent.getBooleanExtra(EXTRA_OPEN_SELF_UPDATE_INSTALLER, false)) {
            intent.removeExtra(EXTRA_OPEN_SELF_UPDATE_INSTALLER);
            if (!NativeStoreApkInstaller.launchUserInstall(this, AppUpdateChecker.SELF_UPDATE_ID)) {
                Toast.makeText(this, "El APK verificado ya no está disponible. Inicia otra vez la actualización.", Toast.LENGTH_LONG).show();
            }
            return;
        }

        if (intent.getBooleanExtra("open_weather_native", false)) {
            openNativeWeather();
            return;
        }

        // Share target nativo (ACTION_SEND, text/plain): si lo que compartió
        // otra app contiene una URL de CodeHub, se abre aquí; si es texto
        // suelto, se reenvía a la web para que la procese (búsqueda/chat).
        if (Intent.ACTION_SEND.equals(intent.getAction()) && "text/plain".equals(intent.getType())) {
            String shared = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (shared != null && !shared.isEmpty()) {
                final String trimmed = shared.trim();
                String url = extractCodeHubUrl(trimmed);
                if (url != null && !url.isEmpty()) {
                    openWebUrl(url);
                    return;
                }
                // Texto (no URL) → se deja en la web vía bridge para search/chat.
                pendingSharedText = trimmed;
                openWebUrl(APP_URL);
                return;
            }
            return;
        }

        String nativeTarget = intent.getStringExtra("open_native");
        if (nativeTarget != null) {
            intent.removeExtra("open_native");
            switch (nativeTarget) {
                case "jarvis": openNativeCopilot(); break;
                case "weather": openNativeWeather(); break;
                case "myapps": openNativeMyApps(); break;
                case "store": openNativeStore(); break;
                case "codebeat": openNativeCodeBeat(); break;
                case "codestream": openNativeCodeStream(); break;
                case "codesu": openNativeCodeSu(); break;
                case "profile": openNativeProfile(); break;
                default: break;
            }
            return;
        }

        String url = intent.getStringExtra("open_url");
        // Deep link: la app se abrió/levantó con un enlace del dominio
        // (ACTION_VIEW + data https/http de wilson360-labs.vercel.app).
        if (url == null && intent.getData() != null && Intent.ACTION_VIEW.equals(intent.getAction())) {
            url = intent.getData().toString();
        }
        if (url != null && !url.isEmpty() && isAllowedUrl(url)) {
            if (url.contains("#weather-section")) {
                openNativeWeather();
                return;
            }
            openWebUrl(url);
        }
    }

    /** Busca la primera URL http(s) del texto compartido que pertenezca a
     *  CodeHub (host exacto). Devuelve null si no hay ninguna permitida. */
    private String extractCodeHubUrl(String text) {
        try {
            String[] parts = text.split("\\s+");
            for (String p : parts) {
                String clean = p.trim().replaceAll("[.,;:!?)]+$", "");
                if (clean.startsWith("http://") || clean.startsWith("https://")) {
                    if (isAllowedUrl(clean)) return clean;
                    return null; // hay URL, pero no es de CodeHub → no abrir
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** Solo se permiten URLs del dominio propio (http/https). Todo lo demás
     *  se ignora: evita cargar páginas arbitrarias viajadas por el intent. */
    private boolean isAllowedUrl(String url) {
        if (url == null) return false;
        try {
            Uri uri = Uri.parse(url.trim());
            String scheme = uri.getScheme();
            if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) return false;
            String host = uri.getHost();
            if (host == null) return false;
            // Frontera exacta de host: "wilson360-labs.vercel.app.evil.com" no pasa
            return "wilson360-labs.vercel.app".equalsIgnoreCase(host);
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    // ── BACK NAVIGATION ─────────────────────────────────────────
    // Back follows the visible screen; leaving from home requires explicit confirmation.
    @Override
    public void onBackPressed() {
        if (swipeRefreshLayout != null && swipeRefreshLayout.getVisibility() == View.VISIBLE
                && webView != null && webView.getVisibility() == View.VISIBLE && webView.canGoBack()) {
            webView.goBack();
            return;
        }

        if (nativeHome != null && nativeHome.getVisibility() != View.VISIBLE) {
            nativeHome.setVisibility(View.VISIBLE);
            if (webView != null) webView.setVisibility(View.GONE);
            if (swipeRefreshLayout != null) swipeRefreshLayout.setVisibility(View.GONE);
            return;
        }

        new CodeSuDialog(this)
            .title("¿Salir de CodeHub?")
            .message("Puedes seguir explorando la tienda, tus apps y el resto de CodeHub.")
            .primary("Salir", this::finish)
            .secondary("Seguir aquí", null)
            .show();
    }
    // ── LIFECYCLE ───────────────────────────────────────────────
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == NATIVE_PROFILE_REQUEST && resultCode == RESULT_FIRST_USER) {
            startActivityForResult(new Intent(this, NativeAuthActivity.class), NATIVE_AUTH_REQUEST);
            return;
        }
        if (requestCode == NATIVE_AUTH_REQUEST && resultCode == RESULT_OK) {
            openNativeProfile();
            return;
        }
        if (requestCode == NATIVE_PROFILE_REQUEST && resultCode == NativeProfileActivity.RESULT_LOGGED_OUT) {
            clearWebAuthSession();
            return;
        }
        if ((requestCode == NATIVE_STORE_REQUEST || requestCode == NATIVE_MY_APPS_REQUEST)
                && resultCode == RESULT_OK && data != null) {
            String apkUrl = data.getStringExtra(NativeStoreActivity.EXTRA_APK_URL);
            String appId = data.getStringExtra(NativeStoreActivity.EXTRA_APP_ID);
            if (bridge != null && apkUrl != null && appId != null) {
                String packageName = data.getStringExtra(NativeStoreActivity.EXTRA_PACKAGE_NAME);
                boolean preferSilent = data.getBooleanExtra(NativeMyAppsActivity.EXTRA_PREFER_SILENT, false);
                bridge.downloadAndInstallStoreApk(apkUrl, appId, packageName, preferSilent, "CodeHubNativeStoreInstallResult");
                Toast.makeText(this, "Descargando " + appId + "…", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        // Respaldo 1-tap — archivo JSON de configuración elegido con
        // ACTION_OPEN_DOCUMENT (CodeHubBridge.pickBackupFile).
        if (requestCode == BACKUP_IMPORT_REQUEST) {
            Uri picked = (resultCode == RESULT_OK && data != null) ? data.getData() : null;
            try {
                if (bridge != null) bridge.onBackupFilePicked(picked);
            } catch (Exception ignored) {}
            return;
        }
        if (requestCode == FILE_CHOOSER_REQUEST && fileUploadCallback != null) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null && data.getDataString() != null) {
                results = new Uri[]{Uri.parse(data.getDataString())};
            }
            fileUploadCallback.onReceiveValue(results);
            fileUploadCallback = null;
        }
    }

    private void openNativeStore() {
        try {
            startActivityForResult(new Intent(this, NativeStoreActivity.class), NATIVE_STORE_REQUEST);
        } catch (Exception e) {
            openWebUrl(APP_URL + "/pages/tienda.html");
        }
    }

    private void openNativeMyApps() {
        try {
            startActivityForResult(new Intent(this, NativeMyAppsActivity.class), NATIVE_MY_APPS_REQUEST);
        } catch (Exception e) {
            openWebUrl(APP_URL + "/opensource#my-apps-section");
        }
    }

    private void openNativeCodeBeat() {
        try {
            MusicSessionBridge.onPlayerOpened();
        } catch (Throwable ignored) {}
        try {
            dev.brahmkshatriya.echo.EchoBoot.start(this);
        } catch (Throwable t) {
            android.util.Log.e("CodeHub", "Echo no arrancó desde inicio nativo", t);
        }
        if (dev.brahmkshatriya.echo.EchoBoot.isReady()) {
            try {
                startActivity(new Intent(this, dev.brahmkshatriya.echo.EchoBoot.mainActivity(this)));
                return;
            } catch (Exception ignored) {}
        }
        startActivity(new Intent(this, com.codehub.app.music.ui.MusicPlayerActivity.class));
    }

    private void openNativeCodeStream() {
        try {
            startActivity(new Intent(this, com.tensei.ytxtube.MainActivity.class));
        } catch (Exception e) {
            android.util.Log.e("CodeHub", "No se pudo abrir CodeStream", e);
            android.widget.Toast.makeText(this, "CodeStream no pudo iniciarse.", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /** Open the Kotlin JARVIS screen and reuse the current WebView auth session when present. */
    private void openNativeCopilot() {
        launchNativeWithAccountSession(NativeAiChatActivity.class, NATIVE_COPILOT_REQUEST);
    }

    private void openNativeProfile() {
        launchNativeWithAccountSession(NativeProfileActivity.class, NATIVE_PROFILE_REQUEST);
    }

    private void openNativeWeather() {
        try {
            if (nativeHome != null) nativeHome.setVisibility(View.VISIBLE);
            if (webView != null) webView.setVisibility(View.GONE);
            if (swipeRefreshLayout != null) swipeRefreshLayout.setVisibility(View.GONE);
            releaseWebView();
            startActivity(new Intent(this, NativeWeatherActivity.class));
        }
        catch (Exception e) {
            android.util.Log.e("CodeHub", "No se pudo abrir Clima nativo", e);
            Toast.makeText(this, "Clima no pudo iniciarse.", Toast.LENGTH_SHORT).show();
        }
    }

    private void openNativeCodeSu() {
        try {
            startActivity(new Intent(this, com.codehub.app.codesu.MainActivity.class));
        } catch (Exception e) {
            android.util.Log.e("CodeHub", "No se pudo abrir CodeSu", e);
            android.widget.Toast.makeText(this, "CodeSu no pudo iniciarse.", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void showUpdatesFeedback(String title, String message, boolean retry) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(updateDp(22), updateDp(20), updateDp(22), updateDp(16));
        panel.setBackground(updateShape(0xFF111512, 0xFF52D486));

        TextView heading = new TextView(this);
        heading.setText(title);
        heading.setTextColor(Color.WHITE);
        heading.setTextSize(19);
        heading.setTypeface(null, android.graphics.Typeface.BOLD);
        panel.addView(heading, new LinearLayout.LayoutParams(-1, -2));

        TextView detail = new TextView(this);
        detail.setText(message);
        detail.setTextColor(Color.WHITE);
        detail.setTextSize(14);
        detail.setLineSpacing(updateDp(3), 1f);
        panel.addView(detail, new LinearLayout.LayoutParams(-1, -2) {{ topMargin = updateDp(8); }});

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        Button close = new Button(this);
        close.setText("Cerrar");
        close.setAllCaps(false);
        close.setTextColor(0xFF52D486);
        close.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        actions.addView(close);
        if (retry) {
            Button again = new Button(this);
            again.setText("Reintentar");
            again.setAllCaps(false);
            again.setTextColor(Color.WHITE);
            again.setBackgroundTintList(ColorStateList.valueOf(0xFF167A49));
            actions.addView(again, new LinearLayout.LayoutParams(-2, -2) {{ leftMargin = updateDp(8); }});
        }
        panel.addView(actions, new LinearLayout.LayoutParams(-1, -2) {{ topMargin = updateDp(14); }});

        AlertDialog dialog = new AlertDialog.Builder(this).setView(panel).create();
        close.setOnClickListener(v -> dialog.dismiss());
        if (retry) {
            Button again = (Button) actions.getChildAt(1);
            again.setOnClickListener(v -> { dialog.dismiss(); openUpdates(); });
        }
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            dialog.getWindow().setLayout(Math.min(getResources().getDisplayMetrics().widthPixels - updateDp(40), updateDp(440)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    /** Comprueba releases desde CodeHub, sin entrar en CodeSu. */
    private void openUpdates() {
        try {
            LinearLayout content = new LinearLayout(this);
            content.setGravity(Gravity.CENTER_VERTICAL);
            content.setOrientation(LinearLayout.HORIZONTAL);
            int pad = updateDp(20);
            content.setPadding(pad, pad, pad, pad);
            android.widget.ProgressBar progress = new android.widget.ProgressBar(this);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                progress.setIndeterminateTintList(ColorStateList.valueOf(0xFF52D486));
            }
            content.addView(progress, new LinearLayout.LayoutParams(updateDp(28), updateDp(28)));
            TextView message = new TextView(this);
            message.setText("Buscando actualizaciones de CodeHub…");
            message.setTextSize(15);
            message.setTextColor(Color.WHITE);
            message.setPadding(updateDp(16), 0, 0, 0);
            content.addView(message, new LinearLayout.LayoutParams(0, -2, 1f));
            AlertDialog checking = new AlertDialog.Builder(this).setView(content).setCancelable(false).create();
            content.setBackground(updateShape(0xFF111512, 0xFF52D486));
            checking.show();
            if (checking.getWindow() != null) {
                checking.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
                checking.getWindow().setLayout(Math.min(getResources().getDisplayMetrics().widthPixels - updateDp(40), updateDp(440)),
                        ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            new Thread(() -> {
                String status = AppUpdateChecker.checkStatus(this);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (checking.isShowing()) checking.dismiss();
                    try {
                        org.json.JSONObject result = new org.json.JSONObject(status);
                        if (result.optBoolean("ok") && result.optBoolean("hasUpdate")) {
                            AppUpdateChecker.UpdateInfo previous = pendingAppUpdate;
                            AppUpdateChecker.checkNow(this, () -> {
                                if (pendingAppUpdate == previous
                                        && (updateDialog == null || !updateDialog.isShowing())) {
                                    showUpdatesFeedback("No se pudo abrir la actualización",
                                            "La versión aparece disponible, pero no se pudo cargar su descarga. Reintenta en unos segundos.", true);
                                }
                            });
                            return;
                        }
                        String detail = result.optString("message", "No se recibió respuesta del servidor de versiones.");
                        showUpdatesFeedback(result.optBoolean("ok")
                                ? "CodeHub está actualizado" : "No se pudo comprobar",
                                detail, !result.optBoolean("ok"));
                    } catch (org.json.JSONException error) {
                        showUpdatesFeedback("No se pudo comprobar",
                                "La respuesta del servidor de actualizaciones no se pudo leer.", true);
                    }
                });
            }, "codehub-updates-manual-check").start();
        } catch (Exception e) {
            crashLog("updates", e);
            android.widget.Toast.makeText(this, "No se pudo comprobar Actualizaciones.", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void showShortcutEditor() {
        final List<HomeShortcuts.Option> options = HomeShortcuts.options();
        final Set<String> currentIds = new HashSet<>();
        for (HomeShortcuts.Option option : HomeShortcuts.selected(this)) currentIds.add(option.id);

        final boolean[] checked = new boolean[options.size()];
        for (int i = 0; i < options.size(); i++) {
            checked[i] = currentIds.contains(options.get(i).id);
        }

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < options.size(); i++) {
            final int index = i;
            CheckBox row = new CheckBox(this);
            row.setText(options.get(i).shortLabel);
            row.setChecked(checked[i]);
            row.setOnCheckedChangeListener((button, isChecked) -> {
                checked[index] = isChecked;
                if (!isChecked) return;
                int count = 0;
                for (boolean value : checked) if (value) count++;
                if (count > HomeShortcuts.MAX) {
                    checked[index] = false;
                    row.setChecked(false);
                    Toast.makeText(this, "Máximo 4 atajos.", Toast.LENGTH_SHORT).show();
                }
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            list.addView(row, params);
        }

        new CodeSuDialog(this)
            .title("Atajos del icono")
            .message("Elige hasta 4 destinos. Se aplican al mantener presionado el icono de CodeHub.")
            .content(list)
            .primary("Guardar", () -> {
                List<HomeShortcuts.Option> chosen = new ArrayList<>();
                for (int i = 0; i < options.size(); i++) {
                    if (checked[i]) chosen.add(options.get(i));
                }
                if (chosen.isEmpty()) {
                    Toast.makeText(this, "Elige al menos un atajo.", Toast.LENGTH_SHORT).show();
                    return;
                }
                HomeShortcuts.save(this, chosen);
                HomeShortcuts.apply(this);
                Toast.makeText(this, "Atajos actualizados.", Toast.LENGTH_SHORT).show();
            })
            .secondary("Cancelar", null)
            .show();
    }

    private void confirmForceStopApp() {
        boolean shizukuReady = false;
        try { shizukuReady = ShizukuInstaller.isReady(); } catch (Throwable ignored) {}
        if (shizukuReady) {
            new CodeSuDialog(this)
                .title("Forzar cierre de CodeHub")
                .message("El motor de permisos está activo. CodeHub se cerrará directamente y se detendrán sus servicios en segundo plano. Volverán a activarse cuando abras CodeHub de nuevo.")
                .danger("Cerrar ahora", this::forceStopSelfWithShizuku)
                .secondary("Cancelar", null)
                .show();
            return;
        }
        new CodeSuDialog(this)
            .icon(com.codehub.app.codesu.R.drawable.codesu_ic_info)
            .title("Forzar cierre de CodeHub")
            .message("Android no permite que una app se fuerce a sí misma sin privilegios. Se abrirá Información de la app; toca “Forzar detención” allí. Si activas CodeService, CodeHub podrá cerrarse directamente.")
            .primary("Abrir ajustes", this::openAppDetailsForForceStop)
            .secondary("Cancelar", null)
            .show();
    }

    private void forceStopSelfWithShizuku() {
        final String pkg = getPackageName();
        releaseWebView();
        new Thread(() -> {
            try {
                SystemCleaner.INSTANCE.killAppsSync(java.util.Collections.singletonList(pkg));
            } catch (Throwable t) {
                android.util.Log.w("CodeHub", "Shizuku force-stop failed", t);
            }
            try { Thread.sleep(700); } catch (InterruptedException ignored) {}
            runOnUiThread(() -> {
                Toast.makeText(this, "CodeService no pudo cerrar la app. Abriendo ajustes...", Toast.LENGTH_LONG).show();
                openAppDetailsForForceStop();
            });
        }, "ch-force-stop").start();
    }

    private void openAppDetailsForForceStop() {
        Intent settings = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:" + getPackageName()));
        try {
            startActivity(settings);
            releaseWebView();
            finish();
        } catch (Exception e) {
            android.util.Log.e("CodeHub", "No se pudo abrir Información de la app", e);
            Toast.makeText(this, "Abre Ajustes > Aplicaciones > CodeHub para forzar el cierre.", Toast.LENGTH_LONG).show();
        }
    }

    /** Libera el renderer antes de salir; las secciones web se crean bajo demanda. */
    private void releaseWebView() {
        if (bridge != null) {
            try { bridge.musicDetach(); } catch (Throwable ignored) {}
        }
        if (pendingWebPermissionRequest != null) {
            try { pendingWebPermissionRequest.deny(); } catch (IllegalStateException ignored) {}
            pendingWebPermissionRequest = null;
        }
        if (fileUploadCallback != null) {
            try { fileUploadCallback.onReceiveValue(null); } catch (Throwable ignored) {}
            fileUploadCallback = null;
        }
        WebView old = webView;
        webView = null;
        bridge = null;
        pendingWebUrl = null;
        webViewInitScheduled = false;
        if (old != null) {
            try { old.stopLoading(); } catch (Throwable ignored) {}
            if (old.getParent() instanceof ViewGroup) {
                ((ViewGroup) old.getParent()).removeView(old);
            }
            try { old.removeAllViews(); } catch (Throwable ignored) {}
            try { old.destroy(); } catch (Throwable ignored) {}
        }
    }

    private void syncNativeSessionToWebView(WebView view) {
        if (view == null || view.getUrl() == null) return;
        String host = Uri.parse(view.getUrl()).getHost();
        if (!"wilson360-labs.vercel.app".equalsIgnoreCase(host)) return;
        String serialized = NativeAuthSessionStore.webSession(this);
        if (serialized == null) return;
        String quoted = org.json.JSONObject.quote(serialized);
        String script = "(function(){try{var raw=" + quoted + ";var next=JSON.parse(raw);" +
                "var old=JSON.parse(sessionStorage.getItem('ch_auth_session')||localStorage.getItem('ch_auth_session')||'null');" +
                "if(next.direct&&next.direct_secret){var d={id:next.id,secret:next.direct_secret," +
                "name:(next.user&&next.user.name)||'Usuario CodeHub',createdAt:(next.user&&next.user.created_at)||''};" +
                "localStorage.setItem('ch_direct_account',JSON.stringify(d));}" +
                "if(old&&old.token===next.token&&(!!old.direct)===(!!next.direct))return false;sessionStorage.setItem('ch_auth_session',raw);" +
                "localStorage.removeItem('ch_auth_session');return true;}catch(e){return false;}})()";
        view.evaluateJavascript(script, changed -> {
            if ("true".equals(changed)) view.postDelayed(view::reload, 80);
        });
    }

    private void clearWebAuthSession() {
        if (webView == null || webView.getUrl() == null) return;
        String host = Uri.parse(webView.getUrl()).getHost();
        if (!"wilson360-labs.vercel.app".equalsIgnoreCase(host)) return;
        webView.evaluateJavascript("(function(){try{sessionStorage.removeItem('ch_auth_session');" +
                "localStorage.removeItem('ch_auth_session');location.reload();return true;}catch(e){return false;}})()", null);
    }

    private void launchNativeWithAccountSession(Class<?> activityClass, int requestCode) {
        NativeAuthSessionStore.refreshIfNeeded(this, token -> runOnUiThread(() -> {
            if (token != null && !token.isEmpty()) {
                Intent intent = new Intent(this, activityClass);
                intent.putExtra(NativeAiChatActivity.EXTRA_AUTH_TOKEN, token);
                String accountId = NativeAuthSessionStore.accountId(this);
                if (accountId.isEmpty()) accountId = NativeAuthSessionStore.accountIdForToken(token);
                if (!accountId.isEmpty()) intent.putExtra(NativeAiChatActivity.EXTRA_AUTH_ACCOUNT_ID, accountId);
                startActivityForResult(intent, requestCode);
            } else launchNativeWithWebSession(activityClass, requestCode);
        }));
    }

    private void launchNativeWithWebSession(Class<?> activityClass, int requestCode) {
        Runnable launchGuest = () -> startActivityForResult(
                new Intent(this, activityClass), requestCode);
        if (webView == null || webView.getUrl() == null) {
            launchGuest.run();
            return;
        }
        String host = Uri.parse(webView.getUrl()).getHost();
        if (host == null || !("wilson360-labs.vercel.app".equalsIgnoreCase(host)
                || "www.wilson360-labs.vercel.app".equalsIgnoreCase(host))) {
            launchGuest.run();
            return;
        }
        webView.evaluateJavascript("(function(){try{var s=JSON.parse(sessionStorage.getItem('ch_auth_session')||localStorage.getItem('ch_auth_session')||'null');return {token:s&&s.token?s.token:'',accountId:s&&s.user&&s.user.id?s.user.id:(s&&s.id?s.id:'')}}catch(e){return {token:'',accountId:''}}})()", value -> {
            String token = "";
            String accountId = "";
            try {
                Object parsed = new org.json.JSONTokener(value == null ? "{}" : value).nextValue();
                if (parsed instanceof org.json.JSONObject) {
                    org.json.JSONObject session = (org.json.JSONObject) parsed;
                    token = session.optString("token");
                    accountId = session.optString("accountId");
                }
            } catch (Exception ignored) {}
            if (accountId.isEmpty()) accountId = NativeAuthSessionStore.accountId(this);
            if (accountId.isEmpty()) accountId = NativeAuthSessionStore.accountIdForToken(token);
            Intent intent = new Intent(this, activityClass);
            if (!token.isEmpty()) intent.putExtra(NativeAiChatActivity.EXTRA_AUTH_TOKEN, token);
            if (!accountId.isEmpty()) intent.putExtra(NativeAiChatActivity.EXTRA_AUTH_ACCOUNT_ID, accountId);
            startActivityForResult(intent, requestCode);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (appUpdateAwaitingConfirmation && pendingAppUpdate != null) {
            appUpdateAwaitingConfirmation = false;
            long installedCode = AppUpdateChecker.localVersionCode(this);
            if (pendingAppUpdate.versionCode > 0 && installedCode >= pendingAppUpdate.versionCode) {
                dismissUpdateDialog();
                boolean byShizuku = getSharedPreferences(AppUpdateChecker.PREFS, MODE_PRIVATE)
                        .getBoolean(AppUpdateChecker.PREF_SELF_UPDATE_SHIZUKU, false);
                clearPendingSelfUpdate();
                Toast.makeText(this, isEnglishDevice()
                    ? "CodeHub " + pendingAppUpdate.version + " installed" + (byShizuku ? " with the permission engine." : ".")
                    : "CodeHub " + pendingAppUpdate.version + " instalado" + (byShizuku ? " con el motor de permisos." : "."), Toast.LENGTH_LONG).show();
            } else {
                clearPendingSelfUpdate();
                if (pendingAppUpdate.required) {
                    updateDialogShownFor = "";
                    showUpdateDialog(pendingAppUpdate, lastChangelogText, true);
                } else {
                    onAppUpdateAvailable(pendingAppUpdate);
                }
            }
        }
        maybeShowCompletedSelfUpdate();
        try { if (nativeHome != null) nativeHome.refreshActivitySummary(); } catch (Throwable ignored) {}
        try { if (nativeHome != null) nativeHome.refreshPrivacyStatus(); } catch (Throwable ignored) {}
        if (webView != null) webView.onResume();
        UnityAdsManager.onActivityResume(this);
        injectNativeFlags(webView);
        syncNativeSessionToWebView(webView);
        // Re-verificar Shizuku al volver a la app: si el usuario acaba de
        // conceder el permiso (diálogo in-app o app Shizuku), el panel web
        // recibe el estado en vivo sin recargar la página.
        try { if (bridge != null) bridge.pushShizukuState(); } catch (Throwable ignored) {}
        // Control de música flotante: escuchar la sesión de medios solo
        // mientras la WebView está en pantalla.
        try { if (bridge != null) bridge.musicAttach(); } catch (Throwable ignored) {}
        // Chequeo de actualización también al volver del segundo plano (el
        // cold-start de.onCreate no ocurre si la app sigue viva en recientes):
        // AppUpdateChecker tiene throttle interno y decide si toca chequear.
        try { AppUpdateChecker.checkIfDue(this); } catch (Throwable t) { crashLog("updateCheckResume", t); }
    }

    @Override
    protected void onPostResume() {
        super.onPostResume();
        // La Activity ya esta visible; iniciar aqui evita hacerlo desde
        // onCreate o desde un receiver de arranque en segundo plano.
        try { startQuakeDetector(); } catch (Throwable t) { crashLog("quakeDetector", t); }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (webView != null) webView.onPause();
        UnityAdsManager.onActivityPause();
        // Sin WebView en primer plano no se empuja estado de reproducción.
        try { if (bridge != null) bridge.musicDetach(); } catch (Throwable ignored) {}
    }

    @Override
    protected void onDestroy() {
        if (pendingWebPermissionRequest != null) {
            try { pendingWebPermissionRequest.deny(); } catch (IllegalStateException ignored) {}
            pendingWebPermissionRequest = null;
        }
        if (webView != null) webView.destroy();
        UnityAdsManager.release();
        super.onDestroy();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        // Bajo presion de memoria libera la cache de disco del WebView; el
        // service worker y los recursos de la pagina se revalidan solos, asi
        // que el cambio es transparente para el usuario.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE && webView != null) {
            webView.clearCache(false);
        }
    }

    // ── OFFLINE FALLBACK ─────────────────────────────────────────
    private void showOfflineFallback(WebView view) {
        if (view == null) return;
        if (nativeSplash != null) nativeSplash.dismiss();
        String offlineHtml = "<!DOCTYPE html><html lang='es'><head><meta charset='utf-8'>" +
            "<meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no'>" +
            "<title>Sin conexión — CodeHub</title>" +
            "<style>" +
            "* { box-sizing: border-box; margin: 0; padding: 0; }" +
            "body { background: #080810; color: #f0f0f5; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; display: flex; flex-direction: column; align-items: center; justify-content: center; min-height: 100vh; padding: 2rem; text-align: center; }" +
            ".card { background: #12121e; border: 1px solid rgba(255,255,255,0.08); border-radius: 20px; padding: 2.2rem 1.8rem; max-width: 360px; width: 100%; box-shadow: 0 16px 40px rgba(0,0,0,0.6); }" +
            ".icon { font-size: 3.2rem; margin-bottom: 1rem; }" +
            "h1 { font-size: 1.35rem; font-weight: 700; margin-bottom: 0.6rem; color: #fff; }" +
            "p { font-size: 0.88rem; color: #9a9ab2; line-height: 1.55; margin-bottom: 1.6rem; }" +
            "button { width: 100%; background: linear-gradient(135deg, #6366f1, #4f46e5); color: #fff; border: none; padding: 0.85rem 1.4rem; border-radius: 12px; font-size: 0.95rem; font-weight: 600; cursor: pointer; box-shadow: 0 4px 14px rgba(99,102,241,0.4); }" +
            "button:active { transform: scale(0.98); opacity: 0.9; }" +
            "</style></head>" +
            "<body><div class='card'>" +
            "<div class='icon'>📡</div>" +
            "<h1>Sin conexión a internet</h1>" +
            "<p>No se pudo cargar CodeHub. Comprueba tu conexión Wi-Fi o datos móviles e inténtalo de nuevo.</p>" +
            "<button onclick=\"location.href='" + APP_URL + "'\">🔄 Reintentar conexión</button>" +
            "</div></body></html>";
        view.loadDataWithBaseURL(APP_URL, offlineHtml, "text/html", "UTF-8", null);
    }
}
