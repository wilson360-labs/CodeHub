package com.codehub.app.codesu.ui.cache;

import android.content.Intent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;
import androidx.work.Data;
import androidx.recyclerview.widget.LinearLayoutManager;

import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import com.codehub.app.codesu.App;
import com.codehub.app.codesu.R;
import com.codehub.app.codesu.databinding.CodesuCacheCleanerBinding;
import com.codehub.app.codesu.model.CacheAppInfo;
import com.codehub.app.codesu.util.CacheCleaner;
import com.codehub.app.codesu.util.ShizukuPlusUtils;
import com.codehub.app.codesu.util.CodeSuEmbeddedServer;
import com.codehub.app.codesu.service.CacheCleanerAccessibilityService;
import com.codehub.app.codesu.worker.CacheCleanerWorker;
import com.google.android.material.card.MaterialCardView;
import java.util.UUID;
import rikka.shizuku.Shizuku;

public class CacheCleanerFragment extends Fragment {

    private CodesuCacheCleanerBinding binding;
    private CacheAppAdapter adapter;
    private boolean cleaning;
    private boolean loading;
    private boolean hasMeasurement;
    private boolean measurementStale = true;
    private int loadGeneration;
    private boolean autoRefreshScheduled;
    private static final String CLEANER_PREFS = "codesu_cache_cleaner";
    private static final String LAST_WORK_ID = "last_cleanup_work_id";
    private static final String LIVE_RESULTS_KEY = "results";
    private static final int ENGINE_SHIZUKU = 0;
    private static final int ENGINE_ACCESSIBILITY = 1;
    private static final int SHIZUKU_PERMISSION_REQUEST = 7684;
    private LiveData<WorkInfo> cleanupWorkLiveData;
    private Observer<WorkInfo> cleanupWorkObserver;
    private final Shizuku.OnRequestPermissionResultListener shizukuPermissionListener =
            (requestCode, grantResult) -> {
                if (requestCode == SHIZUKU_PERMISSION_REQUEST)
                    App.handler.post(this::refreshEngineUi);
            };
    private final Handler accessibilityProgressHandler = new Handler(Looper.getMainLooper());
    private final Runnable accessibilityProgressPoll = new Runnable() {
        @Override public void run() {
            if (binding == null || !isAdded()) return;
            android.content.SharedPreferences prefs = requireContext().getSharedPreferences(
                    CacheCleanerAccessibilityService.PREFS, Context.MODE_PRIVATE);
            applyLiveResults(prefs);
            if (prefs.getBoolean(CacheCleanerAccessibilityService.KEY_RUNNING, false)) {
                renderAccessibilityProgress(prefs);
                accessibilityProgressHandler.postDelayed(this, 500L);
            } else if (prefs.getBoolean(CacheCleanerAccessibilityService.KEY_RESULT_PENDING, false)) {
                renderAccessibilityResult(prefs);
            }
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = CodesuCacheCleanerBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        adapter = new CacheAppAdapter();
        binding.codesuCacheApps.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.codesuCacheApps.setAdapter(adapter);
        binding.codesuUsageAccessButton.setOnClickListener(v -> openUsageAccessSettings());
        binding.codesuCacheCleanButton.setOnClickListener(v -> onPrimaryAction());
        binding.codesuJunkButton.setOnClickListener(v -> scanJunkAndConfirm());
        binding.codesuEngineDiagButton.setOnClickListener(v -> showEngineDiagnostics());
        binding.codesuCacheEngineShizuku.setOnClickListener(v -> configureEngine(ENGINE_SHIZUKU));
        binding.codesuCacheEngineAccessibility.setOnClickListener(v -> configureEngine(ENGINE_ACCESSIBILITY));
        binding.codesuCacheEngineAction.setOnClickListener(v -> showEngineSetupChooser());
        binding.codesuCacheRestrictedSettingsButton.setOnClickListener(v -> openCodeHubAppInfo());
        android.content.SharedPreferences settings = requireContext().getSharedPreferences("settings", Context.MODE_PRIVATE);
        binding.codesuCacheKeepScreenOn.setChecked(settings.getBoolean(CacheCleanerWorker.KEEP_SCREEN_ON, true));
        binding.codesuCacheKeepScreenOn.setOnCheckedChangeListener((button, checked) -> {
            settings.edit().putBoolean(CacheCleanerWorker.KEEP_SCREEN_ON, checked).apply();
            updateKeepScreenOnFlag(cleaning);
        });
        refreshEngineUi();
        binding.codesuCacheRefresh.setOnClickListener(v -> {
            binding.codesuCacheRefreshIcon.animate().rotationBy(360f).setDuration(650)
                    .setInterpolator(new AccelerateDecelerateInterpolator()).start();
            loadCacheApps();
        });
    }

    @Override
    public void onStart() {
        super.onStart();
        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener);
        refreshEngineUi();
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshEngineUi();
        observeCleanupWork();
        android.content.SharedPreferences accessibility = requireContext().getSharedPreferences(
                CacheCleanerAccessibilityService.PREFS, Context.MODE_PRIVATE);
        if (accessibility.getBoolean(CacheCleanerAccessibilityService.KEY_RUNNING, false)) {
            // Returning to CodeHub must never replay the Settings autoclicker.
            CacheCleanerAccessibilityService.stopWhenUserReturns(requireContext());
            accessibilityProgressHandler.removeCallbacks(accessibilityProgressPoll);
            renderAccessibilityResult(requireContext().getSharedPreferences(
                    CacheCleanerAccessibilityService.PREFS, Context.MODE_PRIVATE));
        } else if (accessibility.getBoolean(CacheCleanerAccessibilityService.KEY_RESULT_PENDING, false)) {
            renderAccessibilityResult(accessibility);
        } else if (!hasMeasurement || adapter == null || adapter.getApps().isEmpty()) {
            loadCacheApps();
        }
    }

    @Override
    public void onStop() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener);
        super.onStop();
    }

    private boolean isShizukuRunning() {
        return CodeSuEmbeddedServer.isConnected();
    }

    private boolean isShizukuAuthorized() {
        return CacheCleaner.isShizukuReady();
    }

    private void refreshEngineUi() {
        if (binding == null || !isAdded()) return;
        boolean shizukuRunning = isShizukuRunning();
        boolean shizukuAuthorized = isShizukuAuthorized();
        boolean codeServiceConnected = ShizukuPlusUtils.isCodeServiceConnected();
        boolean accessibilityEnabled = CacheCleanerAccessibilityService.isEnabled(requireContext());

        binding.codesuCacheEngineShizukuStatus.setText(!shizukuRunning ? "Servidor CodeSu detenido"
                : !shizukuAuthorized ? "Servidor CodeSu · falta autorización"
                : codeServiceConnected ? "CodeService activo · AIDL verificado"
                : "Servidor autorizado · AIDL se inicia al ejecutar");
        binding.codesuCacheEngineAccessibilityStatus.setText(accessibilityEnabled
                ? "Servicio autorizado" : "Requiere activación en Android");
        int readyColor = ContextCompat.getColor(requireContext(), R.color.codesu_service_active);
        int waitingColor = Color.parseColor("#C77722");
        binding.codesuCacheEngineShizukuStatus.setTextColor(codeServiceConnected ? readyColor : waitingColor);
        binding.codesuCacheEngineAccessibilityStatus.setTextColor(accessibilityEnabled ? readyColor : waitingColor);
        setEngineCardSelected(binding.codesuCacheEngineShizuku, shizukuAuthorized);
        setEngineCardSelected(binding.codesuCacheEngineAccessibility, accessibilityEnabled);
        binding.codesuCacheEngineSummary.setText("CodeService solicita la limpieza solo de caché mediante Package Manager y confirma cada cambio antes de reportarlo. La tarea continúa como servicio en primer plano si cambias de app.");
        binding.codesuCacheKeepScreenOn.setVisibility(View.VISIBLE);
        binding.codesuCacheScreenHint.setVisibility(View.VISIBLE);
        binding.codesuCacheEngineAction.setText("Configurar motores");
        binding.codesuCacheSafetyNote.setText("Solo borra caché superior a 1 MB en apps no protegidas. Nunca borra datos, sesiones ni desinstala aplicaciones.");
        boolean supportedApi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R;
        if (!supportedApi) {
            binding.codesuCacheEngineSummary.setText("La limpieza protegida de caché requiere Android 11 o posterior.");
            binding.codesuCacheSafetyNote.setText("CodeSu puede consultar tamaños, pero no iniciar la limpieza protegida en esta versión de Android.");
        }
        binding.codesuCacheEngineAction.setVisibility(supportedApi ? View.VISIBLE : View.GONE);
        if (!cleaning) binding.codesuCacheCleanButton.setText("Iniciar limpieza");
        binding.codesuCacheCleanButton.setEnabled(cleaning || (!loading && !measurementStale && supportedApi));
        binding.codesuCacheEngineShizuku.setEnabled(!cleaning);
        binding.codesuCacheEngineAccessibility.setEnabled(!cleaning);
        binding.codesuCacheEngineAction.setEnabled(!cleaning);
    }

    private void setEngineCardSelected(MaterialCardView card, boolean selected) {
        card.setStrokeColor(ContextCompat.getColor(requireContext(), R.color.codesu_border));
        card.setStrokeWidth((int) (getResources().getDisplayMetrics().density + 0.5f));
        card.setCardBackgroundColor(ContextCompat.getColor(requireContext(), selected
                ? R.color.codesu_selected_surface : R.color.codesu_surface));
        card.setSelected(selected);
    }

    private void showEngineSetupChooser() {
        if (binding == null || cleaning) return;
        new AlertDialog.Builder(requireContext()).setTitle("Configurar motor")
        .setItems(new String[]{"CodeService", "Accesibilidad · Turbo Tasker"}, (dialog, which) ->
                        configureEngine(which == 0 ? ENGINE_SHIZUKU : ENGINE_ACCESSIBILITY))
                .setNegativeButton("Cancelar", null).show();
    }

    private void configureEngine(int engine) {
        if (binding == null || cleaning) return;
        if (engine == ENGINE_ACCESSIBILITY) {
            showAccessibilitySetupGuide();
            return;
        }
        if (!isShizukuRunning()) {
            Toast.makeText(requireContext(), "Inicia el servidor integrado en Motor CodeSu con Root o ADB.", Toast.LENGTH_LONG).show();
            androidx.navigation.Navigation.findNavController(requireView()).navigate(R.id.navigation_code_engine);
            return;
        }
        if (isShizukuAuthorized()) {
            refreshEngineUi();
            return;
        }
        try { Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST); }
        catch (RuntimeException e) {
            Toast.makeText(requireContext(), "No se pudo solicitar autorización para CodeService.", Toast.LENGTH_LONG).show();
        }
    }

    private void showAccessibilitySetupGuide() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            openAccessibilitySettingsSafely();
            return;
        }
        new AlertDialog.Builder(requireContext())
                .setTitle("Preparar Turbo Accesibilidad")
                .setMessage("Activa CodeSu en Ajustes > Accesibilidad > Aplicaciones instaladas. Si Android bloquea el servicio por ser una app instalada desde APK, abre la ficha de CodeHub > menú ⋮ > Permitir ajustes restringidos y luego vuelve a Accesibilidad. Esta autorización la debe confirmar la persona; CodeHub no puede aceptarla ni saltársela automáticamente.")
                .setNeutralButton("Ficha de CodeHub", (dialog, which) -> openCodeHubAppInfo())
                .setNegativeButton("Ahora no", null)
                .setPositiveButton("Abrir Accesibilidad", (dialog, which) -> openAccessibilitySettingsSafely())
                .show();
    }

    private void openAccessibilitySettingsSafely() {
        try { CacheCleanerAccessibilityService.openAccessibilitySettings(requireContext()); }
        catch (RuntimeException e) {
            Toast.makeText(requireContext(), "No se pudieron abrir los ajustes de Accesibilidad.", Toast.LENGTH_LONG).show();
        }
    }

    private void openCodeHubAppInfo() {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", requireContext().getPackageName(), null));
            startActivity(intent);
        } catch (RuntimeException e) {
            Toast.makeText(requireContext(), "Abre manualmente Ajustes > Aplicaciones > CodeHub.", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        accessibilityProgressHandler.removeCallbacks(accessibilityProgressPoll);
        updateKeepScreenOnFlag(false);
        loadGeneration++;
        loading = false;
        cleaning = false;
        if (cleanupWorkLiveData != null && cleanupWorkObserver != null)
            cleanupWorkLiveData.removeObserver(cleanupWorkObserver);
        cleanupWorkLiveData = null;
        cleanupWorkObserver = null;
        binding = null;
        adapter = null;
    }

    private void loadCacheApps() {
        if (binding == null || cleaning || loading) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            showAccessGate("La medición de caché requiere Android 8.0 o posterior.", false);
            return;
        }
        if (!CacheCleaner.hasUsageAccess(requireContext())) {
            showAccessGate("Activa el acceso al uso para consultar el tamaño de caché de cada app.", true);
            return;
        }

        binding.codesuUsageAccessButton.setVisibility(View.GONE);
        loading = true;
        int requestGeneration = ++loadGeneration;
        binding.codesuCacheRefresh.setEnabled(false);
        binding.codesuCacheRefresh.setAlpha(0.55f);
        binding.codesuCacheApps.setVisibility(View.VISIBLE);
        binding.codesuCacheEmpty.setVisibility(View.GONE);
        binding.codesuCacheCleanButton.setVisibility(View.GONE);
        binding.codesuCacheProgress.setVisibility(View.VISIBLE);
        binding.codesuCacheProgress.setIndeterminate(false);
        binding.codesuCacheProgress.setProgress(0);
        binding.codesuCacheProgressText.setVisibility(View.VISIBLE);
        binding.codesuCacheProgressText.setText("Midiendo aplicaciones · 0%");
        binding.codesuCacheTotal.setText("Leyendo aplicaciones instaladas");

        Context appContext = requireContext().getApplicationContext();
        App.executorService.execute(() -> {
            try {
                List<CacheAppInfo> apps = CacheCleaner.loadInstalledApps(appContext,
                        (completed, total, packageName) -> App.handler.post(() -> {
                            if (binding == null || requestGeneration != loadGeneration) return;
                            int percent = total == 0 ? 100 : (int) (completed * 100L / total);
                            binding.codesuCacheProgress.setProgress(percent);
                            binding.codesuCacheProgressText.setText("Midiendo caché · " + percent + "% · "
                                    + completed + "/" + total + " apps");
                        }));
                App.handler.post(() -> {
                    if (binding == null || requestGeneration != loadGeneration) return;
                    loading = false;
                    binding.codesuCacheRefresh.setEnabled(true);
                    binding.codesuCacheRefresh.setAlpha(1f);
                    adapter.submit(apps);
                    // Lee el último motor usado; CodeService y Accesibilidad persisten
                    // sus tareas por separado y no pisan el estado de la otra ruta.
                    applyLiveResults(getLastCleanupResults(), true);
                    hasMeasurement = true;
                    measurementStale = false;
                    long totalBytes = 0L;
                    int appsWithCache = 0;
                    for (CacheAppInfo app : apps) {
                        if (CacheCleaner.isDeepCleanCandidate(app)) {
                            totalBytes += app.cacheBytes;
                            appsWithCache++;
                        }
                    }
                    binding.codesuCacheTotal.setText("Limpieza profunda disponible · "
                            + CacheAppAdapter.formatBytes(totalBytes) + " en " + appsWithCache
                            + " apps tuyas (>1 MB)");
                    android.content.SharedPreferences stats = requireContext().getSharedPreferences(CLEANER_PREFS, Context.MODE_PRIVATE);
                    if (stats.contains("last_success_rate")) {
                        int rate = stats.getInt("last_success_rate", 0);
                        int spaceRate = stats.getInt("last_space_rate", 0);
                        binding.codesuCacheSuccessRate.setText("Última limpieza · " + rate + "% apps verificadas · " + spaceRate + "% del objetivo liberado · "
                                + CacheAppAdapter.formatBytes(stats.getLong("last_freed_bytes", 0L)) + " verificados");
                        binding.codesuCacheSuccessRate.setTextColor(ContextCompat.getColor(requireContext(),
                                rate >= 80 ? R.color.codesu_badge_recommended : R.color.codesu_badge_removed));
                    } else {
                        binding.codesuCacheSuccessRate.setText("Tasa de éxito: disponible después de la primera limpieza");
                    }
                    binding.codesuCacheProgress.setVisibility(View.GONE);
                    binding.codesuCacheProgressText.setVisibility(View.GONE);
                    binding.codesuCacheEmpty.setVisibility(apps.isEmpty() ? View.VISIBLE : View.GONE);
                    binding.codesuCacheEmpty.setText(apps.isEmpty()
                            ? "No hay aplicaciones instaladas disponibles para medir su caché." : "");
                    binding.codesuCacheCleanButton.setVisibility(appsWithCache > 0 ? View.VISIBLE : View.GONE);
                    binding.codesuCacheCleanButton.setEnabled(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R);
                    binding.codesuCacheSafetyNote.setText(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                            ? "CodeService · limpieza secuencial de tus apps (>1 MB). Tope de 25 apps por tanda, pausas entre operaciones y parada automática si el equipo se calienta. No se desinstala nada ni se borran datos, sesiones ni código optimizado."
                            : "La limpieza selectiva con exclusión de apps protegidas requiere Android 11+. Puedes consultar los tamaños.");
                    if (Build.VERSION.SDK_INT >= 36)
                        binding.codesuCacheSafetyNote.append(" En Android 16 se excluyen las apps del sistema para proteger la interfaz y servicios OEM.");
                    refreshEngineUi();
                });
            } catch (SecurityException e) {
                App.handler.post(() -> {
                    if (binding != null && requestGeneration == loadGeneration) {
                        loading = false;
                        showAccessGate("El acceso al uso está desactivado. Actívalo y vuelve para actualizar la lista.", true);
                    }
                });
            } catch (Exception e) {
                App.handler.post(() -> {
                    if (binding == null || requestGeneration != loadGeneration) return;
                    loading = false;
                    binding.codesuCacheRefresh.setEnabled(true);
                    binding.codesuCacheRefresh.setAlpha(1f);
                    binding.codesuCacheProgress.setVisibility(View.GONE);
                    binding.codesuCacheProgressText.setVisibility(View.GONE);
                    binding.codesuCacheTotal.setText("No se pudieron leer los tamaños de caché");
                    binding.codesuCacheEmpty.setVisibility(View.VISIBLE);
                    binding.codesuCacheEmpty.setText(e.getMessage() == null
                            ? "Las estadísticas de almacenamiento no están disponibles en este dispositivo." : e.getMessage());
                });
            }
        });
    }

    private void showAccessGate(String message, boolean showUsageSettings) {
        if (binding == null) return;
        loading = false;
        binding.codesuCacheRefresh.setEnabled(true);
        binding.codesuCacheRefresh.setAlpha(1f);
        binding.codesuCacheApps.setVisibility(View.GONE);
        binding.codesuCacheCleanButton.setVisibility(View.GONE);
        binding.codesuCacheTotal.setText("Se necesita acceso para medir la caché");
        binding.codesuCacheEmpty.setText(message);
        binding.codesuCacheEmpty.setVisibility(View.VISIBLE);
        binding.codesuUsageAccessButton.setVisibility(showUsageSettings ? View.VISIBLE : View.GONE);
        binding.codesuCacheProgress.setVisibility(View.GONE);
        binding.codesuCacheProgressText.setVisibility(View.GONE);
    }

    private void openUsageAccessSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            intent.putExtra(Intent.EXTRA_PACKAGE_NAME, requireContext().getPackageName());
            startActivity(intent);
        } catch (RuntimeException e) {
            startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        }
    }

    private void onPrimaryAction() {
        if (cleaning) {
            cancelCleanup();
        } else {
            confirmGlobalCacheClear();
        }
    }

    private void confirmGlobalCacheClear() {
        if (binding == null || cleaning || loading) return;
        if (measurementStale) {
            Toast.makeText(requireContext(), "Actualiza la lista antes de iniciar otra limpieza.", Toast.LENGTH_LONG).show();
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            Toast.makeText(requireContext(), "La limpieza selectiva protegida requiere Android 11 o posterior.", Toast.LENGTH_LONG).show();
            return;
        }
        List<CacheAppInfo> apps = adapter.getApps();
        // El plan aplica topes de apps y bytes; permite apps de sistema salvo
        // los paquetes críticos y protegidos.
        List<CacheAppInfo> targets = CacheCleaner.buildCleanupPlan(apps);
        long estimate = CacheCleaner.planBytes(targets);
        if (targets.isEmpty()) {
            Toast.makeText(requireContext(), "Ninguna app elegible supera 1 MB de caché.", Toast.LENGTH_SHORT).show();
            return;
        }
        showCleanupEngineChooser(targets, estimate);
    }

    /**
     * CodeService es el motor principal: solicita borrar solo caché mediante
     * IPackageManager por Shizuku y verifica la reducción con StorageStats. El motor de
     * Accesibilidad queda como alternativa opcional y siempre lo elige la
     * persona; automatiza Ajustes app por app.
     */
    private void showCleanupEngineChooser(List<CacheAppInfo> targets, long estimate) {
        if (binding == null || cleaning) return;
        if (!CacheCleaner.isShizukuReady()) {
            configureEngine(ENGINE_SHIZUKU);
            return;
        }
        if (!CacheCleanerAccessibilityService.isEnabled(requireContext())) {
            confirmShizukuCleaner(targets, estimate);
            return;
        }
        new AlertDialog.Builder(requireContext()).setTitle("¿Qué motor usas?")
                .setItems(new String[]{
                        "CodeService · recomendado (solo caché)",
                        "Accesibilidad · Turbo Tasker (automatiza Ajustes)"}, (dialog, which) -> {
                    if (which == 0) confirmShizukuCleaner(targets, estimate);
                    else confirmAccessibilityCleaner(targets, estimate);
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void confirmShizukuCleaner(List<CacheAppInfo> targets, long estimate) {
        if (!CacheCleaner.isShizukuReady()) {
            refreshEngineUi();
            Toast.makeText(requireContext(), "CodeService dejó de estar autorizado. Comprueba el motor y vuelve a intentar.", Toast.LENGTH_LONG).show();
            return;
        }
        String message = "CodeService limpiará " + targets.size() + " apps tuyas sobre 1 MB usando la medición visible ("
                + CacheAppAdapter.formatBytes(estimate) + "). El borrado se ejecuta en segundo plano, con pausas entre apps "
                + "y parada automática si el equipo se calienta o la batería está baja. "
                + "Solo se borra caché: no se tocan datos, sesiones ni el código optimizado de las apps.";
        new AlertDialog.Builder(requireContext()).setTitle("CodeService")
                .setMessage(message).setNegativeButton("Cancelar", null)
                .setPositiveButton("Limpiar ahora", (dialog, which) -> runGlobalCacheClear(targets))
                .show();
    }

    private void confirmAccessibilityCleaner(List<CacheAppInfo> targets, long estimate) {
        if (!CacheCleanerAccessibilityService.isEnabled(requireContext())) {
            refreshEngineUi();
            Toast.makeText(requireContext(), "Activa Accesibilidad antes de iniciar la limpieza.", Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(requireContext()).setTitle("Turbo Tasker · Accesibilidad")
                .setMessage("Automatizará Ajustes para " + targets.size() + " apps seguras sobre 1 MB ("
                        + CacheAppAdapter.formatBytes(estimate) + "). Usará esta medición guardada y no volverá a escanear antes de borrar. El teléfono debe permanecer encendido y desbloqueado. Solo intenta borrar caché; nunca datos ni sesiones.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Iniciar limpieza", (dialog, which) -> startAccessibilityCleaner(targets))
                .show();
    }

    private void runGlobalCacheClear(List<CacheAppInfo> targets) {
        if (binding == null || cleaning) return;
        if (!CacheCleaner.isShizukuReady()) {
            refreshEngineUi();
            Toast.makeText(requireContext(), "CodeService no está disponible. La limpieza no se inició.", Toast.LENGTH_LONG).show();
            return;
        }
        cleaning = true;
        setCleanupUi("CodeService · usando medición visible", 0);
        String snapshotId = null;
        try {
            snapshotId = CacheCleaner.saveCleanupSnapshot(requireContext(), targets);
            requireContext().getSharedPreferences(CLEANER_PREFS, Context.MODE_PRIVATE).edit()
                    .putString("last_cleanup_engine", "codeservice").apply();
            Data input = new Data.Builder().putString(CacheCleanerWorker.KEY_SNAPSHOT_ID, snapshotId).build();
            OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(CacheCleanerWorker.class)
                    .setInputData(input).addTag(CacheCleanerWorker.TAG).build();
            requireContext().getSharedPreferences(CLEANER_PREFS, Context.MODE_PRIVATE).edit()
                    .putString(LAST_WORK_ID, request.getId().toString()).apply();
            WorkManager.getInstance(requireContext()).enqueue(request);
            observeCleanupWork();
        } catch (Exception e) {
            if (snapshotId != null) CacheCleaner.removeCleanupSnapshot(requireContext(), snapshotId);
            resetCleanupUi();
            Toast.makeText(requireContext(), "No se pudo iniciar CodeService: "
                    + (e.getMessage() == null ? "error del sistema" : e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    private void startAccessibilityCleaner(List<CacheAppInfo> targets) {
        if (binding == null || cleaning) return;
        if (!CacheCleanerAccessibilityService.isEnabled(requireContext())) {
            refreshEngineUi();
            Toast.makeText(requireContext(), "Accesibilidad no está activa. La limpieza no se inició.", Toast.LENGTH_LONG).show();
            return;
        }
        cleaning = true;
        setCleanupUi("Turbo Tasker · abriendo Ajustes", 0);
        String snapshotId = null;
        try {
            snapshotId = CacheCleaner.saveCleanupSnapshot(requireContext(), targets);
            requireContext().getSharedPreferences(CLEANER_PREFS, Context.MODE_PRIVATE).edit()
                    .putString("last_cleanup_engine", "accessibility").apply();
            CacheCleanerAccessibilityService.begin(requireContext(), snapshotId);
            accessibilityProgressHandler.removeCallbacks(accessibilityProgressPoll);
            accessibilityProgressHandler.postDelayed(accessibilityProgressPoll, 500L);
        } catch (Exception e) {
            if (snapshotId != null) CacheCleaner.removeCleanupSnapshot(requireContext(), snapshotId);
            requireContext().getSharedPreferences(CacheCleanerAccessibilityService.PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(CacheCleanerAccessibilityService.KEY_RUNNING, false).apply();
            resetCleanupUi();
            Toast.makeText(requireContext(), "No se pudo iniciar Turbo Accesibilidad: "
                    + (e.getMessage() == null ? "error del sistema" : e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    private void setCleanupUi(String label, int percent) {
        refreshEngineUi();
        binding.codesuCacheRefresh.setEnabled(false);
        binding.codesuCacheRefresh.setAlpha(0.55f);
        binding.codesuCacheProgress.setIndeterminate(false);
        binding.codesuCacheProgress.setProgress(percent);
        binding.codesuCacheProgress.setVisibility(View.VISIBLE);
        binding.codesuCacheProgressText.setVisibility(View.VISIBLE);
        binding.codesuCacheResult.setVisibility(View.GONE);
        binding.codesuCacheProgressText.setText(label + " · " + percent + "%");
        binding.codesuCacheCleanButton.setVisibility(View.VISIBLE);
        binding.codesuCacheCleanButton.setEnabled(true);
        binding.codesuCacheCleanButton.setText("Detener · " + percent + "%");
        updateKeepScreenOnFlag(true);
    }

    /** Refresca fila por fila con el tamaño real medido por el tasker (apps en vivo). */
    private void applyLiveResults(android.content.SharedPreferences prefs) {
        applyLiveResults(prefs, false);
    }

    /** Tras el rescaneo mostramos el badge del tasker con el tamaño recién medido. */
    private void applyLiveResults(android.content.SharedPreferences prefs, boolean freshSize) {
        if (binding == null || adapter == null) return;
        try {
            JSONArray rows = new JSONArray(prefs.getString(
                    LIVE_RESULTS_KEY, "[]"));
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                String pkg = row.optString("pkg", "");
                if (pkg.isEmpty()) continue;
                long after = freshSize ? -1L : row.optLong("after", -1L);
                adapter.setLiveResult(pkg, row.optString("status", ""), after);
            }
        } catch (Exception ignored) {
            // Resultados informativos: una medición fallida no detiene la tarea.
        }
    }

    private android.content.SharedPreferences getLastCleanupResults() {
        String engine = requireContext().getSharedPreferences(CLEANER_PREFS, Context.MODE_PRIVATE)
                .getString("last_cleanup_engine", "accessibility");
        String prefsName = "codeservice".equals(engine)
                ? CacheCleanerWorker.PREFS : CacheCleanerAccessibilityService.PREFS;
        return requireContext().getSharedPreferences(prefsName, Context.MODE_PRIVATE);
    }

    private void renderAccessibilityProgress(android.content.SharedPreferences prefs) {
        if (binding == null) return;
        cleaning = true;
        refreshEngineUi();
        int total = Math.max(1, prefs.getInt("total", 1));
        int current = prefs.getInt(CacheCleanerAccessibilityService.KEY_INDEX, 0);
        int percent = Math.min(99, current * 100 / total);
        String phase = prefs.getString("phase", "Turbo Accesibilidad");
        binding.codesuCacheRefresh.setEnabled(false);
        binding.codesuCacheRefresh.setAlpha(0.55f);
        binding.codesuCacheProgress.setIndeterminate(false);
        binding.codesuCacheProgress.setProgress(percent);
        binding.codesuCacheProgress.setVisibility(View.VISIBLE);
        binding.codesuCacheProgressText.setVisibility(View.VISIBLE);
        String stage = phase;
        if ("APP_INFO".equals(phase)) stage = "Abriendo ajustes de la app";
        else if ("STORAGE".equals(phase)) stage = "Esperando información de la app";
        else if ("CACHE_CONFIRM_WAIT".equals(phase)) stage = "Procesando borrado de caché";
        else if ("VERIFYING".equals(phase)) stage = "Verificando caché liberada";
        String app = prefs.getString(CacheCleanerAccessibilityService.KEY_CURRENT_APP, "");
        binding.codesuCacheProgressText.setText(stage + " · " + percent + "% · " + current + "/" + total + " apps"
                + (app == null || app.trim().isEmpty() ? "" : " · " + app));
        binding.codesuCacheCleanButton.setVisibility(View.VISIBLE);
        binding.codesuCacheCleanButton.setEnabled(true);
        binding.codesuCacheCleanButton.setText("Detener · " + percent + "%");
        updateKeepScreenOnFlag(true);
        binding.codesuCacheTotal.setText("Automatización visible de Ajustes · no apagues ni bloquees el teléfono");
    }

    private void renderAccessibilityResult(android.content.SharedPreferences prefs) {
        if (binding == null) return;
        cleaning = false;
        measurementStale = true;
        int done = prefs.getInt(CacheCleanerAccessibilityService.KEY_DONE, 0);
        int failed = prefs.getInt(CacheCleanerAccessibilityService.KEY_FAILED, 0);
        int skipped = prefs.getInt(CacheCleanerAccessibilityService.KEY_SKIPPED, 0);
        int total = Math.max(0, prefs.getInt("total", 0));
        int processed = done + failed + skipped;
        int progress = total == 0 ? 0 : Math.min(100, Math.round(processed * 100f / total));
        boolean completed = total > 0 && processed >= total;
        long freed = prefs.getLong(CacheCleanerAccessibilityService.KEY_FREED, 0L);
        String error = prefs.getString(CacheCleanerAccessibilityService.KEY_ERROR, "");
        String result = "Turbo Tasker · Accesibilidad · " + done + " limpiadas · " + skipped + " sin caché · "
                + failed + " fallidas · " + CacheAppAdapter.formatBytes(freed) + " liberados verificados";
        binding.codesuCacheProgress.setProgress(progress);
        binding.codesuCacheCleanButton.setVisibility(View.VISIBLE);
        binding.codesuCacheCleanButton.setEnabled(false);
        binding.codesuCacheCleanButton.setText("Iniciar limpieza");
        updateKeepScreenOnFlag(false);
        binding.codesuCacheProgressText.setText(completed
                ? "100% · Automatización terminada" : "Tarea detenida · " + progress + "%");
        binding.codesuCacheProgress.setVisibility(View.GONE);
        binding.codesuCacheProgressText.setVisibility(View.GONE);
        binding.codesuCacheRefresh.setEnabled(true);
        binding.codesuCacheRefresh.setAlpha(1f);
        binding.codesuCacheTotal.setText("Actualizando tamaños reales automáticamente");
        binding.codesuCacheResult.setText(result + (error == null || error.trim().isEmpty() ? "" : "\n" + error));
        binding.codesuCacheResult.setVisibility(View.VISIBLE);
        int attempted = done + failed;
        int rate = attempted == 0 ? 100 : Math.round(done * 100f / attempted);
        long target = prefs.getLong(CacheCleanerAccessibilityService.KEY_TARGET, 0L);
        int spaceRate = target <= 0L ? 0 : Math.min(100, Math.round(freed * 100f / target));
        android.content.SharedPreferences stats = requireContext().getSharedPreferences(CLEANER_PREFS, Context.MODE_PRIVATE);
        stats.edit().putInt("last_success_rate", rate).putInt("last_space_rate", spaceRate)
                .putLong("last_freed_bytes", freed).apply();
        prefs.edit().putBoolean(CacheCleanerAccessibilityService.KEY_RESULT_PENDING, false).apply();
        refreshEngineUi();
        applyLiveResults(prefs);
        Toast.makeText(requireContext(), result, Toast.LENGTH_LONG).show();
        scheduleAutoRefresh();
    }

    /** Rescanea la caché real tras limpiar, sin pedir al usuario que toque Actualizar. */
    private void scheduleAutoRefresh() {
        if (autoRefreshScheduled) return;
        autoRefreshScheduled = true;
        accessibilityProgressHandler.postDelayed(() -> {
            autoRefreshScheduled = false;
            loadCacheApps();
        }, 700L);
    }

    private void resetCleanupUi() {
        cleaning = false;
        if (binding == null) return;
        refreshEngineUi();
        binding.codesuCacheCleanButton.setVisibility(View.VISIBLE);
        binding.codesuCacheCleanButton.setText("Iniciar limpieza");
        binding.codesuCacheCleanButton.setEnabled(!measurementStale && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R);
        binding.codesuCacheRefresh.setEnabled(true);
        binding.codesuCacheRefresh.setAlpha(1f);
        binding.codesuCacheProgress.setVisibility(View.GONE);
        binding.codesuCacheProgressText.setVisibility(View.GONE);
        updateKeepScreenOnFlag(false);
    }

    private void cancelCleanup() {
        if (binding == null || !cleaning) return;
        binding.codesuCacheCleanButton.setEnabled(false);
        binding.codesuCacheCleanButton.setText("Deteniendo");
        android.content.SharedPreferences accessibility = requireContext().getSharedPreferences(
                CacheCleanerAccessibilityService.PREFS, Context.MODE_PRIVATE);
        if (accessibility.getBoolean(CacheCleanerAccessibilityService.KEY_RUNNING, false)) {
            CacheCleanerAccessibilityService.cancelByUser(requireContext());
            accessibilityProgressHandler.removeCallbacks(accessibilityProgressPoll);
            renderAccessibilityResult(requireContext().getSharedPreferences(
                    CacheCleanerAccessibilityService.PREFS, Context.MODE_PRIVATE));
            return;
        }
        String savedId = requireContext().getSharedPreferences(CLEANER_PREFS, Context.MODE_PRIVATE)
                .getString(LAST_WORK_ID, "");
        try {
            if (savedId != null && !savedId.isEmpty())
                WorkManager.getInstance(requireContext()).cancelWorkById(UUID.fromString(savedId));
            else resetCleanupUi();
        } catch (IllegalArgumentException e) {
            resetCleanupUi();
        }
    }

    private void updateKeepScreenOnFlag(boolean active) {
        // MainActivity owns the foreground-only screen flag for all CodeSu tasks.
    }
    private void observeCleanupWork() {
        if (binding == null) return;
        if (cleanupWorkLiveData != null && cleanupWorkObserver != null)
            cleanupWorkLiveData.removeObserver(cleanupWorkObserver);
        String savedId = requireContext().getSharedPreferences(CLEANER_PREFS, Context.MODE_PRIVATE)
                .getString(LAST_WORK_ID, "");
        if (savedId == null || savedId.isEmpty()) return;
        try {
            UUID workId = UUID.fromString(savedId);
            cleanupWorkLiveData = WorkManager.getInstance(requireContext()).getWorkInfoByIdLiveData(workId);
            cleanupWorkObserver = info -> renderCleanupWork(info);
            cleanupWorkLiveData.observe(getViewLifecycleOwner(), cleanupWorkObserver);
        } catch (IllegalArgumentException ignored) {
            requireContext().getSharedPreferences(CLEANER_PREFS, Context.MODE_PRIVATE).edit().remove(LAST_WORK_ID).apply();
        }
    }

    private void renderCleanupWork(WorkInfo info) {
        if (binding == null || info == null) return;
        WorkInfo.State state = info.getState();
        boolean executing = state == WorkInfo.State.RUNNING;
        boolean waiting = state == WorkInfo.State.ENQUEUED || state == WorkInfo.State.BLOCKED;
        if (executing || waiting) {
            cleaning = true;
            loading = false;
            refreshEngineUi();
            binding.codesuCacheRefresh.setEnabled(false);
            binding.codesuCacheRefresh.setAlpha(0.55f);
            binding.codesuCacheProgressText.setVisibility(View.VISIBLE);
            binding.codesuCacheCleanButton.setVisibility(View.VISIBLE);
            binding.codesuCacheCleanButton.setEnabled(true);
            if (waiting) {
                binding.codesuCacheProgress.setVisibility(View.GONE);
                String waitingText = state == WorkInfo.State.BLOCKED
                        ? "Esperando dependencia · Worker detenido"
                        : "En cola · Worker aún no iniciado";
                binding.codesuCacheCleanButton.setText("Detener");
                binding.codesuCacheProgressText.setText(waitingText);
                binding.codesuCacheTotal.setText(waitingText);
                updateKeepScreenOnFlag(false);
                return;
            }
            applyLiveResults(requireContext().getSharedPreferences(
                    CacheCleanerWorker.PREFS, Context.MODE_PRIVATE));
            binding.codesuCacheProgress.setIndeterminate(false);
            binding.codesuCacheProgress.setVisibility(View.VISIBLE);
            Data progress = info.getProgress();
            int percent = progress.getInt(CacheCleanerWorker.KEY_PERCENT, 0);
            String phase = progress.getString(CacheCleanerWorker.KEY_PHASE);
            String current = progress.getString(CacheCleanerWorker.KEY_CURRENT);
            binding.codesuCacheProgress.setProgress(percent);
            binding.codesuCacheCleanButton.setText("Detener · " + percent + "%");
            updateKeepScreenOnFlag(true);
            int completed = progress.getInt(CacheCleanerWorker.KEY_CLEARED, 0);
            int total = progress.getInt(CacheCleanerWorker.KEY_FAILED, 0);
            int currentIndex = Math.min(total, completed + 1);
            boolean commandRunning = "EJECUTANDO · Package Manager".equals(phase);
            binding.codesuCacheProgressText.setText((phase == null ? "Estado de la orden" : phase)
                    + (commandRunning && total > 0 ? " · app " + currentIndex + "/" + total : "")
                    + " · " + percent + "%" + (current == null || current.isEmpty() ? "" : " · " + current));
            binding.codesuCacheTotal.setText("La limpieza continúa aunque salgas de CodeSu");
            return;
        }
        cleaning = false;
        binding.codesuCacheCleanButton.setVisibility(View.VISIBLE);
        binding.codesuCacheCleanButton.setEnabled(false);
        binding.codesuCacheCleanButton.setText("Iniciar limpieza");
        updateKeepScreenOnFlag(false);
        binding.codesuCacheRefresh.setEnabled(true);
        binding.codesuCacheRefresh.setAlpha(1f);
        binding.codesuCacheTotal.setText("Actualizando tamaños reales automáticamente");
        if (!state.isFinished()) return;
        applyLiveResults(requireContext().getSharedPreferences(
                CacheCleanerWorker.PREFS, Context.MODE_PRIVATE));
        measurementStale = true;
        String workId = info.getId().toString();
        String lastShown = requireContext().getSharedPreferences(CLEANER_PREFS, Context.MODE_PRIVATE)
                .getString("last_cleanup_shown_id", "");
        if (workId.equals(lastShown)) return;
        Data output = info.getOutputData();
        int cleared = output.getInt(CacheCleanerWorker.KEY_CLEARED, 0);
        int failed = output.getInt(CacheCleanerWorker.KEY_FAILED, 0);
        long freed = output.getLong(CacheCleanerWorker.KEY_FREED, 0L);
        String error = output.getString(CacheCleanerWorker.KEY_ERROR);
        String result = state == WorkInfo.State.SUCCEEDED && failed == 0
                ? "Limpieza completada · " + cleared + " apps verificadas · " + CacheAppAdapter.formatBytes(freed) + " liberados verificados"
                : state == WorkInfo.State.SUCCEEDED
                ? "Limpieza parcial · " + cleared + " apps verificadas · " + CacheAppAdapter.formatBytes(freed) + " liberados verificados"
                : state == WorkInfo.State.CANCELLED ? "Limpieza cancelada por el usuario"
                : "Limpieza no completada · " + (error == null ? "CodeService no confirmó el borrado." : error);
        binding.codesuCacheProgress.setProgress(state == WorkInfo.State.SUCCEEDED ? 100 : 0);
        binding.codesuCacheProgressText.setText(state == WorkInfo.State.SUCCEEDED ? "100% · Tarea finalizada" : "Limpieza detenida");
        binding.codesuCacheResult.setText(result + (failed > 0 ? " · " + failed + " órdenes rechazadas" : "")
                + (error == null || error.trim().isEmpty() ? "" : "\n" + error));
        binding.codesuCacheResult.setVisibility(View.VISIBLE);
        binding.codesuCacheProgress.setVisibility(View.GONE);
        binding.codesuCacheProgressText.setVisibility(View.GONE);
        requireContext().getSharedPreferences(CLEANER_PREFS, Context.MODE_PRIVATE).edit()
                .putString("last_cleanup_shown_id", workId).apply();
        refreshEngineUi();
        Toast.makeText(requireContext(), result, Toast.LENGTH_LONG).show();
        scheduleAutoRefresh();
        offerAccessibilityHandoff();
    }

    /** Apps que CodeService no pudo confirmar se ofrecen al motor de Accesibilidad. */
    private void offerAccessibilityHandoff() {
        if (binding == null || adapter == null || cleaning) return;
        try {
            JSONArray rows = new JSONArray(requireContext().getSharedPreferences(
                    CacheCleanerWorker.PREFS, Context.MODE_PRIVATE).getString(CacheCleanerWorker.KEY_RESULTS, "[]"));
            java.util.Set<String> unresolved = new java.util.HashSet<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row != null && "failed".equals(row.optString("status"))) unresolved.add(row.optString("pkg"));
            }
            if (unresolved.isEmpty() || !CacheCleanerAccessibilityService.isEnabled(requireContext())) return;
            List<CacheAppInfo> pending = new java.util.ArrayList<>();
            for (CacheAppInfo app : adapter.getApps()) if (unresolved.contains(app.packageName)) pending.add(app);
            if (pending.isEmpty()) return;
            new AlertDialog.Builder(requireContext())
                    .setTitle("Completar con Accesibilidad")
                    .setMessage(pending.size() + " apps no pudieron confirmarse por CodeService. "
                            + "Accesibilidad puede pulsar \"Borrar caché\" en Ajustes para esas apps (nunca \"Borrar datos\").")
                    .setNegativeButton("Ahora no", null)
                    .setPositiveButton("Continuar", (d, w) -> startAccessibilityCleaner(pending))
                    .show();
        } catch (Exception ignored) {
            // Oferta opcional: nunca interrumpe el resultado.
        }
    }

    // ---------------- Eliminador de basura (CodeService AIDL, medición real) ----------------

    private void scanJunkAndConfirm() {
        if (binding == null || cleaning) return;
        if (!CacheCleaner.isShizukuReady()) {
            refreshEngineUi();
            Toast.makeText(requireContext(), "CodeService no está disponible.", Toast.LENGTH_LONG).show();
            return;
        }
        binding.codesuJunkButton.setEnabled(false);
        binding.codesuJunkButton.setText("Escaneando basura real…");
        App.executorService.execute(() -> {
            JSONObject scan = ShizukuPlusUtils.scanJunk();
            runOnUi(() -> showJunkDialog(scan));
        });
    }

    private void runOnUi(Runnable action) {
        if (getActivity() != null) getActivity().runOnUiThread(() -> { if (binding != null) action.run(); });
    }

    private void resetJunkButton() {
        binding.codesuJunkButton.setEnabled(true);
        binding.codesuJunkButton.setText("Eliminar basura (escaneo real)");
    }

    private void showJunkDialog(JSONObject scan) {
        resetJunkButton();
        String error = scan.optString("error", "");
        if (!error.isEmpty()) {
            Toast.makeText(requireContext(), error, Toast.LENGTH_LONG).show();
            return;
        }
        JSONArray items = scan.optJSONArray("items");
        if (items == null || items.length() == 0) {
            Toast.makeText(requireContext(), "No se encontró basura.", Toast.LENGTH_SHORT).show();
            return;
        }
        int n = items.length();
        String[] labels = new String[n];
        String[] ids = new String[n];
        boolean[] checked = new boolean[n];
        long[] bytes = new long[n];
        for (int i = 0; i < n; i++) {
            JSONObject item = items.optJSONObject(i);
            ids[i] = item.optString("id");
            bytes[i] = item.optLong("bytes");
            labels[i] = item.optString("label") + " · " + CacheAppAdapter.formatBytes(bytes[i]);
            checked[i] = item.optBoolean("safe", false) && bytes[i] > 0L;
        }
        String note = scan.optBoolean("androidDataAccess", true) ? ""
                : "\nAndroid no permitió leer Android/data desde el servicio; la caché externa puede estar subestimada.";
        new AlertDialog.Builder(requireContext())
                .setTitle("Basura real · " + CacheAppAdapter.formatBytes(scan.optLong("total")))
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setMessage(note.isEmpty() ? null : note.trim())
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Eliminar", (d, w) -> {
                    StringBuilder csv = new StringBuilder();
                    for (int i = 0; i < n; i++) if (checked[i]) csv.append(csv.length() == 0 ? "" : ",").append(ids[i]);
                    if (csv.length() == 0) return;
                    runJunkClean(csv.toString());
                })
                .show();
    }

    private void runJunkClean(String idsCsv) {
        binding.codesuJunkButton.setEnabled(false);
        binding.codesuJunkButton.setText("Eliminando basura…");
        App.executorService.execute(() -> {
            JSONObject result = ShizukuPlusUtils.cleanJunk(idsCsv);
            runOnUi(() -> {
                resetJunkButton();
                String error = result.optString("error", "");
                String text = error.isEmpty()
                        ? "Basura eliminada · " + CacheAppAdapter.formatBytes(result.optLong("freed"))
                        + " liberados reales · " + result.optLong("files") + " elementos"
                        : "Limpieza de basura no completada · " + error;
                binding.codesuCacheResult.setText(text);
                binding.codesuCacheResult.setVisibility(View.VISIBLE);
                Toast.makeText(requireContext(), text, Toast.LENGTH_LONG).show();
                measurementStale = true;
                scheduleAutoRefresh();
            });
        });
    }

    // ---------------- Diagnóstico de Cache Engine ----------------

    private void showEngineDiagnostics() {
        if (binding == null) return;
        binding.codesuEngineDiagButton.setEnabled(false);
        binding.codesuEngineDiagButton.setText("Diagnosticando…");
        final Context appContext = requireContext().getApplicationContext();
        App.executorService.execute(() -> {
            JSONObject probe = ShizukuPlusUtils.engineProbe();
            String log = com.codehub.app.codesu.engine.EngineLog.tail(appContext, 6000);
            String report;
            try { report = probe.toString(2); } catch (Exception e) { report = probe.toString(); }
            final String full = "== Dispositivo ==\n" + report + "\n\n== Bitácora ==\n" + log;
            runOnUi(() -> {
                binding.codesuEngineDiagButton.setEnabled(true);
                binding.codesuEngineDiagButton.setText("Diagnóstico del motor");
                new AlertDialog.Builder(requireContext())
                        .setTitle("Diagnóstico de Cache Engine")
                        .setMessage(full)
                        .setNegativeButton("Cerrar", null)
                        .setNeutralButton("Enviar al bot", (d, w) -> {
                            com.codehub.app.codesu.engine.BotReporter.report(appContext, "CE-DIAG",
                                    "Diagnóstico manual de Cache Engine", full, false, true);
                            Toast.makeText(requireContext(), "Diagnóstico enviado al bot", Toast.LENGTH_SHORT).show();
                        })
                        .setPositiveButton("Copiar", (d, w) -> {
                            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                                    requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
                            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("Cache Engine", full));
                            Toast.makeText(requireContext(), "Diagnóstico copiado", Toast.LENGTH_SHORT).show();
                        })
                        .show();
            });
        });
    }
}
