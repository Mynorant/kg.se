package mynorant.kg.se.xposed;

import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import mynorant.kg.se.ConfigKeys;
import mynorant.kg.se.xposed.layout.LayoutInspectorController;

/**
 * libxposed API 102 module entry point for 酷狗SE.
 */
public final class KgSeModule extends XposedModule {

    private static final String TAG = "KgSeModule";

    private final ConfigKeys.ModuleConfig mConfig = new ConfigKeys.ModuleConfig();
    private final InterceptLogStore mLogStore = new InterceptLogStore();
    private final LayoutInspectorController mLayoutController =
            new LayoutInspectorController(this, mConfig, mLogStore);
    private SharedPreferences mRemotePrefs;
    private SharedPreferences.OnSharedPreferenceChangeListener mPrefsListener;

    public KgSeModule() {
    }

    @Override
    public void onModuleLoaded(@NonNull ModuleLoadedParam param) {
        initRemotePrefs();
    }

    @Override
    public void onPackageReady(@NonNull PackageReadyParam param) {
        if (!ConfigKeys.TARGET_PACKAGE.equals(param.getPackageName())) {
            detach();
            return;
        }
        if (mConfig.verboseLog) {
            String msg = "Attached to " + param.getPackageName();
            log(Log.INFO, TAG, msg);
            mLogStore.append(TAG, msg);
        }
        new SplashAdBlocker(this, mConfig, mLogStore).install(param.getClassLoader());
        mLayoutController.install(param.getClassLoader());
    }

    @Override
    public boolean onHotReloading(@NonNull HotReloadingParam param) {
        mLayoutController.cleanupForHotReload();
        if (mRemotePrefs != null && mPrefsListener != null) {
            try {
                mRemotePrefs.unregisterOnSharedPreferenceChangeListener(mPrefsListener);
            } catch (Throwable ignored) {
            }
        }
        mPrefsListener = null;
        mRemotePrefs = null;
        return true;
    }

    @Override
    public void onHotReloaded(@NonNull HotReloadedParam param) {
        initRemotePrefs();
        SplashAdBlocker blocker = new SplashAdBlocker(this, mConfig, mLogStore);
        for (XposedInterface.HookHandle handle : param.getOldHookHandles()) {
            String hookId = handle.getId();
            XposedInterface.Hooker replacement = blocker.createHookerForId(hookId);
            if (replacement == null) {
                replacement = mLayoutController.createHookerForId(hookId);
            }
            if (replacement != null) {
                try {
                    handle.replaceHook(replacement);
                } catch (Throwable t) {
                    log(Log.WARN, TAG, "Failed to replace hook " + hookId, t);
                    handle.unhook();
                }
            } else {
                handle.unhook();
            }
        }
        mLayoutController.attachExistingApplication();
        if (mConfig.verboseLog) {
            String msg = "Hot reloaded in " + param.getProcessName();
            log(Log.INFO, TAG, msg);
            mLogStore.append(TAG, msg);
        }
    }

    private void initRemotePrefs() {
        try {
            if ((getFrameworkProperties() & XposedInterface.PROP_CAP_REMOTE) == 0L) {
                return;
            }
            mRemotePrefs = getRemotePreferences(ConfigKeys.PREFS_GROUP);
            mConfig.reload(mRemotePrefs);
            mPrefsListener = (prefs, key) -> {
                mConfig.reload(prefs);
                mLayoutController.onConfigChanged();
            };
            mRemotePrefs.registerOnSharedPreferenceChangeListener(mPrefsListener);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "RemotePreferences unavailable, using defaults", t);
        }
    }
}
