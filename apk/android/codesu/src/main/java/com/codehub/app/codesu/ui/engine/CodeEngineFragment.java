package com.codehub.app.codesu.ui.engine;

import android.Manifest;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import com.codehub.app.codesu.R;
import com.codehub.app.codesu.databinding.FragmentCodeEngineBinding;
import com.codehub.app.codesu.util.GameList;
import com.codehub.app.codesu.util.CodeSuEmbeddedServer;
import com.codehub.app.codesu.util.CodeSuWirelessAdb;
import com.codehub.app.codesu.util.CacheCleaner;
import com.codehub.app.codesu.util.CodeEngine;
import com.codehub.app.codesu.util.PowerGuard;
import com.codehub.app.codesu.util.ShizukuPlusUtils;

import java.util.ArrayList;
import java.util.List;

import rikka.shizuku.Shizuku;

/** Conexión ADB guiada y preparación manual, acotada, de una sesión de juego. */
public class CodeEngineFragment extends Fragment {

    private static final int REQUEST_ADB_NOTIFICATIONS = 7401;
    private static final int REQUEST_GAME_NOTIFICATIONS = 7402;

    private FragmentCodeEngineBinding binding;
    private final List<String> gamePackages = new ArrayList<>();
    private boolean taskRunning;
    private boolean updatingGameToggle;
    private boolean awaitingUsagePermission;
    private ObjectAnimator serviceDotAnimator;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentCodeEngineBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        binding.engineWirelessPair.setOnClickListener(v -> startWirelessPairing());
        binding.engineShizukuOpen.setOnClickListener(v -> startEmbeddedRootServer());
        binding.engineShizukuPermission.setOnClickListener(v -> showPairingCodeEntry());
        binding.engineStart.setOnClickListener(v -> startSelectedEngine());
        binding.engineConnectionRefresh.setOnClickListener(v -> refreshConnection());
        binding.engineGameRefresh.setOnClickListener(v -> refreshGames());
        binding.engineGamePrepare.setOnClickListener(v -> confirmPrepareGame());
        binding.engineGameLaunch.setOnClickListener(v -> launchSelectedGame());
        updatingGameToggle = true;
        binding.engineGameAuto.setChecked(CodeEngine.isGameDetectionEnabled(requireContext()));
        updatingGameToggle = false;
        binding.engineGameAuto.setOnCheckedChangeListener((button, checked) -> {
            if (!updatingGameToggle) onGameAutomationChanged(checked);
        });
        renderGameAutomationState();
        refreshConnection();
        refreshGames();
    }

    @Override
    public void onStart() {
        super.onStart();
        Shizuku.addBinderReceivedListenerSticky(binderListener);
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshConnection();
        refreshGames();
        renderGameAutomationState();
        if (awaitingUsagePermission) {
            awaitingUsagePermission = false;
            if (CacheCleaner.hasUsageAccess(requireContext())) startGameAutomationAfterPermissions();
            else showResult("El modo automático sigue apagado: permite Acceso de uso para detectar juegos.");
        }
    }

    @Override
    public void onStop() {
        stopServiceDotAnimation();
        Shizuku.removeBinderReceivedListener(binderListener);
        super.onStop();
    }

    private final Shizuku.OnBinderReceivedListener binderListener = this::refreshConnection;

    @Override
    public void onDestroyView() {
        stopServiceDotAnimation();
        binding = null;
        gamePackages.clear();
        super.onDestroyView();
    }

    private void refreshConnection() {
        if (binding == null || !isAdded()) return;
        binding.engineModeStatus.setText("CodeSu · servidor integrado · Root o ADB inalámbrico con código");
        boolean alive = CodeSuEmbeddedServer.isConnected();
        boolean authorized = CodeSuEmbeddedServer.isAuthorized();
        if (!alive) {
            binding.engineShizukuStatus.setText(CodeSuWirelessAdb.isPaired(requireContext())
                    ? "CodeService desconectado · hay ADB guardado; toca Conectar tareas para recuperarlo."
                    : "CodeService desconectado · inicia con Root o empareja ADB inalámbrico.");
            binding.engineShizukuStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_text_secondary));
            setServiceDot(false, false);
            binding.engineShizukuPermission.setText("Ingresar código desde notificación");
            binding.engineAccessMatrix.setText("Empareja una vez desde Depuración inalámbrica. CodeSu recibe el código de seis dígitos en una notificación, crea la identidad ADB local y arranca su servidor Binder como shell. Android puede revocar la sesión si el usuario desactiva u olvida el emparejamiento.");
            return;
        }
        if (authorized) {
            binding.engineShizukuPermission.setText("Volver a emparejar ADB");
            if (ShizukuPlusUtils.isCodeServiceConnected()) {
                binding.engineShizukuStatus.setText("CodeService activo · " + CodeSuEmbeddedServer.backend() + " · CodeHub autorizado.");
                binding.engineShizukuStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_service_active));
                setServiceDot(true, true);
                binding.engineAccessMatrix.setText("CodeService activo · Binder y servicio AIDL verificados · modo " + CodeSuEmbeddedServer.backend() + ". Cache Cleaner, KillMyApps y tareas permitidas usan el mismo servicio local.");
            } else {
                binding.engineShizukuStatus.setText("CodeService autorizado · falta iniciar el servicio de tareas.");
                binding.engineShizukuStatus.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.holo_orange_dark));
                setServiceDot(true, false);
                binding.engineAccessMatrix.setText("El Binder y el permiso están listos. Toca «Conectar tareas CodeSu» para enlazar el servicio AIDL antes de mostrar el estado activo.");
            }
        } else {
            binding.engineShizukuStatus.setText("CodeService detectado · falta autorización de CodeHub.");
            binding.engineShizukuStatus.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.holo_orange_dark));
            setServiceDot(true, false);
            binding.engineShizukuPermission.setText("Ingresar código desde notificación");
            binding.engineAccessMatrix.setText("El Binder respondió sin permiso de cliente. Actualiza CodeHub a un APK que declare API_V23 y vuelve a iniciar el servidor desde CodeSu.");
        }
    }

    private void setServiceDot(boolean connected, boolean authorized) {
        if (binding == null || !isAdded()) return;
        stopServiceDotAnimation();
        int color = ContextCompat.getColor(requireContext(), authorized
                ? R.color.codesu_service_active
                : connected ? android.R.color.holo_orange_dark : R.color.codesu_text_secondary);
        binding.engineServiceStatusDot.setBackgroundTintList(ColorStateList.valueOf(color));
        binding.engineServiceStatusDot.setAlpha(1f);
        if (authorized) {
            serviceDotAnimator = ObjectAnimator.ofFloat(binding.engineServiceStatusDot, View.ALPHA, 1f, 0.3f, 1f);
            serviceDotAnimator.setDuration(1000L);
            serviceDotAnimator.setRepeatCount(ValueAnimator.INFINITE);
            serviceDotAnimator.start();
        }
    }

    private void stopServiceDotAnimation() {
        if (serviceDotAnimator != null) {
            serviceDotAnimator.cancel();
            serviceDotAnimator = null;
        }
    }

    private void startEmbeddedRootServer() {
        if (!isAdded() || binding == null) return;
        android.content.Context appContext = requireContext().getApplicationContext();
        binding.engineProgress.setVisibility(View.VISIBLE);
        binding.engineShizukuOpen.setEnabled(false);
        new Thread(() -> {
            String result = CodeSuEmbeddedServer.startAsRoot(appContext);
            new Handler(Looper.getMainLooper()).post(() -> {
                if (!isAdded() || binding == null) return;
                binding.engineProgress.setVisibility(View.GONE);
                binding.engineShizukuOpen.setEnabled(true);
                refreshConnection();
                showResult(result);
            });
        }, "codesu-embedded-server-root").start();
    }

    private void startSelectedEngine() {
        if (!isAdded() || binding == null) return;
        binding.engineStart.setEnabled(false);
        binding.engineProgress.setVisibility(View.VISIBLE);
        android.content.Context appContext = requireContext().getApplicationContext();
        new Thread(() -> {
            boolean serverReady = CodeSuEmbeddedServer.isConnected();
            if (!serverReady && CodeSuWirelessAdb.isPaired(appContext)) {
                try {
                    serverReady = CodeSuWirelessAdb.reconnectAndStartServer(
                            appContext, ignored -> kotlin.Unit.INSTANCE);
                } catch (Exception ignored) {
                    serverReady = false;
                }
            }
            boolean started = serverReady && ShizukuPlusUtils.startCodeSuService();
            String label = "Servicio de tareas CodeSu";
            boolean result = started;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (!isAdded() || binding == null) return;
                binding.engineProgress.setVisibility(View.GONE);
                binding.engineStart.setEnabled(true);
                refreshConnection();
                showResult(result ? label + " iniciado y verificado."
                        : "Inicia el servidor con Root o empareja ADB inalámbrico desde la notificación; después vuelve a conectar las tareas.");
            });
        }, "codesu-engine-start").start();
    }

    private void startWirelessPairing() {
        if (!isAdded()) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            showResult("ADB inalámbrico con emparejamiento por código requiere Android 11 o posterior.");
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                requireContext(), Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_ADB_NOTIFICATIONS);
            return;
        }
        beginWirelessPairing();
    }

    private void beginWirelessPairing() {
        if (!isAdded()) return;
        if (!CodeSuWirelessAdb.notificationsAllowed(requireContext())) {
            showResult("Activa las notificaciones de CodeHub para introducir el código sin cerrar el diálogo de Android.");
            return;
        }
        CodeSuWirelessAdb.beginPairing(requireContext(), true);
        showResult("En Depuración inalámbrica, toca «Emparejar dispositivo con código» y escribe el código en la notificación de CodeSu.");
    }

    private void showPairingCodeEntry() {
        if (!isAdded()) return;
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                requireContext(), Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_ADB_NOTIFICATIONS);
            return;
        }
        if (!CodeSuWirelessAdb.notificationsAllowed(requireContext())) {
            showResult("Permite las notificaciones de CodeHub en Ajustes para recibir el código ADB.");
            return;
        }
        CodeSuWirelessAdb.showCodeEntry(requireContext(), "Abre el diálogo de emparejamiento de Android y responde con sus seis dígitos.");
        showResult("Entrada de código lista en la notificación de CodeSu.");
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (!isAdded()) return;
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (requestCode == REQUEST_GAME_NOTIFICATIONS) {
            if (granted) requestGameUsageAccess();
            else showResult("El modo automático requiere notificaciones para informar el estado de la tarea.");
            return;
        }
        if (requestCode != REQUEST_ADB_NOTIFICATIONS) return;
        if (granted) beginWirelessPairing();
        else showResult("Sin permiso de notificaciones CodeSu no puede recibir el código mientras Android muestra el diálogo de emparejamiento.");
    }

    private void onGameAutomationChanged(boolean enabled) {
        if (!enabled) {
            CodeEngine.setGameDetectionEnabled(requireContext(), false);
            renderGameAutomationState();
            showResult("Detección automática de juegos desactivada.");
            return;
        }
        setGameToggle(false);
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                requireContext(), Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_GAME_NOTIFICATIONS);
            return;
        }
        requestGameUsageAccess();
    }

    private void requestGameUsageAccess() {
        if (!CacheCleaner.hasUsageAccess(requireContext())) {
            awaitingUsagePermission = true;
            try {
                startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
            } catch (RuntimeException error) {
                awaitingUsagePermission = false;
                showResult("Android no abrió Acceso de uso. Actívalo desde Ajustes · Acceso especial.");
            }
            return;
        }
        startGameAutomationAfterPermissions();
    }

    private void startGameAutomationAfterPermissions() {
        if (binding == null || !isAdded()) return;
        if (!CodeSuEmbeddedServer.isAuthorized()) {
            renderGameAutomationState();
            showResult("Inicia CodeService con Root o ADB y autoriza CodeHub antes de activar la preparación automática.");
            return;
        }
        binding.engineGameAuto.setEnabled(false);
        binding.engineProgress.setVisibility(View.VISIBLE);
        binding.engineGameAutoStatus.setText("Conectando CodeService AIDL…");
        android.content.Context appContext = requireContext().getApplicationContext();
        new Thread(() -> {
            boolean connected = ShizukuPlusUtils.startCodeSuService();
            String error = ShizukuPlusUtils.getLastServiceError();
            new Handler(Looper.getMainLooper()).post(() -> {
                if (binding == null || !isAdded()) return;
                binding.engineProgress.setVisibility(View.GONE);
                binding.engineGameAuto.setEnabled(true);
                if (connected) {
                    CodeEngine.setGameDetectionEnabled(appContext, true);
                    setGameToggle(true);
                    showResult("Modo automático activo. Al abrir un juego reconocido, CodeService preparará las apps seleccionadas en segundo plano.");
                } else {
                    setGameToggle(false);
                    showResult(error == null || error.trim().isEmpty()
                            ? "CodeService no conectó su AIDL; el modo automático quedó apagado."
                            : "CodeService no conectó: " + error);
                }
                renderGameAutomationState();
            });
        }, "codesu-game-mode-connect").start();
    }

    private void setGameToggle(boolean checked) {
        if (binding == null) return;
        updatingGameToggle = true;
        binding.engineGameAuto.setChecked(checked);
        updatingGameToggle = false;
        renderGameAutomationState();
    }

    private void renderGameAutomationState() {
        if (binding == null || !isAdded()) return;
        boolean enabled = CodeEngine.isGameDetectionEnabled(requireContext());
        boolean usage = CacheCleaner.hasUsageAccess(requireContext());
        boolean server = CodeSuEmbeddedServer.isAuthorized();
        boolean service = ShizukuPlusUtils.isCodeServiceConnected();
        binding.engineGameAutoStatus.setText(enabled
                ? (!usage ? "Pausado · concede Acceso de uso en Ajustes."
                    : !server ? "Pausado · inicia y autoriza el servidor CodeSu."
                    : service ? "Activo · CodeService AIDL conectado · Selection y exclusiones respetadas."
                    : "Activo · CodeService enlazará su AIDL al ejecutar la tarea.")
                : "Desactivado · requiere Acceso de uso, notificaciones y CodeService autorizado.");
    }

    private void refreshGames() {
        if (binding == null || !isAdded()) return;
        gamePackages.clear();
        List<String> labels = new ArrayList<>();
        PackageManager pm = requireContext().getPackageManager();
        for (String pkg : GameList.sorted(requireContext())) {
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            if (launch == null) continue;
            try {
                ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                gamePackages.add(pkg);
                labels.add(pm.getApplicationLabel(info) + " · " + pkg);
            } catch (PackageManager.NameNotFoundException ignored) {
                // La lista guardada puede contener juegos que ya se desinstalaron.
            }
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_spinner_item, labels.isEmpty()
                        ? java.util.Collections.singletonList("No se detectaron juegos compatibles") : labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        binding.engineGameSpinner.setAdapter(adapter);
        boolean available = !gamePackages.isEmpty();
        binding.engineGameSpinner.setEnabled(available && !taskRunning);
        binding.engineGamePrepare.setEnabled(available && !taskRunning);
        binding.engineGameLaunch.setEnabled(available && !taskRunning);
        if (!available) showResult("Instala un juego reconocido o agrega su paquete a la lista de CodeSu.");
    }

    private String selectedGamePackage() {
        if (binding == null) return null;
        int position = binding.engineGameSpinner.getSelectedItemPosition();
        return position >= 0 && position < gamePackages.size() ? gamePackages.get(position) : null;
    }

    private void confirmPrepareGame() {
        String game = selectedGamePackage();
        if (game == null) {
            showResult("No hay un juego compatible seleccionado.");
            return;
        }
        new AlertDialog.Builder(requireContext())
                .setTitle("Preparar sesión")
                .setMessage("CodeSu intentará cerrar las apps elegibles según tu selección y nivel de cierre. Mantendrá el juego elegido, otros juegos reconocidos, CodeHub y paquetes críticos. Android puede volver a iniciar procesos y no se garantiza liberar una cantidad concreta de RAM.\n\n¿Ejecutar una vez ahora?")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Preparar", (dialog, which) -> runPreparation(game))
                .show();
    }

    private void runPreparation(String gamePackage) {
        if (binding == null || taskRunning) return;
        taskRunning = true;
        binding.engineProgress.setVisibility(View.VISIBLE);
        binding.engineGamePrepare.setEnabled(false);
        binding.engineGameLaunch.setEnabled(false);
        binding.engineGameSpinner.setEnabled(false);
        showResult("Enviando tarea al motor configurado…");
        PowerGuard.killBackgroundApps(requireContext().getApplicationContext(), gamePackage,
                "preparación manual de juego", success -> {
                    if (binding == null || !isAdded()) return;
                    taskRunning = false;
                    binding.engineProgress.setVisibility(View.GONE);
                    refreshGames();
                    showResult(success
                            ? "Solicitud completada por el motor. Android decide qué procesos terminarán y si vuelven a iniciarse."
                            : "No se confirmó la operación. Comprueba el motor Root/Shizuku y sus permisos en Ajustes.");
                });
    }

    private void launchSelectedGame() {
        String pkg = selectedGamePackage();
        if (pkg == null) {
            showResult("No hay un juego compatible seleccionado.");
            return;
        }
        Intent launch = requireContext().getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) {
            refreshGames();
            showResult("El juego ya no está disponible. Actualiza la lista.");
            return;
        }
        try {
            startActivity(launch);
        } catch (RuntimeException error) {
            showResult("No se pudo abrir el juego.");
        }
    }

    private void showResult(String message) {
        if (binding != null) binding.engineResult.setText(message);
    }
}
