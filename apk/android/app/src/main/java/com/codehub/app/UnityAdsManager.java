package com.codehub.app;

import android.app.Activity;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.Gravity;
import android.widget.FrameLayout;

import com.unity3d.ads.IUnityAdsInitializationListener;
import com.unity3d.ads.IUnityAdsLoadListener;
import com.unity3d.ads.IUnityAdsShowListener;
import com.unity3d.ads.UnityAds;
import com.unity3d.ads.UnityAdsShowOptions;
import com.unity3d.services.banners.BannerErrorInfo;
import com.unity3d.services.banners.BannerView;
import com.unity3d.services.banners.UnityBannerSize;

/**
 * Unity Ads (SDK directo): banners, interstitials y rewarded.
 *
 * El contrato JS `cb(earned, amount, type)` de CodeHubBridge se mantiene, por
 * lo que la web no necesita cambios.
 *
 * Proyecto Unity: GAME_ID 800397583.
 * Placements: BP_Rewarded_Android / BP_Interstitial_Android / BP_Banner_Android.
 *
 * La inicializacion esta condicionada al Consent Mode (UMP): MainActivity solo
 * llama a init() cuando ConsentManager lo autoriza. Nunca se muestran anuncios
 * antes de eso.
 */
public final class UnityAdsManager {

    private static final String TAG = "CodeHubUnityAds";

    private static final String GAME_ID = "800397583";

    private static final String PLACEMENT_REWARDED = "BP_Rewarded_Android";
    private static final String PLACEMENT_INTERSTITIAL = "BP_Interstitial_Android";
    private static final String PLACEMENT_BANNER = "BP_Banner_Android";

    /** false = anuncios reales; true = servidor de pruebas de Unity. */
    private static final boolean TEST_MODE = false;

    /** Prefs donde se guarda el modo test conmutable en runtime (ch_ads/test_mode). */
    private static final String PREFS = "ch_ads";
    private static final String KEY_TEST = "test_mode";

    /** UnityAds.initialize ya completó en este proceso (sobrevive a rotaciones). */
    private static boolean sdkInitialized;

    private static boolean initialized;

    /** Modo test efectivo (TEST_MODE de compilación, sobre-escribible por prefs). */
    private static boolean testMode = TEST_MODE;

    // ── Diagnóstico (lo lee el WebView vía CodeHubBridge.adsStatus) ──
    private static String lastInitError;
    private static String lastRewardedError;
    private static String lastInterstitialError;
    private static String lastBannerError;
    private static boolean bannerLoaded;
    private static boolean consentResolved;
    private static boolean consentAllowsAds;

    /** Handler principal para reintentos de carga (fill intermitente). */
    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final long RETRY_MS = 30_000L;
    private static final int MAX_RETRIES = 8;
    private static int rewardedRetries;
    private static int interstitialRetries;
    private static int bannerRetries;

    private static ViewGroup bannerSlot;
    private static BannerView bannerView;

    private static RewardedCallback rewardedCallback;
    private static boolean rewardedReady;

    private static InterstitialCallback interstitialCallback;
    private static boolean interstitialReady;

    /** Cargas en curso: evita pedir dos veces el mismo placement. */
    private static boolean rewardedLoading;
    private static boolean interstitialLoading;

    /** Shows en curso: evita solapar formatos a pantalla completa. */
    private static boolean rewardedShowing;
    private static boolean interstitialShowing;

    /** Control de frecuencia del interstitial (política de anuncios + UX). */
    private static long lastInterstitialShowAt;
    private static final long MIN_INTERSTITIAL_GAP_MS = 60_000L;

    /** Init en curso y reintentos con backoff. */
    private static boolean initInFlight;
    private static int initRetries;
    private static final long INIT_RETRY_MS = 15_000L;
    private static final int MAX_INIT_RETRIES = 4;

    /** release() ya corrió: no programar más trabajo sobre una Activity muerta. */
    private static boolean released;

    /** El usuario ocultó el banner desde JS; se respeta al volver del background. */
    private static boolean bannerHiddenByUser;

    /** Contrato JS `cb(earned, amount, type)` de CodeHubBridge. */
    interface RewardedCallback {
        void onResult(boolean earned, int amount, String type);
    }

    /** Contrato JS `cb(shown)` de CodeHubBridge. */
    interface InterstitialCallback {
        void onResult(boolean shown);
    }

    private UnityAdsManager() {}

    public static void setConsentState(boolean resolved, boolean allowed) {
        consentResolved = resolved;
        consentAllowsAds = allowed;
    }

    // ------------------------------------------------------------------
    //  INIT
    // ------------------------------------------------------------------
    public static void init(final Activity activity, final ViewGroup reservedBannerSlot) {
        if (activity == null) return;
        if (initialized) {
            if (reservedBannerSlot != null) bannerSlot = reservedBannerSlot;
            if (bannerView == null && bannerSlot != null)
                try { setupBanner(activity); } catch (Throwable t) { Log.w(TAG, "banner setup", t); }
            return;
        }
        // Rotación/recreación de Activity: el SDK ya vive en el proceso, solo
        // hay que volver a enganchar el banner y recargar los placements.
        if (sdkInitialized) {
            if (reservedBannerSlot != null) bannerSlot = reservedBannerSlot;
            initialized = true;
            released = false;
            try { setupBanner(activity); } catch (Throwable t) { Log.w(TAG, "banner setup", t); }
            loadRewarded();
            loadInterstitial();
            return;
        }
        if (initInFlight) return;
        initInFlight = true;
        released = false;
        if (reservedBannerSlot != null) bannerSlot = reservedBannerSlot;
        // El modo test puede sobre-escribirse en runtime (prefs ch_ads/test_mode).
        // UnityAds.initialize corre una sola vez por proceso, asi que cambiarlo
        // exige reiniciar la app.
        try {
            testMode = activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE)
                    .getBoolean(KEY_TEST, TEST_MODE);
        } catch (Throwable t) { testMode = TEST_MODE; }
        lastInitError = null;
        try {
            UnityAds.setDebugMode(testMode);
            Log.i(TAG, "init GAME_ID=" + GAME_ID + " testMode=" + testMode);
            UnityAds.initialize(activity, GAME_ID, testMode, new IUnityAdsInitializationListener() {
                @Override
                public void onInitializationComplete() {
                    initInFlight = false;
                    sdkInitialized = true;
                    initialized = true;
                    initRetries = 0;
                    lastInitError = null;
                    Log.i(TAG, "Unity Ads inicializado (" + GAME_ID + ")");
                    try { setupBanner(activity); } catch (Throwable t) { Log.w(TAG, "banner setup", t); }
                    loadRewarded();
                    loadInterstitial();
                }

                @Override
                public void onInitializationFailed(UnityAds.UnityAdsInitializationError error, String message) {
                    initInFlight = false;
                    lastInitError = "[" + error + "] " + message;
                    Log.w(TAG, "init fallo: " + lastInitError);
                    scheduleInitRetry(activity);
                }
            });
        } catch (Throwable t) {
            initInFlight = false;
            lastInitError = String.valueOf(t);
            Log.w(TAG, "error en init", t);
            scheduleInitRetry(activity);
        }
    }

    /** Reintenta la inicialización con backoff (15s, 30s, 60s, 120s). */
    private static void scheduleInitRetry(final Activity activity) {
        if (released || initialized || initRetries >= MAX_INIT_RETRIES) return;
        long delay = Math.min(INIT_RETRY_MS * (1L << initRetries), 120_000L);
        initRetries++;
        Log.i(TAG, "init reintento #" + initRetries + " en " + delay + " ms");
        MAIN.postDelayed(() -> {
            if (released || initialized) return;
            try {
                if (activity.isFinishing() || activity.isDestroyed()) return;
            } catch (Throwable ignored) { /* API antigua */ }
            init(activity, bannerSlot);
        }, delay);
    }

    /** Backoff compartido para cargas: 30s, 60s, 120s, 240s, 300s. */
    private static long loadRetryDelay(int attempt) {
        return Math.min(RETRY_MS * (1L << Math.min(attempt, 4)), 300_000L);
    }

    public static boolean isInitialized() {
        return initialized;
    }

    // ------------------------------------------------------------------
    //  REWARDED
    // ------------------------------------------------------------------
    public static void loadRewarded() {
        if (!initialized || released || rewardedLoading) return;
        rewardedLoading = true;
        try {
            UnityAds.load(PLACEMENT_REWARDED, new IUnityAdsLoadListener() {
                @Override
                public void onUnityAdsAdLoaded(String placementId) {
                    rewardedLoading = false;
                    rewardedReady = true;
                    rewardedRetries = 0;
                    lastRewardedError = null;
                }

                @Override
                public void onUnityAdsFailedToLoad(String placementId, UnityAds.UnityAdsLoadError error, String message) {
                    rewardedLoading = false;
                    rewardedReady = false;
                    lastRewardedError = "load: [" + error + "] " + message;
                    Log.w(TAG, "rewarded no cargo: " + lastRewardedError);
                    scheduleRewardedRetry();
                }
            });
        } catch (Throwable t) {
            rewardedLoading = false;
            Log.w(TAG, "loadRewarded", t);
            scheduleRewardedRetry();
        }
    }

    /** Reintenta con backoff; al volver de background se resetea el contador. */
    private static void scheduleRewardedRetry() {
        if (!initialized || released || rewardedRetries >= MAX_RETRIES) return;
        long delay = loadRetryDelay(rewardedRetries);
        rewardedRetries++;
        Log.i(TAG, "rewarded reintento #" + rewardedRetries + " en " + delay + " ms");
        MAIN.postDelayed(UnityAdsManager::loadRewarded, delay);
    }

    public static boolean isRewardedReady() {
        return initialized && rewardedReady;
    }

    public static void showRewarded(Activity activity, RewardedCallback cb) {
        if (!initialized || released || activity == null || !rewardedReady || rewardedShowing) {
            if (cb != null) cb.onResult(false, 0, "");
            return;
        }
        rewardedReady = false;
        rewardedShowing = true;
        synchronized (UnityAdsManager.class) { rewardedCallback = cb; }
        try {
            UnityAds.show(activity, PLACEMENT_REWARDED, new UnityAdsShowOptions(), new IUnityAdsShowListener() {
                @Override
                public void onUnityAdsShowFailure(String placementId, UnityAds.UnityAdsShowError error, String message) {
                    rewardedShowing = false;
                    lastRewardedError = "show: [" + error + "] " + message;
                    Log.w(TAG, "rewarded show fallo: " + lastRewardedError);
                    deliverRewarded(false);
                    loadRewarded();
                }

                @Override
                public void onUnityAdsShowStart(String placementId) {
                    Log.i(TAG, "rewarded mostrado");
                }

                @Override
                public void onUnityAdsShowClick(String placementId) {
                    // El usuario tocó el CTA del anuncio (puede abrir la Play Store
                    // del anunciante). No se entrega el resultado aquí: Unity siempre
                    // cierra con onUnityAdsShowComplete o con un fallo. Entregar antes
                    // negaba la recompensa a quien solo había abierto el CTA. La
                    // descarga sigue sin bloquearse porque el callback queda pendiente
                    // hasta que el anuncio termina.
                    Log.i(TAG, "rewarded click en el CTA del anuncio");
                }

                @Override
                public void onUnityAdsShowComplete(String placementId, UnityAds.UnityAdsShowCompletionState state) {
                    rewardedShowing = false;
                    boolean completed = state == UnityAds.UnityAdsShowCompletionState.COMPLETED;
                    deliverRewarded(completed);
                    loadRewarded();
                }
            });
        } catch (Throwable t) {
            rewardedShowing = false;
            Log.w(TAG, "showRewarded", t);
            deliverRewarded(false);
        }
    }

    private static void deliverRewarded(boolean earned) {
        RewardedCallback cb;
        synchronized (UnityAdsManager.class) {
            cb = rewardedCallback;
            rewardedCallback = null;
        }
        if (cb != null) cb.onResult(earned, 0, "");
    }

    // ------------------------------------------------------------------
    //  INTERSTITIAL
    // ------------------------------------------------------------------
    public static void loadInterstitial() {
        if (!initialized || released || interstitialLoading) return;
        interstitialLoading = true;
        try {
            UnityAds.load(PLACEMENT_INTERSTITIAL, new IUnityAdsLoadListener() {
                @Override
                public void onUnityAdsAdLoaded(String placementId) {
                    interstitialLoading = false;
                    interstitialReady = true;
                    interstitialRetries = 0;
                    lastInterstitialError = null;
                }

                @Override
                public void onUnityAdsFailedToLoad(String placementId, UnityAds.UnityAdsLoadError error, String message) {
                    interstitialLoading = false;
                    interstitialReady = false;
                    lastInterstitialError = "load: [" + error + "] " + message;
                    Log.w(TAG, "interstitial no cargo: " + lastInterstitialError);
                    scheduleInterstitialRetry();
                }
            });
        } catch (Throwable t) {
            interstitialLoading = false;
            Log.w(TAG, "loadInterstitial", t);
            scheduleInterstitialRetry();
        }
    }

    private static void scheduleInterstitialRetry() {
        if (!initialized || released || interstitialRetries >= MAX_RETRIES) return;
        long delay = loadRetryDelay(interstitialRetries);
        interstitialRetries++;
        Log.i(TAG, "interstitial reintento #" + interstitialRetries + " en " + delay + " ms");
        MAIN.postDelayed(UnityAdsManager::loadInterstitial, delay);
    }

    public static boolean isInterstitialReady() {
        return initialized && interstitialReady;
    }

    public static void showInterstitial(Activity activity, InterstitialCallback cb) {
        if (!initialized || released || activity == null) {
            if (cb != null) cb.onResult(false);
            return;
        }
        // Sin anuncios a pantalla completa uno detrás de otro: 60 s mínimo.
        long now = System.currentTimeMillis();
        if (lastInterstitialShowAt > 0 && now - lastInterstitialShowAt < MIN_INTERSTITIAL_GAP_MS) {
            Log.i(TAG, "interstitial en cooldown");
            if (cb != null) cb.onResult(false);
            return;
        }
        if (!interstitialReady || interstitialShowing) {
            if (cb != null) cb.onResult(false);
            return;
        }
        interstitialReady = false;
        interstitialShowing = true;
        synchronized (UnityAdsManager.class) { interstitialCallback = cb; }
        try {
            UnityAds.show(activity, PLACEMENT_INTERSTITIAL, new UnityAdsShowOptions(), new IUnityAdsShowListener() {
                @Override
                public void onUnityAdsShowFailure(String placementId, UnityAds.UnityAdsShowError error, String message) {
                    interstitialShowing = false;
                    lastInterstitialError = "show: [" + error + "] " + message;
                    Log.w(TAG, "interstitial show fallo: " + lastInterstitialError);
                    deliverInterstitial(false);
                    loadInterstitial();
                }

                @Override
                public void onUnityAdsShowStart(String placementId) {
                    Log.i(TAG, "interstitial mostrado");
                }

                @Override
                public void onUnityAdsShowClick(String placementId) {}

                @Override
                public void onUnityAdsShowComplete(String placementId, UnityAds.UnityAdsShowCompletionState state) {
                    interstitialShowing = false;
                    lastInterstitialShowAt = System.currentTimeMillis();
                    deliverInterstitial(true);
                    loadInterstitial();
                }
            });
        } catch (Throwable t) {
            interstitialShowing = false;
            Log.w(TAG, "showInterstitial", t);
            deliverInterstitial(false);
        }
    }

    private static void deliverInterstitial(boolean shown) {
        InterstitialCallback cb;
        synchronized (UnityAdsManager.class) {
            cb = interstitialCallback;
            interstitialCallback = null;
        }
        if (cb != null) cb.onResult(shown);
    }

    // ------------------------------------------------------------------
    //  BANNER (franja reservada, nunca superpuesta)
    // ------------------------------------------------------------------
    private static void setupBanner(Activity activity) {
        if (bannerSlot == null || released) return;
        try {
            if (bannerView != null) {
                try { bannerView.destroy(); } catch (Throwable ignored) { /* ya destruido */ }
                bannerView = null;
            }
            bannerSlot.removeAllViews();
            BannerView view = new BannerView(activity, PLACEMENT_BANNER, new UnityBannerSize(320, 50));
            bannerLoaded = false;
            view.setListener(new BannerView.IListener() {
                @Override
                public void onBannerLoaded(BannerView bannerAdView) {
                    if (bannerAdView != bannerView || released) return;
                    bannerRetries = 0;
                    lastBannerError = null;
                    bannerLoaded = true;
                    Log.i(TAG, "banner cargado: " + bannerAdView.getPlacementId());
                }

                @Override
                public void onBannerShown(BannerView bannerAdView) {
                    Log.i(TAG, "banner mostrado");
                }

                @Override
                public void onBannerFailedToLoad(BannerView bannerAdView, BannerErrorInfo errorInfo) {
                    if (bannerAdView != bannerView || released) return;
                    lastBannerError = errorInfo != null
                            ? (errorInfo.errorCode + " " + errorInfo.errorMessage)
                            : "desconocido";
                    bannerLoaded = false;
                    Log.w(TAG, "banner no cargo (" + bannerAdView.getPlacementId() + "): " + lastBannerError);
                    if (initialized && !released && bannerRetries < MAX_RETRIES) {
                        long delay = loadRetryDelay(bannerRetries);
                        bannerRetries++;
                        Log.i(TAG, "banner reintento #" + bannerRetries + " en " + delay + " ms");
                        MAIN.postDelayed(() -> {
                            if (!released && bannerView != null) bannerView.load();
                        }, delay);
                    }
                }

                @Override
                public void onBannerClick(BannerView bannerAdView) {
                    Log.i(TAG, "banner clickeado");
                }

                @Override
                public void onBannerLeftApplication(BannerView bannerAdView) {
                    Log.i(TAG, "banner abrio app externa");
                }
            });
            bannerSlot.removeAllViews();
            bannerSlot.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL));
            bannerSlot.setVisibility(View.VISIBLE);
            bannerView = view;
            view.load();
        } catch (Throwable t) {
            Log.w(TAG, "setup banner", t);
        }
    }

    public static void showBanner() {
        bannerHiddenByUser = false;
        if (released) return;
        if (bannerView != null) bannerView.setVisibility(View.VISIBLE);
        if (bannerSlot != null) bannerSlot.setVisibility(View.VISIBLE);
    }

    public static void hideBanner() {
        bannerHiddenByUser = true;
        if (bannerView != null) bannerView.setVisibility(View.GONE);
        if (bannerSlot != null) bannerSlot.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------------
    //  CICLO DE VIDA (llamado desde MainActivity)
    // ------------------------------------------------------------------
    /** En background no se muestran anuncios: el banner se oculta. */
    public static void onActivityPause() {
        if (bannerView != null) bannerView.setVisibility(View.GONE);
    }

    /** Al volver: resetea reintentos y recarga lo que el backoff haya agotado. */
    public static void onActivityResume(Activity activity) {
        if (!initialized || released) return;
        if (bannerView == null && activity != null && bannerSlot != null) setupBanner(activity);
        rewardedRetries = 0;
        interstitialRetries = 0;
        bannerRetries = 0;
        if (!bannerHiddenByUser) {
            showBanner();
            // Si el SDK agotó los reintentos mientras no había fill/red, volver
            // al primer plano debe disparar una nueva solicitud del banner.
            if (bannerView != null && !bannerLoaded && lastBannerError != null) {
                lastBannerError = null;
                MAIN.postDelayed(() -> {
                    if (!released && !bannerHiddenByUser && bannerView != null) bannerView.load();
                }, 500L);
            }
        }
        if (!rewardedReady && !rewardedLoading && !rewardedShowing) loadRewarded();
        if (!interstitialReady && !interstitialLoading && !interstitialShowing) loadInterstitial();
    }

    /** Libera banner, callbacks y colas. Llamar desde Activity.onDestroy(). */
    public static void release() {
        released = true;
        initialized = false;
        initInFlight = false;
        MAIN.removeCallbacksAndMessages(null);
        try {
            if (bannerView != null) bannerView.destroy();
        } catch (Throwable t) { Log.w(TAG, "release banner", t); }
        bannerView = null;
        if (bannerSlot != null) {
            try {
                bannerSlot.removeAllViews();
                bannerSlot.setVisibility(View.GONE);
            } catch (Throwable ignored) { /* slot ya desmontado */ }
        }
        bannerSlot = null;
        rewardedReady = false;
        interstitialReady = false;
        rewardedLoading = false;
        interstitialLoading = false;
        rewardedShowing = false;
        interstitialShowing = false;
        deliverRewarded(false);
        deliverInterstitial(false);
    }

    // ------------------------------------------------------------------
    //  DIAGNÓSTICO (lo lee el WebView vía CodeHubBridge.adsStatus)
    // ------------------------------------------------------------------
    /** Activa/desactiva el modo test para la próxima inicialización (requiere reinicio). */
    public static void setTestModePref(Activity activity, boolean enabled) {
        testMode = enabled;
        try {
            activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE)
                    .edit().putBoolean(KEY_TEST, enabled).apply();
        } catch (Throwable t) { Log.w(TAG, "setTestModePref", t); }
    }

    /** Escapa una cadena para incrustarla tal cual en JSON (null -> null). */
    private static String q(String s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder(s.length() + 2).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':  b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n");  break;
                case '\r': b.append("\\r");  break;
                case '\t': b.append("\\t");  break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }

    /**
     * Estado completo del SDK como JSON, para diagnosticar "no se ven anuncios"
     * sin logcat: init, modo test, si hay anuncio cargado y el último error de
     * cada formato (incluye el GAME_ID y los placements en uso).
     */
    public static String statusJson() {
        return "{"
                + "\"gameId\":" + q(GAME_ID)
                + ",\"initialized\":" + initialized
                + ",\"sdkInitialized\":" + sdkInitialized
                + ",\"testMode\":" + testMode
                + ",\"consentResolved\":" + consentResolved
                + ",\"consentAllowsAds\":" + consentAllowsAds
                + ",\"rewardedReady\":" + rewardedReady
                + ",\"interstitialReady\":" + interstitialReady
                + ",\"bannerAttached\":" + (bannerView != null)
                + ",\"bannerLoaded\":" + bannerLoaded
                + ",\"bannerViewVisible\":" + (bannerView != null && bannerView.getVisibility() == View.VISIBLE)
                + ",\"bannerSlotVisible\":" + (bannerSlot != null && bannerSlot.getVisibility() == View.VISIBLE)
                + ",\"released\":" + released
                + ",\"loading\":{\"rewarded\":" + rewardedLoading + ",\"interstitial\":" + interstitialLoading + "}"
                + ",\"showing\":{\"rewarded\":" + rewardedShowing + ",\"interstitial\":" + interstitialShowing + "}"
                + ",\"retries\":{\"rewarded\":" + rewardedRetries
                + ",\"interstitial\":" + interstitialRetries
                + ",\"banner\":" + bannerRetries + "}"
                + ",\"placements\":{\"rewarded\":" + q(PLACEMENT_REWARDED)
                + ",\"interstitial\":" + q(PLACEMENT_INTERSTITIAL)
                + ",\"banner\":" + q(PLACEMENT_BANNER) + "}"
                + ",\"lastErrors\":{\"init\":" + q(lastInitError)
                + ",\"rewarded\":" + q(lastRewardedError)
                + ",\"interstitial\":" + q(lastInterstitialError)
                + ",\"banner\":" + q(lastBannerError) + "}"
                + "}";
    }
}
