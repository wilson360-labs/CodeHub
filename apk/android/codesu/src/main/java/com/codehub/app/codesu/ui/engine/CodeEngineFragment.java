package com.codehub.app.codesu.ui.engine;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.codehub.app.codesu.App;
import com.codehub.app.codesu.R;
import com.codehub.app.codesu.databinding.FragmentCodeEngineBinding;
import com.codehub.app.codesu.util.GameList;
import com.codehub.app.codesu.util.PowerGuard;
import com.codehub.app.codesu.util.ShizukuPlusUtils;
import com.codehub.app.codesu.util.ShizukuUtils;
import com.codehub.app.codesu.util.SuUtils;

import java.util.ArrayList;
import java.util.List;

import rikka.shizuku.Shizuku;

/** Conexión ADB guiada y preparación manual, acotada, de una sesión de juego. */
public class CodeEngineFragment extends Fragment {

    private static final int SHIZUKU_PERMISSION_REQUEST = 7654;
    private FragmentCodeEngineBinding binding;
    private final List<String> gamePackages = new ArrayList<>();
    private boolean taskRunning;

    private final Shizuku.OnRequestPermissionResultListener permissionListener =
            (requestCode, grantResult) -> {
                if (requestCode != SHIZUKU_PERMISSION_REQUEST || !isAdded() || binding == null) return;
                refreshConnection();
                showResult(grantResult == PackageManager.PERMISSION_GRANTED
                        ? "CodeHub quedó autorizado en Shizuku."
                        : "No se concedió el permiso de Shizuku.");
            };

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
        binding.engineWirelessPair.setOnClickListener(v -> explainWirelessPairing());
        binding.engineShizukuOpen.setOnClickListener(v -> checkRootAccess());
        binding.engineShizukuPermission.setOnClickListener(v -> requestShizukuPermission());
        binding.engineStart.setOnClickListener(v -> startSelectedEngine());
        binding.engineConnectionRefresh.setOnClickListener(v -> refreshConnection());
        binding.engineGameRefresh.setOnClickListener(v -> refreshGames());
        binding.engineGamePrepare.setOnClickListener(v -> confirmPrepareGame());
        binding.engineGameLaunch.setOnClickListener(v -> launchSelectedGame());
        refreshConnection();
        refreshGames();
    }

    @Override
    public void onStart() {
        super.onStart();
        Shizuku.addRequestPermissionResultListener(permissionListener);
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshConnection();
        refreshGames();
    }

    @Override
    public void onStop() {
        Shizuku.removeRequestPermissionResultListener(permissionListener);
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        gamePackages.clear();
        super.onDestroyView();
    }

    private void refreshConnection() {
        if (binding == null || !isAdded()) return;
        int selectedMotor = App.settings == null ? 1 : App.settings.getInt(App.KILLER_MODE, 1);
        String motorName = selectedMotor == 1 ? "Root"
                : selectedMotor == 2 ? "Shizuku" : "Shizuku+";
        binding.engineModeStatus.setText("Motor elegido en Ajustes: " + motorName
                + (selectedMotor == 1 ? " · se valida al ejecutar" : ""));
        boolean alive = false;
        boolean authorized = false;
        try {
            alive = Shizuku.pingBinder();
            authorized = alive && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException ignored) {
            // El binder puede reiniciarse entre la consulta y la lectura del permiso.
        }
        if (!alive) {
            binding.engineShizukuStatus.setText("Shizuku desconectado · inicia el servicio y vuelve a esta pantalla.");
            binding.engineShizukuStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_text_secondary));
            binding.engineShizukuPermission.setText("Solicitar permiso");
            binding.engineAccessMatrix.setText("Permisos de CodeSu\n• Cierre de apps: requiere Root o Shizuku autorizado.\n• Limpieza de caché: requiere el UserService Shizuku autorizado.\n• Administración de apps del sistema: requiere Shizuku autorizado.\n• ADB inalámbrico propio: aún no está integrado; abrir Ajustes no crea una sesión ADB.");
            return;
        }
        if (authorized) {
            binding.engineShizukuStatus.setText("● Shizuku conectado y autorizado · CodeSu puede usar el motor configurado.");
            binding.engineShizukuStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_accent_text));
            binding.engineShizukuPermission.setText("Permiso concedido");
            binding.engineAccessMatrix.setText("Permisos de CodeSu\n• Cierre de apps: disponible por Shizuku.\n• Limpieza de caché: disponible al iniciar el UserService.\n• Administración de apps del sistema: disponible por Shizuku.\n• ADB inalámbrico propio: aún no está integrado.");
        } else {
            binding.engineShizukuStatus.setText("Shizuku activo · falta autorizar CodeHub en el diálogo de Shizuku.");
            binding.engineShizukuStatus.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.holo_orange_dark));
            binding.engineShizukuPermission.setText("Solicitar permiso");
            binding.engineAccessMatrix.setText("Permisos de CodeSu\n• Cierre de apps: pendiente de autorización.\n• Limpieza de caché: pendiente de autorización.\n• Administración de apps del sistema: pendiente de autorización.\n• ADB inalámbrico propio: aún no está integrado.");
        }
    }

    private void checkRootAccess() {
        if (!isAdded() || binding == null) return;
        binding.engineProgress.setVisibility(View.VISIBLE);
        new Thread(() -> {
            boolean root = SuUtils.checkSU();
            new Handler(Looper.getMainLooper()).post(() -> {
                if (!isAdded() || binding == null) return;
                binding.engineProgress.setVisibility(View.GONE);
                showResult(root
                        ? "Root confirmado por una sesión su concedida al proceso."
                        : "No hay Root concedido. El botón no lo activa ni puede solicitarlo en un dispositivo sin root.");
                binding.engineAccessMatrix.setText((root
                        ? "Permisos CodeSu · Root concedido\n• Cierre de apps: disponible por Root.\n• Operaciones de sistema: disponibles según las políticas del gestor Root."
                        : "Permisos CodeSu · Root no disponible\n• Cierre de apps: usa Shizuku autorizado.\n• Limpieza de caché: requiere UserService Shizuku autorizado.")
                        + "\n• ADB inalámbrico propio: aún no está integrado.");
            });
        }, "codesu-root-check").start();
    }

    private void startSelectedEngine() {
        if (!isAdded() || binding == null) return;
        binding.engineStart.setEnabled(false);
        binding.engineProgress.setVisibility(View.VISIBLE);
        int selectedMotor = App.settings == null ? 1 : App.settings.getInt(App.KILLER_MODE, 1);
        new Thread(() -> {
            boolean started;
            String label;
            if (selectedMotor == 1) {
                started = SuUtils.checkSU();
                label = "Acceso Root";
            } else if (selectedMotor == 2) {
                started = ShizukuUtils.checkShizuku();
                label = "Acceso Shizuku";
            } else {
                started = ShizukuPlusUtils.startCodeSuService();
                label = "UserService de CodeSu";
            }
            boolean result = started;
            String engine = label;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (!isAdded() || binding == null) return;
                binding.engineProgress.setVisibility(View.GONE);
                binding.engineStart.setEnabled(true);
                refreshConnection();
                showResult(result
                        ? (engine.startsWith("UserService") ? engine + " iniciado y verificado." : engine + " verificado.")
                        : engine + " no está disponible. Concede su permiso y vuelve a intentarlo.");
            });
        }, "codesu-engine-start").start();
    }

    private void requestShizukuPermission() {
        try {
            if (!Shizuku.pingBinder()) {
                openShizuku();
                showResult("Inicia Shizuku; después vuelve aquí y solicita el permiso.");
                return;
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                refreshConnection();
                return;
            }
            Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST);
        } catch (RuntimeException error) {
            showResult("No se pudo solicitar el permiso. Revisa que Shizuku siga conectado.");
        }
    }

    private void explainWirelessPairing() {
        if (!isAdded()) return;
        new AlertDialog.Builder(requireContext())
                .setTitle("Emparejar por depuración inalámbrica")
                .setMessage("La conexión ADB directa de CodeSu todavía no está implementada. Android exige emparejamiento seguro y una sesión ADB con claves por instalación; abrir esta pantalla no concede esos permisos.\n\nComo alternativa disponible, activa Depuración inalámbrica, inicia Shizuku y luego autoriza CodeHub desde el botón Permiso Shizuku. CodeSu mostrará el estado real del servicio.")
                .setNegativeButton("Cancelar", null)
                .setNeutralButton("Abrir Shizuku", (dialog, which) -> openShizuku())
                .setPositiveButton("Abrir ajustes", (dialog, which) -> openWirelessSettings())
                .show();
    }

    private void openWirelessSettings() {
        Intent intent = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? new Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS")
                : new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
        try {
            startActivity(intent);
        } catch (RuntimeException firstError) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
            } catch (RuntimeException ignored) {
                showResult("No se pudieron abrir los ajustes. Ve a Ajustes > Opciones de desarrollador > Depuración inalámbrica.");
            }
        }
    }

    private void openShizuku() {
        if (!isAdded()) return;
        try {
            Intent launch = requireContext().getPackageManager()
                    .getLaunchIntentForPackage("moe.shizuku.privileged.api");
            if (launch == null) {
                showResult("Instala Shizuku desde su fuente oficial y luego vuelve a CodeSu.");
                return;
            }
            startActivity(launch);
        } catch (RuntimeException error) {
            showResult("No se pudo abrir Shizuku.");
        }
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
