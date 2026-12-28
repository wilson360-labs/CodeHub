package com.codehub.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;
import com.google.firebase.appcheck.FirebaseAppCheck;
import com.google.android.gms.tasks.Tasks;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Actualización de CodeHub, 100% NATIVA (dentro del APK).
 *
 * - La web/PWA no participa: la disponibilidad aparece en la portada Kotlin.
 * - Habla directo con GitHub Releases del repo (tag con versión, secuencia y SHA).
 * - Se selecciona el APK de la ABI del dispositivo; se acepta el asset
 *   universal firmado como compatibilidad para equipos no ARM.
 *   Con el criterio viejo (cualquier asset *.apk),
 *   una release de extensión (youtube-music-codebeat.eapk) terminaba en
 *   ".apk" y se hacía pasar por actualización de CodeHub — esto elimina
 *   ese bug de raíz.
 * - Las notas se limpian antes de mostrarse: jamás se muestran enlaces
 *   al repo (Full Changelog / compare) ni sintaxis Markdown.
 * - La portada nativa recibe el release y su botón delega la descarga y
 *   validación al instalador común de la CodeHub Store.
 *
 * Uso: AppUpdateChecker.checkIfDue(activity);  // en MainActivity.onCreate Y onResume
 */
public class AppUpdateChecker {

    private static final String TAG = "CodeHubUpdater";
    private static final String GITHUB_OWNER = "wilson360-labs";
    private static final String GITHUB_REPO  = "CodeHub";
    private static final String RELEASES_LATEST_URL =
        "https://api.github.com/repos/" + GITHUB_OWNER + "/" + GITHUB_REPO + "/releases/latest";
    private static final String UPDATE_POLICY_URL =
        "https://codehub-backend.tail3316ae.ts.net/api/mobile/policy";
    private static final String CHANGELOG_URL =
        "https://codehub-backend.tail3316ae.ts.net/api/changelog";

    private static final String APK_ASSET_NAME = "app-release-signed.apk";
    private static final String APK_ARM64_ASSET_NAME = "app-release-arm64-v8a.apk";
    private static final String APK_ARMV7_ASSET_NAME = "app-release-armeabi-v7a.apk";
    private static final String APK_X86_64_ASSET_NAME = "app-release-x86_64.apk";
    private static final String APK_X86_ASSET_NAME = "app-release-x86.apk";

    public static final String SELF_UPDATE_ID = "codehub-self-update";
    public static final String PREFS = "codehub";
    public static final String PREF_UPDATE_PENDING = "self_update_pending";
    public static final String PREF_UPDATE_PENDING_AT = "self_update_pending_at";
    public static final String PREF_UPDATE_PENDING_CODE = "self_update_pending_code";
    public static final String PREF_UPDATE_PENDING_VERSION = "self_update_pending_version";
    public static final String PREF_UPDATE_PENDING_BUILD = "self_update_pending_build";
    public static final String PREF_SELF_UPDATE_SHIZUKU = "self_update_shizuku";
    public static final String PREF_SELF_UPDATE_RESTARTED = "self_update_restarted";
    private static final String PREF_AVAILABLE_VERSION = "app_update_available_version";
    private static final String PREF_AVAILABLE_BUILD = "app_update_available_build";
    private static final String PREF_AVAILABLE_URL = "app_update_available_url";
    private static final String PREF_AVAILABLE_SHA256 = "app_update_available_sha256";
    private static final String PREF_AVAILABLE_CODE = "app_update_available_code";
    private static final String PREF_LAST_CHECK = "update_last_check_ts";
    private static final String PREF_LAST_POLICY_CHECK = "update_policy_last_check_ts";
    private static final long POLICY_CHECK_INTERVAL_MS = 15L * 60 * 1000;
    private static final long AUTO_CHECK_DEBOUNCE_MS = 3_000L;
    private static final Object AUTO_CHECK_LOCK = new Object();
    private static boolean autoCheckInFlight;
    private static long lastAutoCheckElapsedMs;

    /**
     * Consulta releases al abrir o volver a CodeHub. onCreate y el onResume
     * inmediato se deduplican, y el bloqueo evita peticiones paralelas.
     */
    public static void checkIfDue(final MainActivity activity) {
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        checkPolicyIfDue(activity, prefs);
        long elapsed = SystemClock.elapsedRealtime();
        synchronized (AUTO_CHECK_LOCK) {
            if (autoCheckInFlight || (lastAutoCheckElapsedMs > 0
                    && elapsed - lastAutoCheckElapsedMs < AUTO_CHECK_DEBOUNCE_MS)) {
                showCachedBanner(activity);
                return;
            }
            autoCheckInFlight = true;
            lastAutoCheckElapsedMs = elapsed;
        }
        checkNow(activity, -1L, () -> {
            synchronized (AUTO_CHECK_LOCK) {
                autoCheckInFlight = false;
            }
        });
    }

    /** Version ya detectada como nueva, para el resumen de Inicio. */
    public static String cachedAvailableVersion(final Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(PREF_AVAILABLE_VERSION, null);
    }

    /**
     * Chequeo de diagnostico: devuelve un JSON con el estado (sin throttle,
     * sin dialogo). Usado por el boton "Verificar actualizacion".
     */
    public static String checkStatus(final Context context) {
        org.json.JSONObject out = new org.json.JSONObject();
        try {
            org.json.JSONObject release = fetchLatestRelease();
            if (release == null) {
                out.put("ok", false);
                out.put("reason", "network");
                out.put("message", "No se pudo conectar a GitHub (red o bloqueo)");
                return out.toString();
            }
            String tag = release.optString("tag_name", "");
            String remote = normalizeVersion(tag);
            if (remote.isEmpty()) {
                out.put("ok", false);
                out.put("reason", "parse");
                out.put("message", "No se pudo leer la version remota: " + tag);
                return out.toString();
            }
            if (!isCodeHubUpdateRelease(release)) {
                out.put("ok", false);
                out.put("reason", "no_asset");
                out.put("message", "La release " + tag + " no contiene un APK compatible con " + preferredAssetName());
                return out.toString();
            }
            String local = "0";
            try {
                local = context.getPackageManager()
                        .getPackageInfo(context.getPackageName(), 0).versionName;
            } catch (Exception ignored) {}
            long remoteCode = releaseVersionCode(release);
            long localCode = localVersionCode(context);
            boolean hasUpdate = isNewerBuild(remote, remoteCode, local, localCode);
            out.put("ok", true);
            out.put("remote", remote);
            out.put("local", local);
            out.put("remoteVersionCode", remoteCode);
            out.put("localVersionCode", localCode);
            out.put("build", releaseBuildLabel(release));
            out.put("abi", preferredAssetName());
            out.put("sha256", findApkAssetSha256(release));
            out.put("hasUpdate", hasUpdate);
            out.put("message", hasUpdate
                    ? ("Actualizacion disponible: v" + remote + " " + releaseBuildLabel(release))
                    : ("Ya tienes la ultima version (v" + local + ")"));
            return out.toString();
        } catch (Throwable t) {
            try { out.put("ok", false); out.put("reason", "error"); out.put("message", String.valueOf(t.getMessage())); } catch (Exception ignored) {}
            return out.toString();
        }
    }

    /** Chequeo inmediato (queda disponible para futuros usos en ajustes). */
    public static void checkNow(final MainActivity activity) {
        checkNow(activity, -1L);
    }

    /** Chequeo manual con finalización en el hilo principal para dar feedback al usuario. */
    public static void checkNow(final MainActivity activity, final Runnable completion) {
        checkNow(activity, -1L, completion == null ? null
                : () -> activity.runOnUiThread(completion));
    }

    private static void checkNow(final MainActivity activity, final long knownMinimumCode) {
        checkNow(activity, knownMinimumCode, null);
    }

    private static void checkNow(final MainActivity activity, final long knownMinimumCode,
                                 final Runnable completion) {
        new Thread(() -> {
            try {
                long minimumSupportedCode = knownMinimumCode >= 0
                        ? knownMinimumCode : fetchMinimumSupportedCode(activity);
                JSONObject release = fetchLatestRelease();
                if (release == null) {
                    Log.i(TAG, "GitHub no contestó; se volverá a consultar al siguiente acceso");
                    return;
                }
                // Se conserva la última respuesta para diagnóstico, sin usarla como throttle.
                SharedPreferences sp = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                sp.edit().putLong(PREF_LAST_CHECK, System.currentTimeMillis()).apply();

                String tag = release.optString("tag_name", "");
                String remoteVersion = normalizeVersion(tag);
                if (remoteVersion.isEmpty()) return;
                if (!isCodeHubUpdateRelease(release)) {
                    Log.i(TAG, "release " + tag + " descartada: no trae " + APK_ASSET_NAME);
                    return;
                }

                String localVersion = "0";
                try {
                    localVersion = activity.getPackageManager()
                        .getPackageInfo(activity.getPackageName(), 0).versionName;
                } catch (Exception ignored) {}

                long remoteCode = releaseVersionCode(release);
                long localCode = localVersionCode(activity);
                if (!isNewerBuild(remoteVersion, remoteCode, localVersion, localCode)) {
                    Log.i(TAG, "sin actualización (local v" + localVersion + " code " + localCode
                            + ", remota v" + remoteVersion + " code " + remoteCode + ")");
                    clearCachedUpdate(activity);
                    activity.runOnUiThread(activity::onAppUpdateUnavailable);
                    return;
                }

                String apkUrl = findApkAssetUrl(release);
                if (apkUrl == null) return;

                String buildLabel = releaseBuildLabel(release);
                String apkSha256 = findApkAssetSha256(release);
                UpdateInfo info = new UpdateInfo(remoteVersion, buildLabel, apkUrl, remoteCode,
                        minimumSupportedCode > 0 && localCode < minimumSupportedCode,
                        formatPublishedDate(release.optString("published_at", "")), apkSha256,
                        release.optString("body", ""));
                cacheUpdate(activity, info);
                activity.runOnUiThread(() -> activity.onAppUpdateAvailable(info));
            } catch (Throwable t) {
                Log.e(TAG, "Error chequeando actualización", t);
            } finally {
                if (completion != null) {
                    completion.run();
                }
            }
        }).start();
    }

    /** Refresca la fecha de corte aparte del chequeo diario de GitHub Releases. */
    private static void checkPolicyIfDue(MainActivity activity, SharedPreferences prefs) {
        long now = System.currentTimeMillis();
        if (now - prefs.getLong(PREF_LAST_POLICY_CHECK, 0L) < POLICY_CHECK_INTERVAL_MS) return;
        prefs.edit().putLong(PREF_LAST_POLICY_CHECK, now).apply();
        new Thread(() -> {
            long minimumCode = fetchMinimumSupportedCode(activity);
            if (minimumCode < 0) return; // error de red/App Check: conservar estado anterior
            long localCode = localVersionCode(activity);
            boolean required = minimumCode > 0 && localCode < minimumCode;
            SharedPreferences current = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String version = current.getString(PREF_AVAILABLE_VERSION, "");
            String build = current.getString(PREF_AVAILABLE_BUILD, "");
            String url = current.getString(PREF_AVAILABLE_URL, "");
            long code = current.getLong(PREF_AVAILABLE_CODE, 0L);
            if (version.isEmpty() || url.isEmpty()) {
                return;
            }
            String localVersion = "0";
            try {
                localVersion = activity.getPackageManager()
                        .getPackageInfo(activity.getPackageName(), 0).versionName;
            } catch (Exception ignored) { }
            if (!required && !isNewerBuild(version, code, localVersion, localCode)) {
                clearCachedUpdate(activity);
                activity.runOnUiThread(activity::onAppUpdateUnavailable);
                return;
            }
            UpdateInfo info = new UpdateInfo(version, build, url, code, required,
                    current.getString("app_update_available_date", ""),
                    current.getString(PREF_AVAILABLE_SHA256, ""));
            cacheUpdate(activity, info);
            activity.runOnUiThread(() -> activity.onAppUpdateAvailable(info));
        }).start();
    }

    /**
     * Lee la política remota con un token App Check. Si Render/Firebase no
     * responde, se falla abierto: una caída del servicio no debe inutilizar
     * CodeHub ni impedir que el updater directo de GitHub siga funcionando.
     */
    private static long fetchMinimumSupportedCode(Context context) {
        HttpURLConnection conn = null;
        try {
            String token = Tasks.await(
                    FirebaseAppCheck.getInstance().getAppCheckToken(false), 12,
                    java.util.concurrent.TimeUnit.SECONDS).getToken();
            if (token == null || token.isEmpty()) return -1L;
            conn = (HttpURLConnection) new URL(UPDATE_POLICY_URL).openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("X-Firebase-AppCheck", token);
            conn.setRequestProperty("X-CodeHub-Client", "android");
            conn.setRequestProperty("X-CodeHub-Version-Code", String.valueOf(localVersionCode(context)));
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            int status = conn.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK && status != 426) return -1L;
            InputStream response = status == HttpURLConnection.HTTP_OK
                    ? conn.getInputStream() : conn.getErrorStream();
            if (response == null) return -1L;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(response, StandardCharsets.UTF_8))) {
                StringBuilder body = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) body.append(line);
                JSONObject json = new JSONObject(body.toString());
                JSONObject policy = json.optJSONObject("policy");
                return policy == null ? -1L : Math.max(0L,
                        policy.optLong("minimumSupportedVersionCode", 0L));
            }
        } catch (Throwable t) {
            Log.i(TAG, "Política remota no disponible; se conserva modo compatible: " + t.getMessage());
            return -1L;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static JSONObject fetchLatestRelease() {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(RELEASES_LATEST_URL);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "CodeHub-Android");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);

            int code = conn.getResponseCode();
            if (code != 200) return null;

            InputStream in = conn.getInputStream();
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
            reader.close();

            return new JSONObject(sb.toString());
        } catch (Exception e) {
            Log.e(TAG, "fetchLatestRelease falló", e);
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Only accept the ABI-specific APK or the exact universal fallback asset. */
    private static boolean isCodeHubUpdateRelease(JSONObject release) {
        JSONArray assets = release.optJSONArray("assets");
        if (assets == null) return false;
        String preferred = preferredAssetName();
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String name = asset.optString("name", "");
            if (preferred.equalsIgnoreCase(name) || APK_ASSET_NAME.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    private static String findApkAssetUrl(JSONObject release) {
        JSONArray assets = release.optJSONArray("assets");
        if (assets == null) return null;
        String preferred = preferredAssetName();
        String universalUrl = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String name = asset.optString("name", "");
            if (preferred.equalsIgnoreCase(name)) {
                return asset.optString("browser_download_url", null);
            }
            if (APK_ASSET_NAME.equalsIgnoreCase(name)) universalUrl = asset.optString("browser_download_url", null);
        }
        return universalUrl;
    }

    /** GitHub's release asset digest is SHA-256 of the exact APK bytes. */
    private static String findApkAssetSha256(JSONObject release) {
        JSONArray assets = release.optJSONArray("assets");
        if (assets == null) return "";
        String preferred = preferredAssetName();
        String universalDigest = "";
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String name = asset.optString("name", "");
            String digest = asset.optString("digest", "").trim();
            if (digest.startsWith("sha256:")) digest = digest.substring("sha256:".length());
            if (!digest.matches("(?i)[0-9a-f]{64}")) digest = "";
            if (preferred.equalsIgnoreCase(name)) return digest.toLowerCase(java.util.Locale.ROOT);
            if (APK_ASSET_NAME.equalsIgnoreCase(name)) universalDigest = digest.toLowerCase(java.util.Locale.ROOT);
        }
        return universalDigest;
    }

    private static String preferredAssetName() {
        for (String abi : Build.SUPPORTED_ABIS) {
            if ("arm64-v8a".equals(abi)) return APK_ARM64_ASSET_NAME;
            if ("armeabi-v7a".equals(abi)) return APK_ARMV7_ASSET_NAME;
            if ("x86_64".equals(abi)) return APK_X86_64_ASSET_NAME;
            if ("x86".equals(abi)) return APK_X86_ASSET_NAME;
        }
        return APK_ASSET_NAME;
    }

    /** Normaliza tags antiguos y nuevos: apk-codehub-v7.59-build2-SHA → 7.59. */
    private static String normalizeVersion(String tag) {
        if (tag == null || tag.isEmpty()) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("(?:^|-)v(\\d+(?:\\.\\d+)+)(?:-|$)")
            .matcher(tag);
        return m.find() ? m.group(1) : "";
    }

    /** Lee el versionCode publicado en el cuerpo de la release; 0 para releases antiguas. */
    private static long releaseVersionCode(JSONObject release) {
        String body = release == null ? "" : release.optString("body", "");
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?im)^\\s*\\*\\*CodeHub-Version-Code:\\*\\*\\s*(\\d+)\\s*$")
                .matcher(body);
        if (!m.find()) return 0L;
        try { return Long.parseLong(m.group(1)); }
        catch (Exception ignored) { return 0L; }
    }

    /** Etiqueta visible y estable para builds que comparten versionName. */
    private static String releaseBuildLabel(JSONObject release) {
        String tag = release == null ? "" : release.optString("tag_name", "");
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)-build(\\d+)-([0-9a-f]{7,40})$")
                .matcher(tag);
        if (m.find()) return "build " + m.group(1) + "/5 · " + m.group(2);
        return "";
    }

    private static String formatPublishedDate(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        try {
            java.util.Date date = null;
            for (String pattern : new String[]{"yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'"}) {
                try {
                    java.text.SimpleDateFormat input = new java.text.SimpleDateFormat(pattern, java.util.Locale.US);
                    input.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                    date = input.parse(raw);
                    if (date != null) break;
                } catch (Exception ignored) { }
            }
            if (date == null) return "";
            String formatted = new java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()).format(date);
            return ("en".equalsIgnoreCase(java.util.Locale.getDefault().getLanguage())
                    ? "Updated " : "Actualizada el ") + formatted;
        } catch (Exception ignored) { return ""; }
    }

    /**
     * Lista de cambios publicada en la web (GET /api/changelog). Alimenta el
     * diálogo y el panel de actualizaciones; no sustituye la validación
     * SHA-256 del APK.
     */
    public static String fetchChangelogText() {
        return fetchChangelogText(false);
    }

    public static String fetchChangelogText(boolean english) {
        return fetchChangelogText(english, null, null);
    }

    /** Loads notes for the exact APK build so an older entry is never shown as current. */
    public static String fetchChangelogText(boolean english, String version, String buildLabel) {
        HttpURLConnection connection = null;
        try {
            String buildTag = "";
            String expectedVersion = "";
            java.util.regex.Matcher buildMatcher = java.util.regex.Pattern
                    .compile("(?i)build\\s*(\\d+)")
                    .matcher(buildLabel == null ? "" : buildLabel);
            if (version != null && !version.trim().isEmpty() && buildMatcher.find()) {
                expectedVersion = "v" + version.trim() + "-build" + buildMatcher.group(1);
                buildTag = "?version=" + java.net.URLEncoder.encode(
                        expectedVersion, "UTF-8");
            }
            connection = (HttpURLConnection) new URL(CHANGELOG_URL + buildTag).openConnection();
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "CodeHub-Android");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(15000);
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) return "";
            StringBuilder response = new StringBuilder();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) response.append(line);
            reader.close();

            JSONArray entries = new JSONObject(response.toString()).optJSONArray("entries");
            if (entries == null || entries.length() == 0) return "";
            if (!expectedVersion.isEmpty()) {
                JSONObject exact = entries.optJSONObject(0);
                if (exact == null || !expectedVersion.equalsIgnoreCase(exact.optString("version", "").trim())) {
                    return "";
                }
            }
            StringBuilder out = new StringBuilder();
            int shown = 0;
            for (int i = 0; i < entries.length() && shown < 3; i++) {
                JSONObject entry = entries.optJSONObject(i);
                if (entry == null) continue;
                String entryVersion = entry.optString("version").trim();
                String title = entry.optString(english ? "title_en" : "title").trim();
                if (english && title.isEmpty()) title = "CodeHub update";
                if (!english && title.isEmpty()) title = entry.optString("title").trim();
                JSONArray changes = entry.optJSONArray("changes");
                JSONArray localizedChanges = english ? entry.optJSONArray("changes_en") : changes;
                if (english && (localizedChanges == null || localizedChanges.length() == 0)) continue;
                if (entryVersion.isEmpty() && title.isEmpty() && localizedChanges == null) continue;
                if (shown > 0) out.append("\n\n");
                out.append("• ").append(entryVersion);
                if (!title.isEmpty()) out.append(" — ").append(title);
                if (localizedChanges == null) localizedChanges = changes;
                if (localizedChanges != null) {
                    for (int j = 0; j < localizedChanges.length() && j < 8; j++) {
                        String change = localizedChanges.optString(j).trim();
                        if (change.isEmpty()) continue;
                        out.append("\n   - ").append(change);
                    }
                }
                shown++;
            }
            return out.toString();
        } catch (Exception e) {
            Log.w(TAG, "No se pudo leer /api/changelog: " + e.getMessage());
            return "";
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    public static final class UpdateInfo {
        public final String version;
        public final String buildLabel;
        public final String apkUrl;
        public final long versionCode;
        public final boolean required;
        public final String publishedDate;
        public final String apkSha256;
        public final String releaseNotes;

        UpdateInfo(String version, String buildLabel, String apkUrl, long versionCode) {
            this(version, buildLabel, apkUrl, versionCode, false);
        }

        UpdateInfo(String version, String buildLabel, String apkUrl, long versionCode, boolean required) {
            this(version, buildLabel, apkUrl, versionCode, required, "");
        }

        UpdateInfo(String version, String buildLabel, String apkUrl, long versionCode, boolean required, String publishedDate) {
            this(version, buildLabel, apkUrl, versionCode, required, publishedDate, "");
        }

        UpdateInfo(String version, String buildLabel, String apkUrl, long versionCode,
                   boolean required, String publishedDate, String apkSha256) {
            this(version, buildLabel, apkUrl, versionCode, required, publishedDate, apkSha256, "");
        }

        UpdateInfo(String version, String buildLabel, String apkUrl, long versionCode,
                   boolean required, String publishedDate, String apkSha256, String releaseNotes) {
            this.version = version;
            this.buildLabel = buildLabel;
            this.apkUrl = apkUrl;
            this.versionCode = versionCode;
            this.required = required;
            this.publishedDate = publishedDate == null ? "" : publishedDate;
            this.apkSha256 = apkSha256 == null ? "" : apkSha256;
            this.releaseNotes = releaseNotes == null ? "" : releaseNotes;
        }
    }

    private static void cacheUpdate(Context context, UpdateInfo info) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(PREF_AVAILABLE_VERSION, info.version)
                .putString(PREF_AVAILABLE_BUILD, info.buildLabel)
                .putString(PREF_AVAILABLE_URL, info.apkUrl)
                .putString(PREF_AVAILABLE_SHA256, info.apkSha256)
                .putString("app_update_available_notes", info.releaseNotes)
                .putString("app_update_available_date", info.publishedDate)
                .putLong(PREF_AVAILABLE_CODE, info.versionCode)
                .putBoolean("app_update_required", info.required)
                .apply();
    }

    private static void clearCachedUpdate(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(PREF_AVAILABLE_VERSION)
                .remove(PREF_AVAILABLE_BUILD)
                .remove(PREF_AVAILABLE_URL)
                .remove(PREF_AVAILABLE_SHA256)
                .remove("app_update_available_notes")
                .remove("app_update_available_date")
                .remove(PREF_AVAILABLE_CODE)
                .remove("app_update_required")
                .apply();
    }

    private static void showCachedBanner(MainActivity activity) {
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String version = prefs.getString(PREF_AVAILABLE_VERSION, "");
        String build = prefs.getString(PREF_AVAILABLE_BUILD, "");
        String url = prefs.getString(PREF_AVAILABLE_URL, "");
        long code = prefs.getLong(PREF_AVAILABLE_CODE, 0L);
        boolean required = prefs.getBoolean("app_update_required", false);
        if (version.isEmpty() || url.isEmpty()) return;

        String localVersion = "0";
        try {
            localVersion = activity.getPackageManager()
                    .getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (Exception ignored) { }
        if (!required && !isNewerBuild(version, code, localVersion, localVersionCode(activity))) {
            clearCachedUpdate(activity);
            activity.runOnUiThread(activity::onAppUpdateUnavailable);
            return;
        }
        UpdateInfo info = new UpdateInfo(version, build, url, code, required,
                prefs.getString("app_update_available_date", ""),
                prefs.getString(PREF_AVAILABLE_SHA256, ""),
                prefs.getString("app_update_available_notes", ""));
        activity.runOnUiThread(() -> activity.onAppUpdateAvailable(info));
    }

    public static long localVersionCode(Context context) {
        try {
            android.content.pm.PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? info.getLongVersionCode() : info.versionCode;
        } catch (Exception ignored) { return 0L; }
    }

    /** Prefiere versionCode para ofrecer builds sucesivos con el mismo versionName. */
    private static boolean isNewerBuild(String remoteVersion, long remoteCode,
                                        String localVersion, long localCode) {
        if (remoteCode > 0 && localCode > 0) return remoteCode > localCode;
        return isNewer(remoteVersion, localVersion);
    }

    /** Compara versiones "1.3.0" vs "1.2.0" numéricamente por segmento. */
    private static boolean isNewer(String remote, String local) {
        String[] r = remote.split("\\.");
        String[] l = local.split("\\.");
        int len = Math.max(r.length, l.length);
        for (int i = 0; i < len; i++) {
            int rv = i < r.length ? parseIntSafe(r[i]) : 0;
            int lv = i < l.length ? parseIntSafe(l[i]) : 0;
            if (rv != lv) return rv > lv;
        }
        return false;
    }

    private static int parseIntSafe(String s) {
        try { return Integer.parseInt(s.replaceAll("[^0-9]", "")); }
        catch (Exception e) { return 0; }
    }

}
