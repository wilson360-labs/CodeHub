package com.codehub.app.codesu.util;

import android.content.Context;
import android.os.Build;
import android.system.Os;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Motor de root temporal para Samsung (exploit CVE-2026-43284).
 *
 * <p>Cadena: el exploit nativo carga un modulo de kernel especifico del KMI del
 * dispositivo; ese modulo desactiva SELinux, parchea las comprobaciones de
 * Samsung (DEFEX) y lanza el bootstrap de CodeSu con el contexto de init y
 * uid 0. El bootstrap ejecuta el comando de arranque que CodeSu escribio antes
 * del exploit, de modo que el servidor Binder de CodeSu arranca directamente
 * como root, sin gestor externo y sin depender de ADB.
 *
 * <p>El root es efimero: desaparece al reiniciar. El exploit solo puede
 * ejecutarse una vez por arranque, asi que un segundo intento exige reiniciar.
 *
 * <p>El componente nativo (exploit y modulos de kernel) es GPL-2.0-only.
 */
public final class CodeSuSamsungRoot {

    private static final String TAG = "CodeSuSamsungRoot";
    private static final String PREFS = "codesu_samsung_root";
    private static final String PREF_LAST_RESULT = "last_result";
    private static final String PREF_LAST_RUN = "last_run";

    /** Marcador del exploit: nodo del kernel que actsua como mutex del arranque. */
    private static final String HOOK_NODE = "/dev/df";
    private static final String NATIVE_EXPLOIT = "libcodesu_samsung.so";
    private static final String NATIVE_BOOTSTRAP = "libcodesu_bootstrap.so";
    /** Ruta fija usada por bootstrap y por los modulos de kernel. */
    private static final String PACKAGE_DIR = "/data/user/0/com.codehub.app";
    private static final long RUN_TIMEOUT_SECONDS = 120L;
    private static final int MIN_API = Build.VERSION_CODES.S;

    /** Modulos de kernel disponibles: { KMI androidNN, version mayor, version menor }. */
    private static final String[][] MODULES = {
            {"12", "5", "10"},
            {"13", "5", "10"},
            {"13", "5", "15"},
            {"14", "5", "15"},
            {"14", "6", "1"},
            {"15", "6", "6"},
            {"16", "6", "12"},
            {"17", "6", "18"},
    };

    private CodeSuSamsungRoot() {
    }

    /** Linea de log del motor de inyeccion. */
    public interface LineLogger {
        void log(String line);
    }

    /** Estado del motor en el dispositivo actual. */
    public static final class Status {
        public final boolean supported;
        public final boolean eligible;
        /** El payload del exploit ya se disparo en este arranque (no se puede repetir). */
        public final boolean injectionUsed;
        /** El servidor de CodeSu esta vivo y responde como uid 0. */
        public final boolean rootServerActive;
        public final boolean suAvailable;
        public final String manufacturer;
        public final String model;
        public final String androidVersion;
        public final String kernel;
        public final int kmi;
        public final String moduleId;
        public final boolean exactMatch;
        public final String notes;

        Status(boolean supported, boolean eligible, boolean injectionUsed,
               boolean rootServerActive, boolean suAvailable,
               String manufacturer, String model, String androidVersion, String kernel,
               int kmi, String moduleId, boolean exactMatch, String notes) {
            this.supported = supported;
            this.eligible = eligible;
            this.injectionUsed = injectionUsed;
            this.rootServerActive = rootServerActive;
            this.suAvailable = suAvailable;
            this.manufacturer = manufacturer;
            this.model = model;
            this.androidVersion = androidVersion;
            this.kernel = kernel;
            this.kmi = kmi;
            this.moduleId = moduleId;
            this.exactMatch = exactMatch;
            this.notes = notes;
        }

        /** Resumen de una linea para la interfaz. */
        public String summary() {
            if (!supported) return "No compatible con este dispositivo";
            if (rootServerActive) return "Root temporal activo en este arranque";
            if (injectionUsed) return "La inyeccion ya se ejecuto: reinicia para repetirla";
            if (suAvailable) return "Hay un gestor root con su disponible";
            if (!eligible) return "Sin modulo compatible con este kernel";
            return "Disponible (" + moduleId + ")";
        }
    }

    /** Comprueba dispositivo, kernel y disponibilidad del modulo. */
    public static Status inspect(Context context) {
        Context app = context.getApplicationContext();
        String manufacturer = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER;
        String model = Build.MODEL == null ? "" : Build.MODEL;
        String androidVersion = Build.VERSION.RELEASE == null ? "" : Build.VERSION.RELEASE;
        String kernel = kernelRelease();

        boolean arm64 = Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0
                && "arm64-v8a".equals(Build.SUPPORTED_ABIS[0]);
        boolean supported = Build.VERSION.SDK_INT >= MIN_API && arm64;

        int[] parsed = parseKernel(kernel);
        int kmi = parsed[2];
        String moduleId = "";
        boolean exact = false;
        if (parsed[0] > 0) {
            String[] selected = selectModule(kmi, parsed[0], parsed[1]);
            if (selected != null) {
                moduleId = "android" + selected[0] + "-" + selected[1] + "." + selected[2];
                exact = selected[0].equals(String.valueOf(kmi));
            }
        }

        boolean isSamsung = manufacturer.toLowerCase(java.util.Locale.ROOT).contains("samsung");
        StringBuilder notes = new StringBuilder();
        if (!supported) {
            notes.append(Build.VERSION.SDK_INT < MIN_API
                    ? "Requiere Android 12 o posterior. "
                    : "Requiere arm64. ");
        } else if (!isSamsung) {
            notes.append("Dispositivo no Samsung: el modulo parchea DEFEX de Samsung y puede fallar. ");
        }
        if (parsed[0] > 0 && moduleId.isEmpty()) {
            notes.append("El kernel " + parsed[0] + "." + parsed[1]
                    + " no tiene modulo de kernel compilado. ");
        } else if (!exact && !moduleId.isEmpty()) {
            notes.append("Modulo mas cercano al KMI detectado: comprueba el log. ");
        }
        if (logBufferDisabled()) {
            notes.append("Ajustes de desarrollador: buffer de registro en Off puede impedir el exploit. ");
        }

        boolean eligible = supported && !moduleId.isEmpty();
        boolean used = injectionUsedThisBoot();
        boolean rootActive = rootServerActive();
        boolean su = hasSuBinary();

        return new Status(supported, eligible, used, rootActive, su, manufacturer, model,
                androidVersion, kernel, kmi, moduleId, exact, notes.toString().trim());
    }

    /**
     * True cuando el payload del exploit ya corrio en este arranque.
     *
     * <p>El nodo /dev/df lo crea el propio shellcode como mutex de un solo uso
     * y vive en devtmpfs: aparece con el arranque y desaparece al reiniciar.
     * Por eso no hay estado guardado en disco que pueda mentir.
     */
    public static boolean injectionUsedThisBoot() {
        try {
            return new File(HOOK_NODE).exists();
        } catch (SecurityException ignored) {
            return false;
        }
    }

    /** True cuando el sistema tiene un binario su de un gestor root. */
    public static boolean hasSuBinary() {
        String[] paths = {"/system/bin/su", "/system/xbin/su", "/sbin/su", "/debug_ramdisk/su"};
        for (String path : paths) {
            try {
                if (new File(path).exists()) return true;
            } catch (SecurityException ignored) {
            }
        }
        return false;
    }

    /**
     * Ejecuta el exploit y arranca el servidor de CodeSu como root.
     * Bloqueante: llamar desde un hilo de trabajo.
     *
     * @return mensaje final para la interfaz.
     */
    public static String activate(Context context, LineLogger logger) {
        Context app = context.getApplicationContext();
        Status status = inspect(app);
        if (!status.supported) {
            return "El motor de root temporal no es compatible con este dispositivo. "
                    + (status.notes.isEmpty() ? "" : status.notes);
        }
        if (!status.eligible) {
            return "Este kernel no tiene modulo compatible: " + status.kernel + ". "
                    + (status.notes.isEmpty() ? "" : status.notes);
        }
        if (status.rootServerActive) {
            return "El servidor CodeSu ya corre como root. No hace falta inyectar de nuevo.";
        }
        if (status.injectionUsed) {
            return "La inyeccion ya se ejecuto en este arranque. Reinicia el telefono para repetirla.";
        }

        File nativeDir = app.getApplicationInfo().nativeLibraryDir == null
                ? null : new File(app.getApplicationInfo().nativeLibraryDir);
        if (nativeDir == null) return "No se encontro la carpeta nativa de la app.";

        File exploit = new File(nativeDir, NATIVE_EXPLOIT);
        File bootstrap = new File(nativeDir, NATIVE_BOOTSTRAP);
        if (!exploit.exists() || !bootstrap.exists()) {
            return "El componente nativo de inyeccion no esta en esta build (solo arm64).";
        }

        try {
            stageBootstrap(app, bootstrap);
            writeServerCommand(app);
        } catch (Exception error) {
            android.util.Log.e(TAG, "Could not stage the injection", error);
            return "No se pudo preparar la inyeccion: " + message(error);
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return "La inyeccion necesita Android 9 o posterior para el socket IPsec.";
        }

        int exitCode;
        try {
            exitCode = runExploit(app, exploit, logger);
        } catch (Exception error) {
            android.util.Log.e(TAG, "Injection failed", error);
            return "La inyeccion fallo: " + message(error);
        }

        if (exitCode != 0) {
            saveResult(app, "La inyeccion termino con codigo " + exitCode + ".");
            return "La inyeccion fallo (codigo " + exitCode + "). Revisa el log: si el kernel esta "
                    + "parcheado contra CVE-2026-43284 no hay metodo disponible.";
        }

        boolean binder = waitForServer();
        if (!binder) {
            saveResult(app, "El exploit termino, pero el servidor no respondio.");
            return "El exploit termino, pero el servidor CodeSu no arranco como root. Revisa el log.";
        }

        saveResult(app, "Root temporal activo.");
        return "Root temporal activo. El servidor CodeSu arranco como root (uid 0).";
    }

    /** Ultimo resultado guardado del motor. */
    public static String lastResult(Context context) {
        try {
            return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(PREF_LAST_RESULT, "");
        } catch (Exception ignored) {
            return "";
        }
    }

    private static int runExploit(Context app, File exploit, LineLogger logger) throws Exception {
        return CodeSuSamsungIpsec.run(app, exploit, logger, RUN_TIMEOUT_SECONDS);
    }

    /** Copia el bootstrap a la carpeta del paquete y lo marca ejecutable. */
    private static void stageBootstrap(Context app, File bootstrap) throws IOException {
        File dir = packageDir(app);
        File target = new File(dir, "b");
        copyFile(bootstrap, target);
        if (!target.setExecutable(true, false)) {
            throw new IOException("No se pudo marcar el bootstrap como ejecutable");
        }
    }

    /** Escribe el comando que el bootstrap ejecutara como root. */
    private static void writeServerCommand(Context app) throws IOException {
        File dir = packageDir(app);
        String command = CodeSuEmbeddedServer.serverLaunchCommand(app);
        try (OutputStream output = new FileOutputStream(new File(dir, "srvcmd"), false)) {
            output.write(command.getBytes("UTF-8"));
        }
    }

    /** Carpeta /data/user/0/com.codehub.app usada por los modulos de kernel. */
    private static File packageDir(Context app) throws IOException {
        File files = app.getFilesDir();
        if (files == null) throw new IOException("Sin carpeta de archivos");
        File parent = files.getParentFile();
        if (parent == null) throw new IOException("Sin carpeta de paquete");
        if (!PACKAGE_DIR.equals(parent.getAbsolutePath())) {
            throw new IOException("El motor exige el usuario principal 0: " + parent.getAbsolutePath());
        }
        if (!parent.exists() && !parent.mkdirs()) {
            throw new IOException("No se pudo crear " + parent.getAbsolutePath());
        }
        return parent;
    }

    private static void copyFile(File source, File target) throws IOException {
        try (FileInputStream input = new FileInputStream(source);
             FileOutputStream output = new FileOutputStream(target, false)) {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
        }
    }

    private static boolean waitForServer() {
        long deadline = System.currentTimeMillis() + 30_000L;
        while (System.currentTimeMillis() < deadline) {
            if (rootServerActive()) return true;
            try {
                Thread.sleep(250L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return rootServerActive();
    }

    /** True solo cuando el Binder responde y pertenece a uid 0. */
    private static boolean rootServerActive() {
        return CodeSuEmbeddedServer.isConnected() && "Root".equals(CodeSuEmbeddedServer.backend());
    }

    private static void saveResult(Context app, String result) {
        try {
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(PREF_LAST_RESULT, result)
                    .putLong(PREF_LAST_RUN, System.currentTimeMillis())
                    .apply();
        } catch (Exception ignored) {
        }
    }

    /** Version del kernel tal y como la ve uname. */
    static String kernelRelease() {
        try {
            Os.Uname uname = Os.uname();
            if (uname != null && uname.release != null && !uname.release.isEmpty()) {
                return uname.release;
            }
        } catch (Throwable ignored) {
        }
        try {
            String release = System.getProperty("os.version");
            if (release != null && !release.isEmpty()) return release;
        } catch (Exception ignored) {
        }
        return "";
    }

    /** Extrae version mayor, menor y KMI (androidNN) del release del kernel. */
    static int[] parseKernel(String release) {
        int major = -1;
        int minor = -1;
        int kmi = -1;
        if (release == null) return new int[]{major, minor, kmi};
        Matcher matcher = Pattern.compile("^(\\d+)\\.(\\d+)").matcher(release);
        if (matcher.find()) {
            try {
                major = Integer.parseInt(matcher.group(1));
                minor = Integer.parseInt(matcher.group(2));
            } catch (NumberFormatException ignored) {
            }
        }
        int index = release.indexOf("android");
        if (index >= 0) {
            String tail = release.substring(index + "android".length());
            Matcher digits = Pattern.compile("^\\d+").matcher(tail);
            if (digits.find()) {
                try {
                    kmi = Integer.parseInt(digits.group());
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return new int[]{major, minor, kmi};
    }

    /**
     * Elige el modulo: coincide la version exacta del kernel y, entre los
     * candidatos de esa version, el KMI mas cercano al detectado.
     */
    static String[] selectModule(int kmi, int major, int minor) {
        String[] best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (String[] row : MODULES) {
            int rowMajor = Integer.parseInt(row[1]);
            int rowMinor = Integer.parseInt(row[2]);
            if (rowMajor != major || rowMinor != minor) continue;
            if (row[0].equals(String.valueOf(kmi))) return row;
            int rowKmi = Integer.parseInt(row[0]);
            int distance = Math.abs(rowKmi - kmi);
            if (distance < bestDistance
                    || (distance == bestDistance && best != null
                    && rowKmi < Integer.parseInt(best[0]))) {
                best = row;
                bestDistance = distance;
            }
        }
        return best;
    }

    /** Ajustes de desarrollador con el buffer de registro desactivado. */
    private static boolean logBufferDisabled() {
        String tag = systemProperty("persist.log.tag", "");
        if (tag == null || tag.isEmpty()) return false;
        return Character.toUpperCase(tag.charAt(0)) == 'S';
    }

    private static String systemProperty(String key, String fallback) {
        try {
            Class<?> cls = Class.forName("android.os.SystemProperties");
            return String.valueOf(cls.getMethod("get", String.class, String.class)
                    .invoke(null, key, fallback));
        } catch (Exception error) {
            return fallback;
        }
    }

    private static String message(Exception error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }
}
