package rikka.shizuku;

import android.content.ComponentName;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;

import androidx.annotation.Nullable;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import moe.shizuku.server.IShizukuServiceConnection;

class ShizukuServiceConnection extends IShizukuServiceConnection.Stub {

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    /** Set while a caller on the main thread is blocked waiting for a bind callback. */
    private static final AtomicBoolean SYNCHRONOUS_DELIVERY = new AtomicBoolean(false);

    private final Set<ServiceConnection> connections = new HashSet<>();
    private final ComponentName componentName;
    private IBinder binder;

    public ShizukuServiceConnection(Shizuku.UserServiceArgs args) {
        this.componentName = args.componentName;
    }

    private boolean dead = false;

    public void addConnection(@Nullable ServiceConnection conn) {
        if (conn != null) {
            synchronized (connections) { connections.add(conn); }
        }
    }

    public void removeConnection(@Nullable ServiceConnection conn) {
        if (conn != null) {
            synchronized (connections) { connections.remove(conn); }
        }
    }

    public void clearConnections() {
        synchronized (connections) { connections.clear(); }
    }

    static void setSynchronousDelivery(boolean enabled) {
        SYNCHRONOUS_DELIVERY.set(enabled);
    }

    private static boolean deliverInline() {
        return SYNCHRONOUS_DELIVERY.get() || Looper.myLooper() == Looper.getMainLooper();
    }

    @Override
    public void connected(IBinder binder) {
        // Hold the binder, or linkToDeath will not work after reference to
        // the binder is dropped
        this.binder = binder;

        try {
            this.binder.linkToDeath(this::died, 0);
        } catch (RemoteException ignored) {
        }

        Runnable deliver = () -> {
            synchronized (connections) {
                for (ServiceConnection conn : connections) {
                    conn.onServiceConnected(componentName, binder);
                }
            }
        };
        // A main-thread caller blocked on a latch cannot process posted
        // callbacks. Deliver inline so the bind succeeds instead of timing out.
        if (deliverInline()) deliver.run();
        else MAIN_HANDLER.post(deliver);
    }

    @Override
    public void died() {
        binder = null;

        synchronized (connections) {
            if (dead) return;
            dead = true;
        }

        Runnable deliver = () -> {
            synchronized (connections) {
                for (ServiceConnection conn : connections) {
                    conn.onServiceDisconnected(componentName);
                }

                connections.clear();
            }
            ShizukuServiceConnections.remove(this);
        };
        if (deliverInline()) deliver.run();
        else MAIN_HANDLER.post(deliver);
    }
}
