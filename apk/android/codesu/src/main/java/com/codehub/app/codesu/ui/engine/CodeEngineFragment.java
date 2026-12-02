package com.codehub.app.codesu.ui.engine;

import android.content.ClipboardManager;
import android.content.ClipData;
import android.content.Context;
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
import com.codehub.app.codesu.R;
import com.codehub.app.codesu.databinding.FragmentCodeEngineBinding;
import com.codehub.app.codesu.util.GameList;
import com.codehub.app.codesu.util.CodeSuEmbeddedServer;
import com.codehub.app.codesu.util.PowerGuard;
import com.codehub.app.codesu.util.ShizukuPlusUtils;

import java.util.ArrayList;
import java.util.List;

import rikka.shizuku.Shizuku;

/** Conexión ADB guiada y preparación manual, acotada, de una sesión de juego. */
public class CodeEngineFragment extends Fragment {

    private FragmentCodeEngineBinding binding;
    private final List<String> gamePackages = new ArrayList<>();
    private boolean taskRunning;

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
        binding.engineShizukuOpen.setOnClickListener(v -> startEmbeddedRootServer());
        binding.engineShizukuPermission.setOnClickListener(v -> showAdbStartCommand());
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
        Shizuku.addBinderReceivedListenerSticky(binderListener);
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshConnection();
        refreshGames();
    }

    @Override
    public void onStop() {
        Shizuku.removeBinderReceivedListener(binderListener);
        super.onStop();
    }

    private final Shizuku.OnBinderReceivedListener binderListener = this::refreshConnection;

    @Override
    public void onDestroyView() {
        binding = null;
        gamePackages.clear();
        super.onDestroyView();
    }

    private void refreshConnection() {
        if (binding == null || !isAdded()) return;
        binding.engineModeStatus.setText("Servidor Shizuku compatible integrado en CodeHub · método de inicio a elección");
        boolean alive = false;
        boolean authorized = false;
        try {
            alive = Shizuku.pingBinder();
            authorized = alive && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException ignored) {
            // El binder puede reiniciarse entre la consulta y la lectura del permiso.
        }
        if (!alive) {
            binding.engineShizukuStatus.setText("● Servidor CodeSu desconectado · inicia con Root o con ADB autorizado.");
            binding.engineShizukuStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_text_secondary));
            binding.engineShizukuPermission.setText("Copiar comando ADB");
            binding.engineAccessMatrix.setText("CodeSu incluye el servidor y la API. Para arrancar sin Root, empareja ADB inalámbrico desde Android y ejecuta el comando ADB generado aquí. CodeHub no requiere instalar la app externa Shizuku.");
            return;
        }
        if (authorized) {
            binding.engineShizukuStatus.setText("● Servidor CodeSu conectado · " + CodeSuEmbeddedServer.backend() + " · Binder activo.");
            binding.engineShizukuStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.codesu_accent_text));
            binding.engineShizukuPermission.setText("Copiar comando ADB");
            binding.engineAccessMatrix.setText("El servidor Binder responde. CodeSu puede iniciar sus tareas autorizadas; Android mantiene sus propias restricciones por fabricante y versión.");
        } else {
            binding.engineShizukuStatus.setText("Binder detectado, pero CodeHub aún no tiene acceso al servicio.");
            binding.engineShizukuStatus.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.holo_orange_dark));
            binding.engineShizukuPermission.setText("Copiar comando ADB");
            binding.engineAccessMatrix.setText("Comprueba que el proceso servidor se inició desde el APK instalado de CodeHub y vuelve a consultar el estado.");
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

    private void showAdbStartCommand() {
        if (!isAdded()) return;
        String command = CodeSuEmbeddedServer.adbStartCommand();
        new AlertDialog.Builder(requireContext())
                .setTitle("Iniciar servidor CodeSu por ADB")
                .setMessage("1. En Android activa Opciones de desarrollador > Depuración inalámbrica y empareja este dispositivo con ADB.\n\n2. Desde una terminal de PC ya conectada por ADB, ejecuta:\n\n" + command + "\n\nEl código de emparejamiento es temporal y se introduce en el flujo oficial de Android/ADB. CodeHub no lo solicita ni lo almacena.")
                .setNegativeButton("Cerrar", null)
                .setNeutralButton("Abrir ajustes", (d, w) -> openWirelessSettings())
                .setPositiveButton("Copiar comando", (d, w) -> {
                    ClipboardManager clipboard = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(ClipData.newPlainText("CodeSu ADB", command));
                    showResult("Comando ADB copiado. Ejecuta el emparejamiento oficial antes de usarlo.");
                }).show();
    }

    private void startSelectedEngine() {
        if (!isAdded() || binding == null) return;
        binding.engineStart.setEnabled(false);
        binding.engineProgress.setVisibility(View.VISIBLE);
        new Thread(() -> {
            boolean started = CodeSuEmbeddedServer.isConnected()
                    && ShizukuPlusUtils.startCodeSuService();
            String label = "Servicio de tareas CodeSu";
            boolean result = started;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (!isAdded() || binding == null) return;
                binding.engineProgress.setVisibility(View.GONE);
                binding.engineStart.setEnabled(true);
                refreshConnection();
                showResult(result ? label + " iniciado y verificado."
                        : "Primero inicia el servidor integrado con Root o ADB; después vuelve a conectar las tareas.");
            });
        }, "codesu-engine-start").start();
    }

    private void explainWirelessPairing() {
        if (!isAdded()) return;
        new AlertDialog.Builder(requireContext())
                .setTitle("Emparejar por depuración inalámbrica")
                .setMessage("CodeSu ya incluye el servidor Binder. Para iniciarlo sin Root, Android exige una sesión ADB emparejada con el código temporal de Depuración inalámbrica.\n\nActiva esa opción, empareja desde las herramientas ADB oficiales de un ordenador y después ejecuta el comando que CodeSu genera. La conexión no puede saltarse el emparejamiento de Android ni reactivarse por TCP si el sistema apagó ADB.")
                .setNegativeButton("Cancelar", null)
                .setNeutralButton("Copiar comando", (dialog, which) -> showAdbStartCommand())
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
