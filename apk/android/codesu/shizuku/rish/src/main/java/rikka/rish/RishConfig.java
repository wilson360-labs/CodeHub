package rikka.rish;

import android.annotation.SuppressLint;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import java.io.File;

public class RishConfig {

    private static final String TAG = "RISHConfig";

    static final int TRANSACTION_createHost = 0;
    static final int TRANSACTION_setWindowSize = 1;
    static final int TRANSACTION_getExitCode = 2;

    private static IBinder binder;
    private static String interfaceToken;
    private static int transactionCodeStart;
    private static String libraryPath;

    static IBinder getBinder() {
        return binder;
    }

    static String getInterfaceToken() {
        return interfaceToken;
    }

    static int getTransactionCode(int code) {
        return transactionCodeStart + code;
    }

    public static void setLibraryPath(String path) {
        libraryPath = path;
    }

    @SuppressLint("UnsafeDynamicallyLoadedCode")
    private static void loadLibrary() {
        if (libraryPath == null) {
            System.loadLibrary("rish");
            return;
        }
        File lib = new File(libraryPath, "librish.so");
        if (lib.isFile()) {
            System.load(lib.getAbsolutePath());
            return;
        }
        // Con extractNativeLibs=false las librerías no se extraen y nativeLibraryDir
        // queda vacío; el servidor (app_process, uid shell) las carga entonces
        // directamente desde dentro del APK: <apk>!/lib/<abi>/librish.so
        String apk = System.getenv("CLASSPATH");
        if (apk != null && !apk.isEmpty()) {
            apk = apk.split(":")[0];
            for (String abi : Build.SUPPORTED_ABIS) {
                try {
                    System.load(apk + "!/lib/" + abi + "/librish.so");
                    Log.i(TAG, "librish.so cargada desde el APK (" + abi + ")");
                    return;
                } catch (UnsatisfiedLinkError ignored) {
                    // probar la siguiente ABI
                }
            }
        }
        // Reproduce el error original y descriptivo.
        System.load(lib.getAbsolutePath());
    }

    public static void init(String interfaceToken, int transactionCodeStart) {
        Log.d(TAG, "init (server) " + interfaceToken + " " + transactionCodeStart);
        RishConfig.interfaceToken = interfaceToken;
        RishConfig.transactionCodeStart = transactionCodeStart;
        // Rish (terminal remota) es opcional: si su librería nativa no carga, el
        // servidor Binder de CodeSu debe arrancar igualmente. Antes esta excepción
        // abortaba el constructor del servidor y el Binder nunca llegaba a la app.
        try {
            loadLibrary();
        } catch (Throwable tr) {
            Log.e(TAG, "No se pudo cargar librish.so; Rish deshabilitado", tr);
            System.err.println("CodeSu server: librish.so no cargó: " + tr);
        }
    }

    public static void init(IBinder binder, String interfaceToken, int transactionCodeStart) {
        Log.d(TAG, "init (client) " + binder + " " + interfaceToken + " " + transactionCodeStart);
        RishConfig.binder = binder;
        RishConfig.interfaceToken = interfaceToken;
        RishConfig.transactionCodeStart = transactionCodeStart;
        loadLibrary();
    }
}
