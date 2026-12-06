package mynorant.kg.se.xposed;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import io.github.libxposed.api.XposedInterface;
import mynorant.kg.se.ConfigKeys;

/**
 * Multi-layer anti-obfuscation splash ad interceptor for KuGou Music using libxposed API 102.
 */
final class SplashAdBlocker {

    private static final String TAG = "KgSeSplash";

    private static final String CLS_ARK_SPLASH_FETCHER = "com.kugou.android.app.splash.ark.ArkSplashAdFetcher";
    private static final String CLS_SPLASH_MANAGER = "com.kugou.android.splash.SplashManager";
    private static final String CLS_TME_ADS = "com.tencentmusic.ad.TMEAds";
    private static final String CLS_FORE_SPLASH_FETCHER = "com.kugou.android.app.splash.foresplash.ForeSplashFetcher";
    private static final String CLS_FORE_SPLASH_REQUESTER = "com.kugou.android.app.splash.foresplash.ForeSplashRequester";
    private static final String CLS_FORE_SPLASH_ACTIVITY = "com.kugou.android.app.splash.foresplash.ForeNoBgSplashActivity";

    private static final String EXTRA_OPEN_WITHOUT_SPLASH = "key_open_app_without_splash";
    private static final String TME_SPLASH_POS_ID = "10040101";

    static final String ID_COLD_ARK_FETCH = "cold_ark_fetch";
    static final String PREFIX_COLD_SPLASH_MGR = "cold_splash_mgr:";
    static final String ID_TME_SPLASH_INTERVAL = "tme_splash_interval";
    static final String ID_TME_POS_OPEN = "tme_pos_open";
    static final String PREFIX_HOT_FORE_FETCH = "hot_fore_fetch:";
    static final String PREFIX_HOT_FORE_REQ = "hot_fore_req:";
    static final String PREFIX_FALLBACK_EXEC_START = "fallback_exec_start:";
    static final String ID_FALLBACK_FORE_ONCREATE = "fallback_fore_oncreate";

    private final XposedInterface mXposed;
    private final ConfigKeys.ModuleConfig mConfig;
    private final InterceptLogStore mLogStore;

    SplashAdBlocker(
            @NonNull XposedInterface xposed,
            @NonNull ConfigKeys.ModuleConfig config,
            @NonNull InterceptLogStore logStore
    ) {
        mXposed = xposed;
        mConfig = config;
        mLogStore = logStore;
    }

    void install(@NonNull ClassLoader classLoader) {
        hookColdArkFetcher(classLoader);
        hookColdSplashManager(classLoader);
        hookTmeAdsSdk(classLoader);
        hookHotForeSplashFetcher(classLoader);
        hookHotForeSplashRequester(classLoader);
        hookInstrumentationExecStartActivity();
        hookForeSplashActivityOnCreate(classLoader);
    }

    @Nullable
    XposedInterface.Hooker createHookerForId(@Nullable String id) {
        if (id == null) {
            return null;
        }
        if (ID_COLD_ARK_FETCH.equals(id)) {
            return createColdArkFetchHooker();
        }
        if (id.startsWith(PREFIX_COLD_SPLASH_MGR)) {
            return createColdSplashMgrHooker();
        }
        if (ID_TME_SPLASH_INTERVAL.equals(id)) {
            return createTmeSplashIntervalHooker();
        }
        if (ID_TME_POS_OPEN.equals(id)) {
            return createTmePosOpenHooker();
        }
        if (id.startsWith(PREFIX_HOT_FORE_FETCH)) {
            return createHotForeFetchHooker();
        }
        if (id.startsWith(PREFIX_HOT_FORE_REQ)) {
            return createHotForeReqHooker();
        }
        if (id.startsWith(PREFIX_FALLBACK_EXEC_START)) {
            int intentArgIdx = parseTrailingInt(id, PREFIX_FALLBACK_EXEC_START);
            return intentArgIdx >= 0 ? createExecStartHooker(intentArgIdx) : null;
        }
        if (ID_FALLBACK_FORE_ONCREATE.equals(id)) {
            return createForeActivityOnCreateHooker();
        }
        return null;
    }

    private void hookColdArkFetcher(@NonNull ClassLoader cl) {
        try {
            Class<?> clazz = Class.forName(CLS_ARK_SPLASH_FETCHER, false, cl);
            for (Method method : clazz.getDeclaredMethods()) {
                if (method.isSynthetic() || Modifier.isStatic(method.getModifiers())) {
                    continue;
                }
                if (method.getReturnType() != void.class) {
                    continue;
                }
                Class<?>[] params = method.getParameterTypes();
                if (params.length == 2 && params[0] == Intent.class
                        && (params[1] == Boolean.class || params[1] == boolean.class)) {
                    registerHook(method, ID_COLD_ARK_FETCH, createColdArkFetchHooker());
                    verboseLog("Hooked ArkSplashAdFetcher." + method.getName());
                }
            }
        } catch (Throwable t) {
            mXposed.log(Log.WARN, TAG, "hookColdArkFetcher skipped", t);
        }
    }

    private void hookColdSplashManager(@NonNull ClassLoader cl) {
        try {
            Class<?> clazz = Class.forName(CLS_SPLASH_MANAGER, false, cl);
            int idx = 0;
            for (Method method : clazz.getDeclaredMethods()) {
                if (method.isSynthetic() || !Modifier.isStatic(method.getModifiers())) {
                    continue;
                }
                if (method.getReturnType() == boolean.class && method.getParameterCount() == 0) {
                    registerHook(method, PREFIX_COLD_SPLASH_MGR + idx, createColdSplashMgrHooker());
                    verboseLog("Hooked SplashManager." + method.getName());
                    idx++;
                }
            }
        } catch (Throwable t) {
            mXposed.log(Log.WARN, TAG, "hookColdSplashManager skipped", t);
        }
    }

    private void hookTmeAdsSdk(@NonNull ClassLoader cl) {
        try {
            Class<?> clazz = Class.forName(CLS_TME_ADS, false, cl);
            try {
                Method checkInterval = clazz.getDeclaredMethod("checkSplashInterval", String.class, boolean.class);
                registerHook(checkInterval, ID_TME_SPLASH_INTERVAL, createTmeSplashIntervalHooker());
                verboseLog("Hooked TMEAds.checkSplashInterval");
            } catch (Throwable t) {
                mXposed.log(Log.WARN, TAG, "TMEAds.checkSplashInterval skipped", t);
            }

            try {
                Method checkPos = clazz.getDeclaredMethod("checkPosIdOpen", String.class);
                registerHook(checkPos, ID_TME_POS_OPEN, createTmePosOpenHooker());
                verboseLog("Hooked TMEAds.checkPosIdOpen");
            } catch (Throwable t) {
                mXposed.log(Log.WARN, TAG, "TMEAds.checkPosIdOpen skipped", t);
            }
        } catch (Throwable t) {
            mXposed.log(Log.WARN, TAG, "hookTmeAdsSdk skipped", t);
        }
    }

    private void hookHotForeSplashFetcher(@NonNull ClassLoader cl) {
        try {
            Class<?> clazz = Class.forName(CLS_FORE_SPLASH_FETCHER, false, cl);
            int idx = 0;
            for (Method method : clazz.getDeclaredMethods()) {
                int mods = method.getModifiers();
                if (method.isSynthetic() || !Modifier.isPublic(mods) || Modifier.isStatic(mods)) {
                    continue;
                }
                Class<?>[] params = method.getParameterTypes();
                if (method.getReturnType() == void.class && params.length == 1 && params[0].isInterface()) {
                    registerHook(method, PREFIX_HOT_FORE_FETCH + idx, createHotForeFetchHooker());
                    verboseLog("Hooked ForeSplashFetcher." + method.getName());
                    idx++;
                }
            }
        } catch (Throwable t) {
            mXposed.log(Log.WARN, TAG, "hookHotForeSplashFetcher skipped", t);
        }
    }

    private void hookHotForeSplashRequester(@NonNull ClassLoader cl) {
        try {
            Class<?> clazz = Class.forName(CLS_FORE_SPLASH_REQUESTER, false, cl);
            int idx = 0;
            for (Method method : clazz.getDeclaredMethods()) {
                int mods = method.getModifiers();
                if (method.isSynthetic() || !Modifier.isPublic(mods) || Modifier.isStatic(mods)) {
                    continue;
                }
                if (method.getReturnType() == void.class && method.getParameterCount() == 0) {
                    registerHook(method, PREFIX_HOT_FORE_REQ + idx, createHotForeReqHooker());
                    verboseLog("Hooked ForeSplashRequester." + method.getName());
                    idx++;
                }
            }
        } catch (Throwable t) {
            mXposed.log(Log.WARN, TAG, "hookHotForeSplashRequester skipped", t);
        }
    }

    private void hookInstrumentationExecStartActivity() {
        try {
            for (Method method : Instrumentation.class.getDeclaredMethods()) {
                if (!"execStartActivity".equals(method.getName())) {
                    continue;
                }
                Class<?>[] params = method.getParameterTypes();
                int intentIdx = -1;
                for (int i = 0; i < params.length; i++) {
                    if (params[i] == Intent.class) {
                        intentIdx = i;
                        break;
                    }
                }
                if (intentIdx >= 0) {
                    registerHook(
                            method,
                            PREFIX_FALLBACK_EXEC_START + intentIdx,
                            createExecStartHooker(intentIdx)
                    );
                }
            }
            verboseLog("Hooked Instrumentation.execStartActivity");
        } catch (Throwable t) {
            mXposed.log(Log.WARN, TAG, "hookInstrumentationExecStartActivity skipped", t);
        }
    }

    private void hookForeSplashActivityOnCreate(@NonNull ClassLoader cl) {
        try {
            Class<?> clazz = Class.forName(CLS_FORE_SPLASH_ACTIVITY, false, cl);
            Method onCreate = clazz.getDeclaredMethod("onCreate", Bundle.class);
            registerHook(onCreate, ID_FALLBACK_FORE_ONCREATE, createForeActivityOnCreateHooker());
            verboseLog("Hooked ForeNoBgSplashActivity.onCreate");
        } catch (Throwable t) {
            mXposed.log(Log.WARN, TAG, "hookForeSplashActivityOnCreate skipped", t);
        }
    }

    private void registerHook(
            @NonNull Method method,
            @NonNull String id,
            @NonNull XposedInterface.Hooker hooker
    ) {
        mXposed.hook(method)
                .setId(id)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker);
    }

    @NonNull
    private XposedInterface.Hooker createColdArkFetchHooker() {
        return chain -> {
            if (!mConfig.blockColdSplash) {
                return chain.proceed();
            }
            Intent origin = (Intent) chain.getArg(0);
            Intent copy = origin != null ? new Intent(origin) : new Intent();
            copy.putExtra(EXTRA_OPEN_WITHOUT_SPLASH, true);
            verboseLog("Blocked cold splash via ArkSplashAdFetcher flag");
            return chain.proceed(new Object[]{copy, chain.getArg(1)});
        };
    }

    @NonNull
    private XposedInterface.Hooker createColdSplashMgrHooker() {
        return chain -> {
            if (!mConfig.blockColdSplash) {
                return chain.proceed();
            }
            return Boolean.FALSE;
        };
    }

    @NonNull
    private XposedInterface.Hooker createTmeSplashIntervalHooker() {
        return chain -> {
            boolean isHotStart = Boolean.TRUE.equals(chain.getArg(1));
            if ((isHotStart && mConfig.blockHotSplash) || (!isHotStart && mConfig.blockColdSplash)) {
                verboseLog("Blocked TMEAds.checkSplashInterval, hot=" + isHotStart);
                return Boolean.FALSE;
            }
            return chain.proceed();
        };
    }

    @NonNull
    private XposedInterface.Hooker createTmePosOpenHooker() {
        return chain -> {
            Object posId = chain.getArg(0);
            if (TME_SPLASH_POS_ID.equals(posId) && (mConfig.blockColdSplash || mConfig.blockHotSplash)) {
                verboseLog("Blocked TMEAds.checkPosIdOpen for 10040101");
                return Boolean.FALSE;
            }
            return chain.proceed();
        };
    }

    @NonNull
    private XposedInterface.Hooker createHotForeFetchHooker() {
        return chain -> {
            if (!mConfig.blockHotSplash) {
                return chain.proceed();
            }
            verboseLog("Blocked ForeSplashFetcher.fetch");
            return null;
        };
    }

    @NonNull
    private XposedInterface.Hooker createHotForeReqHooker() {
        return chain -> {
            if (!mConfig.blockSplashPreload) {
                return chain.proceed();
            }
            verboseLog("Blocked ForeSplashRequester background preload");
            return null;
        };
    }

    @NonNull
    private XposedInterface.Hooker createExecStartHooker(int intentArgIdx) {
        return chain -> {
            if (mConfig.blockHotSplash || mConfig.blockSplashFallback) {
                Object arg = chain.getArg(intentArgIdx);
                if (arg instanceof Intent intent && isForeSplashIntent(intent)) {
                    verboseLog("Intercepted startActivity for splash: " + intent.getComponent());
                    return null;
                }
            }
            return chain.proceed();
        };
    }

    @NonNull
    private XposedInterface.Hooker createForeActivityOnCreateHooker() {
        return chain -> {
            // Proceed first so ForeNoBgSplashActivity initializes its internal delegate (this.d)
            // and onDestroy() will never throw NullPointerException.
            Object result = chain.proceed();
            if (mConfig.blockSplashFallback && chain.getThisObject() instanceof Activity activity) {
                verboseLog("Closed ForeNoBgSplashActivity fallback");
                activity.finish();
                activity.overridePendingTransition(0, 0);
            }
            return result;
        };
    }

    private static boolean isForeSplashIntent(@NonNull Intent intent) {
        ComponentName component = intent.getComponent();
        if (component == null) {
            return false;
        }
        String className = component.getClassName();
        if (CLS_FORE_SPLASH_ACTIVITY.equals(className)) {
            return true;
        }
        return className.startsWith("com.kugou.android.app.splash.")
                && className.contains("Fore")
                && className.endsWith("SplashActivity");
    }

    private static int parseTrailingInt(@NonNull String value, @NonNull String prefix) {
        try {
            return Integer.parseInt(value.substring(prefix.length()));
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private void verboseLog(@NonNull String msg) {
        if (mConfig.verboseLog) {
            mXposed.log(Log.INFO, TAG, msg);
            mLogStore.append(TAG, msg);
        }
    }
}
