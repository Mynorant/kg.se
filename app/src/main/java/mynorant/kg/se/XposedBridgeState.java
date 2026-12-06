package mynorant.kg.se;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CopyOnWriteArraySet;

import io.github.libxposed.service.XposedService;

/**
 * Manages the bound XposedService connection and remote preferences.
 */
public final class XposedBridgeState {

    public interface StateListener {
        void onStateChanged();
    }

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArraySet<StateListener> LISTENERS = new CopyOnWriteArraySet<>();

    private static volatile XposedService sService;

    private XposedBridgeState() {
    }

    static void onBind(@NonNull XposedService service) {
        sService = service;
        notifyListeners();
    }

    static void onDied(@NonNull XposedService service) {
        if (sService == service) {
            sService = null;
            notifyListeners();
        }
    }

    public static void addListener(@NonNull StateListener listener) {
        LISTENERS.add(listener);
    }

    public static void removeListener(@NonNull StateListener listener) {
        LISTENERS.remove(listener);
    }

    public static boolean isActivated() {
        return sService != null;
    }

    @NonNull
    public static String getFrameworkSummary() {
        XposedService service = sService;
        if (service == null) {
            return "--";
        }
        try {
            return service.getFrameworkName() + " " + service.getFrameworkVersion();
        } catch (Throwable ignored) {
            return "--";
        }
    }

    @Nullable
    public static SharedPreferences getRemotePrefs() {
        XposedService service = sService;
        if (service == null) {
            return null;
        }
        try {
            if ((service.getFrameworkProperties() & XposedService.PROP_CAP_REMOTE) == 0L) {
                return null;
            }
            return service.getRemotePreferences(ConfigKeys.PREFS_GROUP);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean writeRemoteFile(@NonNull String name, @NonNull String utf8Content) {
        XposedService service = sService;
        if (service == null) {
            return false;
        }
        try {
            if ((service.getFrameworkProperties() & XposedService.PROP_CAP_REMOTE) == 0L) {
                return false;
            }
            try (ParcelFileDescriptor pfd = service.openRemoteFile(name);
                 FileOutputStream fos = new FileOutputStream(pfd.getFileDescriptor())) {
                fos.getChannel().truncate(0L);
                fos.write(utf8Content.getBytes(StandardCharsets.UTF_8));
                fos.flush();
                return true;
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void notifyListeners() {
        for (StateListener listener : LISTENERS) {
            MAIN_HANDLER.post(listener::onStateChanged);
        }
    }
}
