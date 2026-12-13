package com.codehub.app.codesu.ui.guide;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.navigation.Navigation;

import com.codehub.app.codesu.R;
import com.codehub.app.codesu.databinding.FragmentCodeServiceGuideBinding;
import com.codehub.app.codesu.databinding.ItemCodeServiceGuideStepBinding;
import com.codehub.app.codesu.util.CodeSuEmbeddedServer;
import com.codehub.app.codesu.util.CodeSuWirelessAdb;
import com.codehub.app.codesu.util.ShizukuPlusUtils;

import rikka.shizuku.Shizuku;

/**
 * Guided setup for CodeService: the user follows four steps until the server,
 * the client permission and the AIDL service are ready.
 */
public class CodeServiceGuideFragment extends Fragment {

    private static final int PERMISSION_REQUEST = 9150;
    private static final long POLL_INTERVAL_MS = 1000L;
    private static final int STATE_PENDING = 0;
    private static final int STATE_CURRENT = 1;
    private static final int STATE_DONE = 2;

    private enum Stage { METHOD, CONNECT, AUTHORIZE, SERVICE, DONE }

    private FragmentCodeServiceGuideBinding binding;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Stage stage = Stage.METHOD;
    private boolean rootPath;
    private boolean busy;
    private boolean successShown;
    private boolean pendingPermission;

    private final Shizuku.OnRequestPermissionResultListener permissionListener = (requestCode, grantResult) -> {
        pendingPermission = false;
        refreshState();
    };

    private final Shizuku.OnBinderReceivedListener binderListener = () -> refreshState();

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refreshState();
            if (binding != null) handler.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentCodeServiceGuideBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        binding.guidePrimary.setOnClickListener(v -> onPrimaryClicked());
        binding.guideSecondary.setOnClickListener(v -> onSecondaryClicked());
        binding.guideExit.setOnClickListener(v -> {
            if (isAdded()) Navigation.findNavController(requireView()).popBackStack();
        });
        refreshState();
    }

    @Override
    public void onStart() {
        super.onStart();
        Shizuku.addBinderReceivedListenerSticky(binderListener);
        Shizuku.addRequestPermissionResultListener(permissionListener);
        handler.post(ticker);
    }

    @Override
    public void onStop() {
        handler.removeCallbacks(ticker);
        Shizuku.removeBinderReceivedListener(binderListener);
        Shizuku.removeRequestPermissionResultListener(permissionListener);
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    private Context appContext() {
        return requireContext().getApplicationContext();
    }

    /** Re-evaluates the real state of the server, the permission and the AIDL service. */
    private void refreshState() {
        if (binding == null || !isAdded()) return;
        boolean alive = CodeSuEmbeddedServer.isConnected();
        boolean authorized = CodeSuEmbeddedServer.isAuthorized();
        boolean service = ShizukuPlusUtils.isCodeServiceConnected();

        if (service) {
            stage = Stage.DONE;
        } else {
            if (stage == Stage.METHOD && alive) {
                stage = authorized ? Stage.SERVICE : Stage.AUTHORIZE;
            }
            if (stage == Stage.CONNECT) {
                boolean ready = rootPath ? alive : (CodeSuWirelessAdb.isPaired(appContext()) && alive);
                if (ready) stage = authorized ? Stage.SERVICE : Stage.AUTHORIZE;
            }
            if (stage == Stage.AUTHORIZE && authorized) {
                stage = Stage.SERVICE;
            }
        }

        if (stage == Stage.CONNECT && !rootPath && !busy && !alive
                && CodeSuWirelessAdb.isPaired(appContext())) {
            connectWithPairedAdb();
        }

        render();

        if (stage == Stage.DONE && !successShown) {
            successShown = true;
            showSuccessDialog(service);
        }
    }

    private void render() {
        if (binding == null) return;
        boolean alive = CodeSuEmbeddedServer.isConnected();
        boolean authorized = CodeSuEmbeddedServer.isAuthorized();
        boolean service = ShizukuPlusUtils.isCodeServiceConnected();
        int stepNumber = stepNumber();
        binding.guideProgressLabel.setText("Paso " + stepNumber + " de 4");
        binding.guideProgress.setProgress(stepNumber);

        boolean methodDone = stage != Stage.METHOD;
        renderStep(binding.guideStep1, 1, "Elige el método",
                rootPath ? "Root · el gestor Root de tu teléfono" : "ADB inalámbrico · sin Root",
                methodDone ? STATE_DONE : STATE_CURRENT);

        boolean connectDone = stage == Stage.AUTHORIZE || stage == Stage.SERVICE || stage == Stage.DONE;
        String connectStatus;
        if (rootPath) {
            connectStatus = alive ? "Servidor Root en línea" : "Toca el botón para iniciar el servidor";
        } else {
            connectStatus = CodeSuWirelessAdb.isPaired(appContext())
                    ? "ADB emparejado" : "Abre Depuración inalámbrica y empareja con el código";
        }
        renderStep(binding.guideStep2, 2,
                rootPath ? "Inicia el servidor con Root" : "Activa y empareja ADB",
                connectStatus, connectDone ? STATE_DONE : STATE_CURRENT);

        boolean authorizeDone = stage == Stage.SERVICE || stage == Stage.DONE;
        renderStep(binding.guideStep3, 3, "Autoriza CodeHub",
                authorized ? "CodeHub ya tiene permiso" : "Permiso de cliente del servidor",
                authorizeDone ? STATE_DONE : STATE_CURRENT);

        renderStep(binding.guideStep4, 4, "Conecta las tareas",
                service ? "Servicio AIDL conectado" : "Enlaza el servicio AIDL de CodeService",
                stage == Stage.DONE ? STATE_DONE : STATE_CURRENT);

        switch (stage) {
            case METHOD:
                binding.guideStatus.setText("Elige cómo quieres activar CodeService. Puedes cambiar de método en cualquier momento.");
                binding.guidePrimary.setText("Continuar con ADB inalámbrico");
                binding.guidePrimary.setEnabled(true);
                binding.guideSecondary.setText("Usar Root en su lugar");
                binding.guideSecondary.setVisibility(View.VISIBLE);
                break;
            case CONNECT:
                if (rootPath) {
                    binding.guideStatus.setText("Android te pedirá permiso de Root. Acepta y CodeSu inicia su servidor con privilegios.");
                    binding.guidePrimary.setText("Iniciar servidor con Root");
                    binding.guidePrimary.setEnabled(!busy);
                } else if (!CodeSuWirelessAdb.notificationsAllowed(appContext())) {
                    binding.guideStatus.setText("CodeSu necesita notificaciones para recibir el código de emparejamiento mientras Android muestra su diálogo.");
                    binding.guidePrimary.setText("Activar notificaciones");
                    binding.guidePrimary.setEnabled(true);
                } else {
                    binding.guideStatus.setText("En Depuración inalámbrica toca “Emparejar dispositivo con código” y escribe el código en la notificación de CodeSu.");
                    binding.guidePrimary.setText("Abrir Depuración inalámbrica");
                    binding.guidePrimary.setEnabled(!busy);
                }
                binding.guideSecondary.setText(rootPath ? "Usar ADB en su lugar" : "Usar Root en su lugar");
                binding.guideSecondary.setVisibility(View.VISIBLE);
                break;
            case AUTHORIZE:
                binding.guideStatus.setText(pendingPermission
                        ? "Esperando la respuesta del permiso…"
                        : "El servidor responde, pero CodeHub todavía no tiene permiso. Autorízalo para continuar.");
                binding.guidePrimary.setText("Autorizar CodeHub");
                binding.guidePrimary.setEnabled(!pendingPermission);
                binding.guideSecondary.setText("Comprobar de nuevo");
                binding.guideSecondary.setVisibility(View.VISIBLE);
                break;
            case SERVICE:
                binding.guideStatus.setText("Último paso: enlaza el servicio de tareas para que CodeSu pueda cerrar apps y limpiar cachés.");
                binding.guidePrimary.setText("Conectar tareas CodeSu");
                binding.guidePrimary.setEnabled(!busy);
                binding.guideSecondary.setText("Comprobar de nuevo");
                binding.guideSecondary.setVisibility(View.VISIBLE);
                break;
            case DONE:
            default:
                binding.guideStatus.setText("CodeService quedó activo y verificado.");
                binding.guidePrimary.setText("Listo");
                binding.guidePrimary.setEnabled(false);
                binding.guideSecondary.setVisibility(View.GONE);
                break;
        }
        if (busy && stage != Stage.DONE) {
            binding.guideStatus.setText("Trabajando… CodeSu está preparando la conexión, no cierres esta pantalla.");
            binding.guidePrimary.setEnabled(false);
        }
    }

    private int stepNumber() {
        switch (stage) {
            case METHOD: return 1;
            case CONNECT: return 2;
            case AUTHORIZE: return 3;
            default: return 4;
        }
    }

    private void renderStep(ItemCodeServiceGuideStepBinding row, int number, String title,
                            String status, int state) {
        row.stepNumber.setText(String.valueOf(number));
        row.stepTitle.setText(title);
        row.stepStatus.setText(status);
        Context context = requireContext();
        if (state == STATE_DONE) {
            row.stepNumber.setBackgroundResource(R.drawable.codesu_guide_step_badge_done);
            row.stepNumber.setTextColor(ContextCompat.getColor(context, R.color.white));
            row.stepStatus.setTextColor(ContextCompat.getColor(context, R.color.codesu_service_active));
        } else if (state == STATE_CURRENT) {
            row.stepNumber.setBackgroundResource(R.drawable.codesu_guide_step_badge);
            row.stepNumber.setTextColor(ContextCompat.getColor(context, R.color.codesu_accent_text));
            row.stepStatus.setTextColor(ContextCompat.getColor(context, R.color.codesu_text_secondary));
        } else {
            row.stepNumber.setBackgroundResource(R.drawable.codesu_guide_step_badge);
            row.stepNumber.setTextColor(ContextCompat.getColor(context, R.color.codesu_text_muted));
            row.stepStatus.setTextColor(ContextCompat.getColor(context, R.color.codesu_text_muted));
        }
    }

    private void onPrimaryClicked() {
        switch (stage) {
            case METHOD:
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    Toast.makeText(requireContext(),
                            "El emparejamiento ADB inalámbrico requiere Android 11. Usa Root en su lugar.",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                rootPath = false;
                stage = Stage.CONNECT;
                refreshState();
                break;
            case CONNECT:
                if (rootPath) {
                    startRootServer();
                } else if (!CodeSuWirelessAdb.notificationsAllowed(appContext())) {
                    openNotificationSettings();
                } else {
                    CodeSuWirelessAdb.beginPairing(appContext(), true);
                }
                break;
            case AUTHORIZE:
                requestClientPermission();
                break;
            case SERVICE:
                connectCodeService();
                break;
            default:
                break;
        }
    }

    private void onSecondaryClicked() {
        switch (stage) {
            case METHOD:
            case CONNECT:
                rootPath = !rootPath;
                refreshState();
                break;
            case AUTHORIZE:
            case SERVICE:
            default:
                refreshState();
                break;
        }
    }

    private void openNotificationSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().getPackageName());
            startActivity(intent);
        } catch (RuntimeException error) {
            Toast.makeText(requireContext(),
                    "Abre Ajustes > Notificaciones > CodeHub y actívalas.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void requestClientPermission() {
        pendingPermission = true;
        try {
            Shizuku.requestPermission(PERMISSION_REQUEST);
        } catch (RuntimeException error) {
            pendingPermission = false;
            Toast.makeText(requireContext(),
                    "No se pudo pedir el permiso: "
                            + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage()),
                    Toast.LENGTH_LONG).show();
        }
        refreshState();
    }

    private void startRootServer() {
        busy = true;
        render();
        new Thread(() -> {
            CodeSuEmbeddedServer.startAsRoot(appContext());
            handler.post(() -> {
                busy = false;
                refreshState();
            });
        }, "codesu-guide-root").start();
    }

    private void connectWithPairedAdb() {
        busy = true;
        render();
        new Thread(() -> {
            CodeSuWirelessAdb.reconnectAndStartServer(appContext());
            handler.post(() -> {
                busy = false;
                refreshState();
            });
        }, "codesu-guide-adb").start();
    }

    private void connectCodeService() {
        busy = true;
        render();
        new Thread(() -> {
            boolean connected = ShizukuPlusUtils.startCodeSuService();
            String error = ShizukuPlusUtils.getLastServiceError();
            handler.post(() -> {
                busy = false;
                if (!connected && error != null && !error.isEmpty()) {
                    Toast.makeText(requireContext(), error, Toast.LENGTH_LONG).show();
                }
                refreshState();
            });
        }, "codesu-guide-service").start();
    }

    private void showSuccessDialog(boolean service) {
        String details = "Backend: " + CodeSuEmbeddedServer.backend()
                + " · " + (service ? "tareas conectadas" : "servidor activo");
        new CodeServiceSuccessDialog(requireContext(),
                "El servidor CodeService está en línea y CodeHub quedó autorizado. Ya puedes cerrar apps y limpiar cachés desde CodeSu.",
                details,
                () -> {
                    if (isAdded() && binding != null) {
                        Navigation.findNavController(requireView()).popBackStack();
                    }
                }).show();
    }
}
