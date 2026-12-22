package com.codehub.app.codesu.ui.engine;

import android.Manifest;
import android.content.Intent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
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
import android.graphics.Typeface;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import com.codehub.app.codesu.R;
import com.codehub.app.codesu.databinding.FragmentCodeEngineBinding;
import com.codehub.app.codesu.util.GameList;
import com.codehub.app.codesu.util.CodeSuEmbeddedServer;
import com.codehub.app.codesu.util.CodeSuServerProfile;
import com.codehub.app.codesu.util.CodeSuWirelessAdb;
import com.codehub.app.codesu.util.CacheCleaner;
import com.codehub.app.codesu.ui.dialog.CodeSuDialog;
import com.codehub.app.codesu.util.CodeEngine;
import com.codehub.app.codesu.util.PowerGuard;
import com.codehub.app.codesu.util.ShizukuPlusUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import rikka.shizuku.Shizuku;

/** Conexión ADB guiada y preparación manual, acotada, de una sesión de juego. */
public class CodeEngineFragment extends Fragment {

    private static final int REQUEST_ADB_NOTIFICATIONS = 7401;
    private static final int REQUEST_GAME_NOTIFICATIONS = 7402;
    private static final int REQUEST_CODESERVICE_NOTIFICATIONS = 7403;
    private static final int SHIZUKU_PERMISSION_FLAG_ALLOWED = 1 << 1;
    private static final int SHIZUKU_PERMISSION_FLAG_DENIED = 1 << 2;
    private static final int SHIZUKU_PERMISSION_FLAGS_MASK = SHIZUKU_PERMISSION_FLAG_ALLOWED
            | SHIZUKU_PERMISSION_FLAG_DENIED;
    private static final String SHIZUKU_CLIENT_PERMISSION = "moe.shizuku.manager.permission.API_V23";

    private FragmentCodeEngineBinding binding;
    private final List<String> gamePackages = new ArrayList<>();
    private boolean taskRunning;
    private boolean updatingGameToggle;
    private boolean awaitingUsagePermission;
    private boolean updatingKeepAliveToggle;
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
        binding.engineGuide.setOnClickListener(v -> {
            androidx.navigation.Navigation.findNavController(v)
                    .navigate(R.id.navigation_code_service_guide);
        });
        binding.engineSamsungRootGuide.setOnClickListener(v -> showSamsungRootGuide());
        binding.engineShizukuOpen.setOnClickListener(v -> startEmbeddedRootServer());
        binding.engineShizukuPermission.setOnClickListener(v -> showPairingCodeEntry());
        binding.engineStart.setOnClickListener(v -> startSelectedEngine());
        binding.engineAdbCommand.setOnClickListener(v -> showAdbStartCommand());
        binding.engineStopServerSlider.setLabel("Desliza para detener CodeService");
        binding.engineStopServerSlider.setOnSlideCompleteListener(() -> {
            if (!taskRunning) stopEmbeddedServer();
        });
        binding.engineConnectionRefresh.setOnClickListener(v -> refreshConnection());
        binding.engineReviveServer.setOnClickListener(v -> reviveSavedServer());
        binding.engineDeveloperOptions.setOnClickListener(v -> CodeSuWirelessAdb.openDeveloperOptions(requireContext()));
        binding.engineGameRefresh.setOnClickListener(v -> refreshGames());
        binding.engineGamePrepareSlider.setLabel("Desliza para preparar la sesión");
        binding.engineGamePrepareSlider.setOnSlideCompleteListener(() -> {
            String game = selectedGamePackage();
            if (game == null) showResult("No hay un juego compatible seleccionado.");
            else runPreparation(game);
        });
        binding.engineGameLaunch.setOnClickListener(v -> launchSelectedGame());
        binding.enginePrivilegedApps.setOnClickListener(v -> showPrivilegedApps());
        binding.engineCacheOpen.setOnClickListener(v ->
                androidx.navigation.Navigation.findNavController(v).navigate(R.id.navigation_cache));
        updatingKeepAliveToggle = true;
        binding.engineCodeserviceKeepAlive.setChecked(
                CodeEngine.isCodeServiceKeepAliveEnabled(requireContext()));
        updatingKeepAliveToggle = false;
        binding.engineCodeserviceKeepAlive.setOnCheckedChangeListener((button, checked) -> {
            if (!updatingKeepAliveToggle) onKeepAliveChanged(checked);
        });
        updatingGameToggle = true;
        binding.engineGameAuto.setChecked(CodeEngine.isGameDetectionEnabled(requireContext()));
        updatingGameToggle = false;
        binding.engineGameAuto.setOnCheckedChangeListener((button, checked) -> {
            if (!updatingGameToggle) onGameAutomationChanged(checked);
        });
        renderGameAutomationState();
        renderKeepAliveState();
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
        renderKeepAliveState();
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
            binding.engineStopServerSlider.setVisibility(View.GONE);
            binding.engineAdbCommand.setEnabled(true);
            binding.engineShizukuStatus.setText(CodeSuWirelessAdb.isPaired(requireContext())
                    ? "CodeService desconectado · hay ADB guardado; toca Conectar tareas para recuperarlo."
                    : "CodeService desconectado · inicia con Root o empareja ADB inalámbrico.");
            binding.engineShizukuStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_text_secondary));
            setServiceDot(false, false);
            binding.engineShizukuPermission.setText("Ingresar código desde notificación");
            binding.engineAccessMatrix.setText("Empareja una vez desde Depuración inalámbrica. CodeSu recibe el código de seis dígitos en una notificación, crea la identidad ADB local y arranca su servidor Binder como shell. Android puede revocar la sesión si el usuario desactiva u olvida el emparejamiento.");
            renderKeepAliveState();
            return;
        }
        binding.engineAdbCommand.setEnabled(false);
        binding.engineStopServerSlider.setVisibility(authorized ? View.VISIBLE : View.GONE);
        binding.engineStopServerSlider.setEnabled(!taskRunning);
        if (authorized) {
            binding.engineShizukuPermission.setText("Volver a emparejar ADB");
            if (ShizukuPlusUtils.isCodeServiceConnected()) {
                binding.engineShizukuStatus.setText("CodeService activo · " + CodeSuEmbeddedServer.backend() + " · CodeHub autorizado.");
                binding.engineShizukuStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_service_active));
                setServiceDot(true, true);
                binding.engineAccessMatrix.setText("CodeService activo · Binder y servicio AIDL verificados · modo " + CodeSuEmbeddedServer.backend() + ". Cache Cleaner, KillMyApps y tareas permitidas usan el mismo servicio local.");
            } else {
                binding.engineShizukuStatus.setText("CodeService autorizado · falta iniciar el servicio de tareas.");
                binding.engineShizukuStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_text_primary));
                setServiceDot(true, false);
                binding.engineAccessMatrix.setText("El Binder y el permiso están listos. Toca «Conectar tareas CodeSu» para enlazar el servicio AIDL antes de mostrar el estado activo.");
            }
        } else {
            binding.engineShizukuStatus.setText("CodeService detectado · falta autorización de CodeHub.");
            binding.engineShizukuStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_text_primary));
            setServiceDot(true, false);
            binding.engineShizukuPermission.setText("Ingresar código desde notificación");
            binding.engineAccessMatrix.setText("El Binder respondió sin permiso de cliente. Actualiza CodeHub a un APK que declare API_V23 y vuelve a iniciar el servidor desde CodeSu.");
        }
        renderKeepAliveState();
    }

    private void setServiceDot(boolean connected, boolean authorized) {
        if (binding == null || !isAdded()) return;
        stopServiceDotAnimation();
        int color = ContextCompat.getColor(requireContext(), authorized
                ? R.color.codesu_service_active
                : R.color.codesu_text_primary);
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

    private void reviveSavedServer() {
        if (!isAdded() || binding == null) return;
        android.content.Context appContext = requireContext().getApplicationContext();
        binding.engineReviveServer.setEnabled(false);
        binding.engineProgress.setVisibility(View.VISIBLE);
        binding.engineShizukuStatus.setText("Reviviendo servidor guardado...");
        binding.engineShizukuStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_service_active));
        new Thread(() -> {
            boolean ok = CodeSuEmbeddedServer.ensureStarted(appContext, true);
            if (!ok && CodeSuWirelessAdb.isPaired(appContext)) {
                ok = CodeSuWirelessAdb.reconnectAndStartServer(appContext, false);
            }
            // Bind AIDL off the main thread: the callback waits on MAIN_HANDLER.
            boolean connected = ok && ShizukuPlusUtils.startCodeSuService();
            String detail = ShizukuPlusUtils.getLastServiceError();
            boolean transientFailure = ShizukuPlusUtils.isLastBindTransient();
            String result;
            if (connected) {
                result = "Servidor CodeService recuperado y tareas enlazadas.";
            } else if (!ok) {
                result = CodeSuWirelessAdb.isPaired(appContext)
                        ? "Conexión transitoria: activa WiFi + Depuración inalámbrica y toca Revivir servidor de nuevo."
                        : "No hay servidor guardado. Inicia con Root o empareja ADB una vez.";
            } else if (transientFailure) {
                result = "Conexión transitoria: el Binder cayó al revivir. " + detail;
            } else {
                result = "Servidor activo, pero el enlace AIDL no respondió: " + detail;
            }
            new Handler(Looper.getMainLooper()).post(() -> {
                if (!isAdded() || binding == null) return;
                binding.engineProgress.setVisibility(View.GONE);
                binding.engineReviveServer.setEnabled(true);
                refreshConnection();
                showResult(result);
            });
        }, "codesu-revive-server").start();
    }

    private void showSamsungRootGuide() {
        if (!isAdded()) return;
        String msg = "Guía manual (CodeHub no integra el exploit)\n\n" +
                "Nota: soft reboot conserva el root temporal; reinicio completo lo pierde.\n\n" +
                "1) Instala DirtyFrag (github.com/mitschud/DirtyFrag/releases/latest) y sigue la guía para tu modelo/kernel.\n" +
                "2) Instala un SU manager que incluya libksud.so (obligatorio; DirtyFrag >=1.10 ya no lo empaqueta):\n" +
                "   • Samsung — requerido: diabl0w's KernelSU (recomendado) · github.com/diabl0w/KernelSU/releases/download/samsung-v2.2/KernelSU_samsung-v2.2_32687-release.apk\n" +
                "   • Otros: KernelSU (tiann/KernelSU), KernelSU-Next (KernelSU-Next/KernelSU-Next), KowSU (KOWX712/KernelSU · canal t.me/kowsu_build), BakaSU antes ReSukiSU (Baka-SU/BakaSU).\n" +
                "3) Abre DirtyFrag, elige tu manager en la tarjeta SU Manager y pulsa Run exploit. GhostSam (snothin/GhostSam) es otra cadena temporal para S22/S26/Z Fold8 vía ADB.\n" +
                "4) Todas estas herramientas están en CodeHub Store > Herramientas ADB, con logo, versión y enlace al repositorio oficial; también aShell You y Shizuku.\n" +
                "5) Con root temporal activo, vuelve a CodeSu y toca \"Iniciar CodeService\" (Root) y luego \"Conectar tareas CodeSu\".\n" +
                "6) Activa \"Mantener CodeService conectado\": CodeHub guarda el perfil y revivia el servidor Root en segundo plano o tras boot si sigue disponible.\n\n" +
                "Importante: tras reinicio completo debes repetir el método temporal. Con ADB inalámbrico guardado, revive solo con WiFi + Depuración inalámbrica activa. Métodos desconocidos: riesgo de brick/seguridad.";
        new CodeSuDialog(requireContext())
                .title("Root temporal Samsung (manual)")
                .message(msg)
                .primary("Entendido", null)
                .secondary("Abrir Store", () -> {
                    try {
                        android.content.Intent i = new android.content.Intent();
                        i.setClassName(requireContext(), "com.codehub.app.NativeStoreActivity");
                        i.putExtra("category", "Herramientas ADB");
                        startActivity(i);
                    } catch (Throwable ignored) {
                        showResult("Abre CodeHub Store y busca Herramientas ADB.");
                    }
                })
                .show();
    }

    private void showAdbStartCommand() {
        if (!isAdded() || binding == null) return;
        String command = CodeSuEmbeddedServer.adbStartCommand(requireContext());
        TextView commandText = new TextView(requireContext());
        int padding = Math.round(16 * getResources().getDisplayMetrics().density);
        commandText.setPadding(padding, padding, padding, padding);
        commandText.setTypeface(Typeface.MONOSPACE);
        commandText.setTextIsSelectable(true);
        commandText.setText(command);
        ScrollView scroll = new ScrollView(requireContext());
        scroll.addView(commandText);
        new CodeSuDialog(requireContext())
                .title("Iniciar CodeSu desde terminal")
                .message("Conecta el teléfono por ADB y pega este comando en PowerShell:")
                .content(scroll)
                .primary("Copiar comando", () -> {
                    ClipboardManager clipboard = (ClipboardManager) requireContext()
                            .getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                    if (clipboard != null) clipboard.setPrimaryClip(
                            ClipData.newPlainText("Comando de inicio CodeSu", command));
                    showResult("Comando ADB copiado. Pégalo en PowerShell con el teléfono conectado.");
                })
                .secondary("Cerrar", null)
                .show();
    }

    private void stopEmbeddedServer() {
        if (!isAdded() || binding == null || taskRunning) return;
        taskRunning = true;
        binding.engineStopServerSlider.setEnabled(false);
        binding.engineProgress.setVisibility(View.VISIBLE);
        android.content.Context appContext = requireContext().getApplicationContext();
        new Thread(() -> {
            String result = ShizukuPlusUtils.stopCodeSuServer();
            boolean disconnected = false;
            for (int attempt = 0; attempt < 20 && CodeSuEmbeddedServer.isConnected(); attempt++) {
                try { Thread.sleep(150L); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            disconnected = !CodeSuEmbeddedServer.isConnected();
            if (disconnected) CodeSuEmbeddedServer.setRootAutostartEnabled(appContext, false);
            String finalResult = disconnected ? "Servidor CodeSu detenido."
                    : "No se confirmó la parada. " + result;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (!isAdded() || binding == null) return;
                taskRunning = false;
                binding.engineProgress.setVisibility(View.GONE);
                binding.engineStopServerSlider.setEnabled(true);
                refreshConnection();
                showResult(finalResult);
            });
        }, "codesu-stop-server-ui").start();
    }

    private void startSelectedEngine() {
        if (!isAdded() || binding == null) return;
        binding.engineStart.setEnabled(false);
        binding.engineProgress.setVisibility(View.VISIBLE);
        android.content.Context appContext = requireContext().getApplicationContext();
        new Thread(() -> {
            boolean serverReady = CodeSuEmbeddedServer.isAuthorized()
                    || CodeSuEmbeddedServer.ensureStarted(appContext, true);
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
        if (requestCode == REQUEST_CODESERVICE_NOTIFICATIONS) {
            startPersistentCodeService();
            if (!granted) {
                showResult("CodeService seguirá en línea sin notificación visible; el enlace AIDL funciona igual.");
            }
            return;
        }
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
        binding.engineGameAutoStatus.setText("Conectando CodeService AIDL..."); binding.engineGameAutoStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_service_active));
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
        binding.engineGameAutoStatus.setTextColor(ContextCompat.getColor(requireContext(),
                enabled && usage && server ? R.color.codesu_service_active
                        : R.color.codesu_text_primary));
    }

    private void onKeepAliveChanged(boolean enabled) {
        if (!enabled) {
            CodeEngine.setCodeServiceKeepAliveEnabled(requireContext(), false);
            CodeSuServerProfile.setKeepAliveWanted(requireContext(), false);
            renderKeepAliveState();
            showResult("La conexión persistente de CodeService se detuvo.");
            return;
        }
        CodeSuServerProfile.setKeepAliveWanted(requireContext(), true);
        setKeepAliveToggle(false);
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                requireContext(), Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_CODESERVICE_NOTIFICATIONS);
            return;
        }
        startPersistentCodeService();
    }

    private void startPersistentCodeService() {
        if (binding == null || !isAdded()) return;
        android.content.Context appContext = requireContext().getApplicationContext();
        binding.engineCodeserviceKeepAlive.setEnabled(false);
        binding.engineProgress.setVisibility(View.VISIBLE);
        binding.engineCodeserviceKeepAliveStatus.setText("Conectando CodeService AIDL..."); binding.engineCodeserviceKeepAliveStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_service_active));
        new Thread(() -> {
            boolean serverReady = CodeSuEmbeddedServer.isAuthorized()
                    || CodeSuEmbeddedServer.ensureStarted(appContext, true);
            boolean connected = serverReady && ShizukuPlusUtils.startCodeSuService();
            String error = ShizukuPlusUtils.getLastServiceError();
            new Handler(Looper.getMainLooper()).post(() -> {
                if (binding == null || !isAdded()) return;
                binding.engineProgress.setVisibility(View.GONE);
                binding.engineCodeserviceKeepAlive.setEnabled(true);
                                if (connected) {
                    CodeEngine.setCodeServiceKeepAliveEnabled(appContext, true);
                    CodeSuServerProfile.setKeepAliveWanted(appContext, true);
                    setKeepAliveToggle(true);
                    showResult("CodeService queda conectado. Perfil guardado para revivir.");
                } else {
                    setKeepAliveToggle(false);
                    showResult(!serverReady
                            ? "Inicia y autoriza el servidor CodeSu con Root o ADB antes de mantener CodeService en línea."
                            : error == null || error.trim().isEmpty()
                            ? "CodeService no conectó; no se activó la conexión persistente."
                            : "CodeService no conectó: " + error);
                }
                renderKeepAliveState();
            });
        }, "codesu-keepalive-connect").start();
    }

    private void setKeepAliveToggle(boolean checked) {
        if (binding == null) return;
        updatingKeepAliveToggle = true;
        binding.engineCodeserviceKeepAlive.setChecked(checked);
        updatingKeepAliveToggle = false;
        renderKeepAliveState();
    }

    private void renderKeepAliveState() {
        if (binding == null || !isAdded()) return;
        boolean enabled = CodeEngine.isCodeServiceKeepAliveEnabled(requireContext());
        boolean authorized = CodeSuEmbeddedServer.isAuthorized();
        boolean connected = ShizukuPlusUtils.isCodeServiceConnected();
        updatingKeepAliveToggle = true;
        binding.engineCodeserviceKeepAlive.setChecked(enabled);
        updatingKeepAliveToggle = false;
        String profile = CodeSuServerProfile.statusText(requireContext());
        binding.engineCodeserviceKeepAliveStatus.setText((!enabled
                ? "Desactivado: requiere el servidor CodeSu autorizado."
                : !authorized ? "Fuera de línea: inicia Root o ADB; la conexión ADB puede ser revocada por Android."
                : connected ? "En línea: AIDL conectado; se reconecta si el enlace se pierde."
                : "Conexión solicitada: CodeService intentará enlazar AIDL automáticamente.") + "\\n" + profile);
        binding.engineCodeserviceKeepAliveStatus.setTextColor(ContextCompat.getColor(requireContext(),
                !enabled ? R.color.codesu_text_secondary
                        : authorized && connected ? R.color.codesu_service_active : R.color.codesu_text_primary));
    }

    private static final class PrivilegedClient {
        final int uid;
        final List<PackageInfo> packages;
        final String label;

        PrivilegedClient(int uid, List<PackageInfo> packages, String label) {
            this.uid = uid;
            this.packages = packages;
            this.label = label;
        }

        String displayName(PackageManager pm) {
            StringBuilder result = new StringBuilder(label);
            result.append(" · ").append(packages.get(0).packageName);
            if (packages.size() > 1) result.append(" (+").append(packages.size() - 1).append(" comparten UID)");
            return result.toString();
        }
    }

    private void showPrivilegedApps() {
        if (binding == null || !isAdded()) return;
        if (!CodeSuEmbeddedServer.isAuthorized()) {
            showResult("Autoriza CodeService para consultar las apps privilegiadas.");
            return;
        }
        binding.enginePrivilegedAppsStatus.setText("Consultando permisos guardados…");
        binding.enginePrivilegedAppsStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_service_active));
        binding.enginePrivilegedApps.setEnabled(false);
        android.content.Context appContext = requireContext().getApplicationContext();
        new Thread(() -> {
            List<PrivilegedClient> clients = new ArrayList<>();
            String failure = "";
            try {
                PackageManager pm = appContext.getPackageManager();
                Map<Integer, List<PackageInfo>> packagesByUid = new LinkedHashMap<>();
                for (PackageInfo info : pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)) {
                    if (info.applicationInfo == null || info.packageName == null
                            || appContext.getPackageName().equals(info.packageName)
                            || !requestsCodeServicePermission(info)) continue;
                    List<PackageInfo> sameUid = packagesByUid.get(info.applicationInfo.uid);
                    if (sameUid == null) {
                        sameUid = new ArrayList<>();
                        packagesByUid.put(info.applicationInfo.uid, sameUid);
                    }
                    sameUid.add(info);
                }
                for (Map.Entry<Integer, List<PackageInfo>> entry : packagesByUid.entrySet()) {
                    int flags = Shizuku.getFlagsForUid(entry.getKey(), SHIZUKU_PERMISSION_FLAGS_MASK);
                    if ((flags & SHIZUKU_PERMISSION_FLAG_ALLOWED) == 0) continue;
                    StringBuilder labels = new StringBuilder();
                    for (PackageInfo info : entry.getValue()) {
                        if (labels.length() > 0) labels.append(", ");
                        labels.append(info.applicationInfo.loadLabel(pm));
                    }
                    clients.add(new PrivilegedClient(entry.getKey(), entry.getValue(), labels.toString()));
                }
                clients.sort(Comparator.comparing(client -> client.label.toLowerCase(java.util.Locale.ROOT)));
            } catch (Exception error) {
                failure = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
            }
            final String errorText = failure;
            final List<PrivilegedClient> result = clients;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (binding == null || !isAdded()) return;
                binding.enginePrivilegedApps.setEnabled(true);
                if (!errorText.isEmpty()) {
                    binding.enginePrivilegedAppsStatus.setText("No se pudo leer la lista: " + errorText);
                    binding.enginePrivilegedAppsStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_text_primary));
                    return;
                }
                binding.enginePrivilegedAppsStatus.setText(result.size() + " UID(s) con permiso persistente de CodeService.");
                binding.enginePrivilegedAppsStatus.setTextColor(ContextCompat.getColor(requireContext(),
                        result.isEmpty() ? R.color.codesu_text_secondary : R.color.codesu_service_active));
                showPrivilegedAppsDialog(result);
            });
        }, "codesu-privileged-client-list").start();
    }

    private boolean requestsCodeServicePermission(PackageInfo info) {
        if (info.requestedPermissions == null) return false;
        for (String permission : info.requestedPermissions)
            if (SHIZUKU_CLIENT_PERMISSION.equals(permission)) return true;
        return false;
    }

    private void showPrivilegedAppsDialog(List<PrivilegedClient> clients) {
        if (binding == null || !isAdded()) return;
        if (clients.isEmpty()) {
            new CodeSuDialog(requireContext())
                    .icon(R.drawable.codesu_ic_info)
                    .title("Apps con acceso privilegiado")
                    .message("No hay apps con permiso persistente. Las solicitudes nuevas se muestran "
                            + "para aprobación antes de conceder acceso.")
                    .primary("Cerrar", null)
                    .show();
            return;
        }
        PackageManager pm = requireContext().getPackageManager();
        LinearLayout list = new LinearLayout(requireContext());
        list.setOrientation(LinearLayout.VERTICAL);
        int gap = Math.round(8 * getResources().getDisplayMetrics().density);
        for (PrivilegedClient client : clients) {
            TextView row = new TextView(requireContext());
            row.setText(client.displayName(pm));
            row.setTextSize(14f);
            row.setPadding(gap, gap, gap, gap);
            row.setBackgroundResource(R.drawable.codesu_dialog_row);
            row.setOnClickListener(v -> confirmRevokePrivilegedClient(client));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.bottomMargin = gap;
            list.addView(row, params);
        }
        new CodeSuDialog(requireContext())
                .icon(R.drawable.codesu_ic_info)
                .title("Apps con acceso privilegiado")
                .message("Toca una app para revocar su acceso persistente.")
                .content(list)
                .secondary("Cerrar", null)
                .show();
    }

    private void confirmRevokePrivilegedClient(PrivilegedClient client) {
        if (binding == null || !isAdded()) return;
        new CodeSuDialog(requireContext())
                .title("Revocar acceso")
                .message("¿Revocar el permiso persistente de " + client.label + "? "
                        + "Los paquetes que comparten el UID " + client.uid + " también perderán el acceso.")
                .danger("Revocar", () -> new Thread(() -> {
                    String failure = "";
                    try {
                        Shizuku.updateFlagsForUid(client.uid, SHIZUKU_PERMISSION_FLAGS_MASK,
                                SHIZUKU_PERMISSION_FLAG_DENIED);
                    } catch (Exception error) {
                        failure = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
                    }
                    final String errorText = failure;
                    new Handler(Looper.getMainLooper()).post(() -> {
                        if (binding == null || !isAdded()) return;
                        if (errorText.isEmpty()) {
                            binding.enginePrivilegedAppsStatus.setText("Acceso revocado para " + client.label + ".");
                            binding.enginePrivilegedAppsStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_service_active));
                            showResult("Se revocó el acceso persistente de " + client.label + ".");
                            showPrivilegedApps();
                        } else {
                            binding.enginePrivilegedAppsStatus.setText("No se pudo revocar el acceso: " + errorText);
                            binding.enginePrivilegedAppsStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_text_primary));
                        }
                    });
                }, "codesu-revoke-client").start())
                .secondary("Cancelar", null)
                .show();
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
        binding.engineGamePrepareSlider.setEnabled(available && !taskRunning);
        binding.engineGameLaunch.setEnabled(available && !taskRunning);
        if (!available) showResult("Instala un juego reconocido o agrega su paquete a la lista de CodeSu.");
    }

    private String selectedGamePackage() {
        if (binding == null) return null;
        int position = binding.engineGameSpinner.getSelectedItemPosition();
        return position >= 0 && position < gamePackages.size() ? gamePackages.get(position) : null;
    }

    private void runPreparation(String gamePackage) {
        if (binding == null || taskRunning) return;
        taskRunning = true;
        binding.engineGamePrepareSlider.setLabel("Preparando sesión…");
        binding.engineProgress.setVisibility(View.VISIBLE);
        binding.engineGamePrepareSlider.setEnabled(false);
        binding.engineGameLaunch.setEnabled(false);
        binding.engineGameSpinner.setEnabled(false);
        showResult("Enviando tarea al motor configurado…");
        PowerGuard.prepareGameSession(requireContext().getApplicationContext(), gamePackage,
                success -> {
                    if (binding == null || !isAdded()) return;
                    taskRunning = false;
                    binding.engineGamePrepareSlider.setLabel("Desliza para preparar la sesión");
                    binding.engineProgress.setVisibility(View.GONE);
                    refreshGames();
                    showResult(success
                            ? "Preparación enviada al motor disponible. En equipos con menos de 4 GB se usa cierre suave; Android decide qué procesos terminan y si vuelven a iniciarse."
                : "No se confirmó la operación. Comprueba el motor Root/CodeService y sus permisos en Ajustes.");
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
        if (binding == null) return;
        TextView result = binding.engineResult;
        result.animate().cancel();
        result.setText(message);
        String normalized = message == null ? "" : message.toLowerCase(java.util.Locale.ROOT);
        int color = normalized.contains("error") || normalized.contains("no se pudo")
                || normalized.contains("no conectó") || normalized.contains("no conecto")
                || normalized.contains("falló") || normalized.contains("fallo")
                ? R.color.codesu_text_primary
                : normalized.contains("activo") || normalized.contains("iniciado")
                || normalized.contains("conectado") || normalized.contains("en línea")
                || normalized.contains("en linea") || normalized.contains("preparación enviada")
                || normalized.contains("preparacion enviada") || normalized.contains("revocó")
                || normalized.contains("revoco") || normalized.contains("detenido")
                ? R.color.codesu_service_active
                : R.color.codesu_text_secondary;
        result.setTextColor(ContextCompat.getColor(requireContext(), color));
        result.setAlpha(0.72f);
        result.setTranslationY(4f * getResources().getDisplayMetrics().density);
        result.animate().alpha(1f).translationY(0f).setDuration(180L).start();
    }
}
