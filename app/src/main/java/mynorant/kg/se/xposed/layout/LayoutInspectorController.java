package mynorant.kg.se.xposed.layout;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.ResultReceiver;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.FileInputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import io.github.libxposed.api.XposedInterface;
import mynorant.kg.se.ConfigKeys;
import mynorant.kg.se.xposed.InterceptLogStore;

/**
 * Coordinates in-host layout inspection, slide/tap touch disambiguation,
 * and persistent widget hiding across KuGou Activities.
 */
public final class LayoutInspectorController {

    private static final String TAG = "KgSeLayout";
    private static final String CLS_MEDIA_ACTIVITY = "com.kugou.android.app.MediaActivity";

    static final String ID_APP_ONCREATE = "layout_app_oncreate";
    static final String ID_VIEW_SET_VISIBILITY = "layout_view_set_visibility";
    static final String ID_DISPATCH_TOUCH_ACTIVITY = "layout_dispatch_touch_activity";
    static final String ID_DISPATCH_TOUCH_MEDIA = "layout_dispatch_touch_media";

    private static final ThreadLocal<Boolean> INTERNAL_VISIBILITY_GUARD = new ThreadLocal<>();

    private final XposedInterface mXposed;
    private final ConfigKeys.ModuleConfig mConfig;
    private final InterceptLogStore mLogStore;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final HiddenRuleStore mRuleStore = new HiddenRuleStore();
    private final Set<View> mExcludedOverlays =
            Collections.newSetFromMap(new WeakHashMap<>());
    private final FloatingInspectorOverlay mOverlay;

    private Application mApplication;
    private Application.ActivityLifecycleCallbacks mLifecycleCallbacks;
    private BroadcastReceiver mBridgeReceiver;
    private WeakReference<Activity> mTopActivityRef = new WeakReference<>(null);
    private WeakReference<View> mObservedDecorRef = new WeakReference<>(null);
    private ViewTreeObserver.OnGlobalLayoutListener mGlobalLayoutListener;

    private final Runnable mDebouncedLayoutTask = this::onDebouncedLayoutPass;
    private final Runnable mViewportRefreshEarlyTask = this::runViewportRefresh;
    private final Runnable mViewportRefreshLateTask = this::runViewportRefresh;

    // Touch tracking for slide vs tap disambiguation
    private int mTouchSlop = 24;
    private boolean mTouchStartedInPanel = false;
    private boolean mIsTouchingHost = false;
    private boolean mIsDrag = false;
    private float mDownRawX = 0f;
    private float mDownRawY = 0f;
    private float mPendingHintX = -1f;
    private float mPendingHintY = -1f;
    private int mLastEventIdentity = 0;
    private int mLastEventAction = -1;
    private long mLastEventTime = -1L;

    public LayoutInspectorController(
            @NonNull XposedInterface xposed,
            @NonNull ConfigKeys.ModuleConfig config,
            @NonNull InterceptLogStore logStore
    ) {
        mXposed = xposed;
        mConfig = config;
        mLogStore = logStore;
        mOverlay = new FloatingInspectorOverlay(mRuleStore, mExcludedOverlays, new FloatingInspectorOverlay.HostActions() {
            @Override
            public void onToggleHideView(@NonNull View target, @NonNull String label, boolean hide) {
                handleToggleHideView(target, label, hide);
            }

            @Override
            public void onRestoreRule(@NonNull ViewRule rule) {
                handleRestoreRule(rule);
            }

            @Override
            public void onClearAllRules() {
                handleClearAllRules();
            }
        });
    }

    public void install(@NonNull ClassLoader cl) {
        hookApplicationOnCreate();
        hookViewSetVisibility();
        hookTouchDispatch(cl);
    }

    @Nullable
    public XposedInterface.Hooker createHookerForId(@Nullable String id) {
        if (id == null) {
            return null;
        }
        return switch (id) {
            case ID_APP_ONCREATE -> createAppOnCreateHooker();
            case ID_VIEW_SET_VISIBILITY -> createSetVisibilityHooker();
            case ID_DISPATCH_TOUCH_ACTIVITY, ID_DISPATCH_TOUCH_MEDIA -> createDispatchTouchHooker();
            default -> null;
        };
    }

    public void onConfigChanged() {
        mMainHandler.post(() -> {
            mLogStore.syncClearedEpoch(mConfig.clearLogsEpoch);
            mRuleStore.syncClearedEpoch(mConfig.clearRulesEpoch, this::restoreAllHiddenViews);
            syncImportedRulesFromRemote();
            Activity top = mTopActivityRef.get();
            if (mConfig.layoutInspectorEnabled) {
                if (top != null && !top.isFinishing() && !top.isDestroyed()) {
                    mOverlay.attachTo(top);
                }
            } else {
                mOverlay.detach();
            }
            if (mConfig.widgetHiderEnabled) {
                if (top != null && !top.isFinishing() && !top.isDestroyed()) {
                    applyRulesOnActivity(top);
                }
            } else {
                restoreAllHiddenViews();
            }
            if (mOverlay.isAttached()) {
                mOverlay.onHiddenStateChanged();
            }
        });
    }

    public void cleanupForHotReload() {
        mMainHandler.removeCallbacksAndMessages(null);
        Runnable cleanup = () -> {
            detachGlobalLayoutListener();
            mOverlay.detach();
            if (mApplication != null && mBridgeReceiver != null) {
                try {
                    mApplication.unregisterReceiver(mBridgeReceiver);
                } catch (Throwable ignored) {
                }
            }
            mBridgeReceiver = null;
            if (mApplication != null && mLifecycleCallbacks != null) {
                try {
                    mApplication.unregisterActivityLifecycleCallbacks(mLifecycleCallbacks);
                } catch (Throwable ignored) {
                }
            }
            mLifecycleCallbacks = null;
            mApplication = null;
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cleanup.run();
        } else {
            mMainHandler.post(cleanup);
        }
    }

    public void attachExistingApplication() {
        mMainHandler.post(() -> {
            Application app = findCurrentApplication();
            if (app != null) {
                onApplicationReady(app);
            }
            Activity top = findResumedActivity();
            if (top != null && !top.isFinishing() && !top.isDestroyed()) {
                onActivityResumedInternal(top);
            }
        });
    }

    private void hookApplicationOnCreate() {
        try {
            Method method = Instrumentation.class.getDeclaredMethod("callApplicationOnCreate", Application.class);
            registerHook(method, ID_APP_ONCREATE, createAppOnCreateHooker());
        } catch (Throwable t) {
            mXposed.log(Log.WARN, TAG, "Failed to hook Instrumentation.callApplicationOnCreate", t);
        }
    }

    private void hookViewSetVisibility() {
        try {
            Method method = View.class.getDeclaredMethod("setVisibility", int.class);
            registerHook(method, ID_VIEW_SET_VISIBILITY, createSetVisibilityHooker());
        } catch (Throwable t) {
            mXposed.log(Log.WARN, TAG, "Failed to hook View.setVisibility", t);
        }
    }

    private void hookTouchDispatch(@NonNull ClassLoader cl) {
        try {
            Method activityDispatch = Activity.class.getDeclaredMethod("dispatchTouchEvent", MotionEvent.class);
            registerHook(activityDispatch, ID_DISPATCH_TOUCH_ACTIVITY, createDispatchTouchHooker());
        } catch (Throwable t) {
            mXposed.log(Log.WARN, TAG, "Failed to hook Activity.dispatchTouchEvent", t);
        }
        try {
            Class<?> mediaActivityCls = Class.forName(CLS_MEDIA_ACTIVITY, false, cl);
            Method mediaDispatch = mediaActivityCls.getDeclaredMethod("dispatchTouchEvent", MotionEvent.class);
            registerHook(mediaDispatch, ID_DISPATCH_TOUCH_MEDIA, createDispatchTouchHooker());
        } catch (Throwable t) {
            mXposed.log(Log.WARN, TAG, "MediaActivity.dispatchTouchEvent hook skipped", t);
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
    private XposedInterface.Hooker createAppOnCreateHooker() {
        return chain -> {
            Object res = chain.proceed();
            Object arg = chain.getArg(0);
            if (arg instanceof Application app) {
                onApplicationReady(app);
            }
            return res;
        };
    }

    @NonNull
    private XposedInterface.Hooker createSetVisibilityHooker() {
        return chain -> {
            if (Boolean.TRUE.equals(INTERNAL_VISIBILITY_GUARD.get())) {
                return chain.proceed();
            }
            if (!mConfig.widgetHiderEnabled || mRuleStore.isEmpty()) {
                return chain.proceed();
            }
            Object thisObj = chain.getThisObject();
            if (!(thisObj instanceof View view)) {
                return chain.proceed();
            }
            if (!mRuleStore.quickCandidateCheck(view) || isInsideOverlay(view)) {
                return chain.proceed();
            }
            int requestedVis = (Integer) chain.getArg(0);
            if (mRuleStore.isHiddenView(view)) {
                mRuleStore.updateOriginalVisibility(view, requestedVis);
                if (requestedVis != View.GONE) {
                    return chain.proceed(new Object[]{View.GONE});
                }
                return chain.proceed();
            }
            if (requestedVis != View.GONE && view.isAttachedToWindow()) {
                ViewRule matched = mRuleStore.findMatchingRule(view, currentActivityName());
                if (matched != null) {
                    mRuleStore.markHidden(view, requestedVis);
                    verboseLog("Enforced hidden rule on setVisibility: " + matched.displayLabel);
                    return chain.proceed(new Object[]{View.GONE});
                }
            }
            return chain.proceed();
        };
    }

    @NonNull
    private XposedInterface.Hooker createDispatchTouchHooker() {
        return chain -> {
            if (!mConfig.layoutInspectorEnabled || !mOverlay.isAttached()) {
                return chain.proceed();
            }
            if (!(chain.getThisObject() instanceof Activity activity)
                    || !(chain.getArg(0) instanceof MotionEvent ev)) {
                return chain.proceed();
            }
            int identity = System.identityHashCode(ev);
            int action = ev.getActionMasked();
            long eventTime = ev.getEventTime();
            // Deduplicate when MediaActivity.dispatchTouchEvent calls super.dispatchTouchEvent(ev)
            if (identity == mLastEventIdentity && action == mLastEventAction && eventTime == mLastEventTime) {
                return chain.proceed();
            }
            mLastEventIdentity = identity;
            mLastEventAction = action;
            mLastEventTime = eventTime;

            return handleActivityTouch(activity, ev, chain);
        };
    }

    private Object handleActivityTouch(
            @NonNull Activity activity,
            @NonNull MotionEvent ev,
            @NonNull XposedInterface.Chain chain
    ) throws Throwable {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            mTouchStartedInPanel = mOverlay.isPointInsidePanel(ev.getRawX(), ev.getRawY());
            mIsTouchingHost = !mTouchStartedInPanel;
            if (mIsTouchingHost) {
                cancelPendingViewportRefreshes();
            }
            mIsDrag = false;
            mDownRawX = ev.getRawX();
            mDownRawY = ev.getRawY();
            return chain.proceed();
        }
        if (mTouchStartedInPanel) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                mTouchStartedInPanel = false;
            }
            return chain.proceed();
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (!mIsDrag && Math.hypot(ev.getRawX() - mDownRawX, ev.getRawY() - mDownRawY) > mTouchSlop) {
                mIsDrag = true;
            }
            return chain.proceed();
        }
        if (action == MotionEvent.ACTION_UP) {
            mIsTouchingHost = false;
            if (mIsDrag) {
                // Slide / scroll gesture: let KuGou scroll normally and focus inspector on the scrolled viewport.
                Object res = chain.proceed();
                float midX = (mDownRawX + ev.getRawX()) * 0.5f;
                float midY = (mDownRawY + ev.getRawY()) * 0.5f;
                scheduleViewportRefresh(midX, midY, 320L, 800L);
                return res;
            }
            // Tap gesture
            if (mOverlay.isPickMode()) {
                View root = activity.findViewById(android.R.id.content);
                if (root == null && activity.getWindow() != null) {
                    root = activity.getWindow().getDecorView();
                }
                View hit = root != null
                        ? ViewNode.hitTest(root, ev.getRawX(), ev.getRawY(), mExcludedOverlays)
                        : null;
                MotionEvent cancel = MotionEvent.obtain(ev);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                try {
                    chain.proceed(new Object[]{cancel});
                } finally {
                    cancel.recycle();
                }
                if (hit != null) {
                    mOverlay.locateAndHighlight(hit);
                }
                return Boolean.TRUE;
            } else {
                Object res = chain.proceed();
                scheduleViewportRefresh(-1f, -1f, 400L, 900L);
                return res;
            }
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            mIsTouchingHost = false;
        }
        return chain.proceed();
    }

    private void onApplicationReady(@NonNull Application app) {
        mLogStore.init(app);
        mLogStore.syncClearedEpoch(mConfig.clearLogsEpoch);
        mRuleStore.init(app);
        mRuleStore.syncClearedEpoch(mConfig.clearRulesEpoch, null);
        syncImportedRulesFromRemote();
        mTouchSlop = ViewConfiguration.get(app).getScaledTouchSlop();
        registerBridgeReceiver(app);

        if (mApplication == app && mLifecycleCallbacks != null) {
            return;
        }
        if (mApplication != null && mLifecycleCallbacks != null) {
            try {
                mApplication.unregisterActivityLifecycleCallbacks(mLifecycleCallbacks);
            } catch (Throwable ignored) {
            }
        }
        mApplication = app;
        mLifecycleCallbacks = new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
            }

            @Override
            public void onActivityStarted(@NonNull Activity activity) {
            }

            @Override
            public void onActivityResumed(@NonNull Activity activity) {
                onActivityResumedInternal(activity);
            }

            @Override
            public void onActivityPaused(@NonNull Activity activity) {
                if (mTopActivityRef.get() == activity) {
                    detachGlobalLayoutListener();
                }
            }

            @Override
            public void onActivityStopped(@NonNull Activity activity) {
            }

            @Override
            public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
            }

            @Override
            public void onActivityDestroyed(@NonNull Activity activity) {
                if (mTopActivityRef.get() == activity) {
                    detachGlobalLayoutListener();
                    mOverlay.detach();
                    mTopActivityRef = new WeakReference<>(null);
                }
            }
        };
        app.registerActivityLifecycleCallbacks(mLifecycleCallbacks);
    }

    private void onActivityResumedInternal(@NonNull Activity activity) {
        mTopActivityRef = new WeakReference<>(activity);
        mLogStore.init(activity.getApplicationContext());
        mLogStore.syncClearedEpoch(mConfig.clearLogsEpoch);
        mRuleStore.init(activity.getApplicationContext());
        mRuleStore.syncClearedEpoch(mConfig.clearRulesEpoch, null);
        syncImportedRulesFromRemote();
        attachGlobalLayoutListener(activity);

        if (mConfig.widgetHiderEnabled && !mRuleStore.isEmpty()) {
            applyRulesOnActivity(activity);
        }
        if (mConfig.layoutInspectorEnabled) {
            mOverlay.attachTo(activity);
            scheduleViewportRefresh(-1f, -1f, 300L, 0L);
        } else {
            mOverlay.detach();
        }
    }

    private void attachGlobalLayoutListener(@NonNull Activity activity) {
        detachGlobalLayoutListener();
        View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
        if (decor == null) {
            return;
        }
        mObservedDecorRef = new WeakReference<>(decor);
        mGlobalLayoutListener = () -> {
            mMainHandler.removeCallbacks(mDebouncedLayoutTask);
            mMainHandler.postDelayed(mDebouncedLayoutTask, 180L);
        };
        decor.getViewTreeObserver().addOnGlobalLayoutListener(mGlobalLayoutListener);
    }

    private void detachGlobalLayoutListener() {
        mMainHandler.removeCallbacks(mDebouncedLayoutTask);
        cancelPendingViewportRefreshes();
        View decor = mObservedDecorRef.get();
        if (decor != null && mGlobalLayoutListener != null) {
            try {
                ViewTreeObserver vto = decor.getViewTreeObserver();
                if (vto.isAlive()) {
                    vto.removeOnGlobalLayoutListener(mGlobalLayoutListener);
                }
            } catch (Throwable ignored) {
            }
        }
        mGlobalLayoutListener = null;
        mObservedDecorRef = new WeakReference<>(null);
    }

    private void onDebouncedLayoutPass() {
        Activity top = mTopActivityRef.get();
        if (top == null || top.isFinishing() || top.isDestroyed()) {
            return;
        }
        if (mConfig.widgetHiderEnabled && !mRuleStore.isEmpty()) {
            applyRulesOnActivity(top);
        }
    }

    private void cancelPendingViewportRefreshes() {
        mMainHandler.removeCallbacks(mViewportRefreshEarlyTask);
        mMainHandler.removeCallbacks(mViewportRefreshLateTask);
    }

    private void scheduleViewportRefresh(float hintX, float hintY, long earlyDelayMs, long lateDelayMs) {
        cancelPendingViewportRefreshes();
        mPendingHintX = hintX;
        mPendingHintY = hintY;
        if (earlyDelayMs > 0L) {
            mMainHandler.postDelayed(mViewportRefreshEarlyTask, earlyDelayMs);
        }
        if (lateDelayMs > 0L) {
            mMainHandler.postDelayed(mViewportRefreshLateTask, lateDelayMs);
        }
    }

    private void runViewportRefresh() {
        if (!mConfig.layoutInspectorEnabled || !mOverlay.isAttached() || mIsTouchingHost) {
            return;
        }
        Activity top = mTopActivityRef.get();
        if (top == null || top.isFinishing() || top.isDestroyed()) {
            return;
        }
        View viewport = ViewNode.findPrimaryViewportContainer(top, mPendingHintX, mPendingHintY, mExcludedOverlays);
        mOverlay.refreshForActiveViewport(viewport);
    }

    private void applyRulesOnActivity(@NonNull Activity activity) {
        if (!mConfig.widgetHiderEnabled || mRuleStore.isEmpty()) {
            return;
        }
        View root = activity.findViewById(android.R.id.content);
        if (root == null && activity.getWindow() != null) {
            root = activity.getWindow().getDecorView();
        }
        if (root == null) {
            return;
        }
        applyRulesRecursive(root, activity.getClass().getName());
    }

    private void applyRulesRecursive(@NonNull View view, @NonNull String activityName) {
        if (mExcludedOverlays.contains(view)) {
            return;
        }
        if (!mRuleStore.isHiddenView(view) && view.getVisibility() != View.GONE) {
            ViewRule matched = mRuleStore.findMatchingRule(view, activityName);
            if (matched != null) {
                int orig = view.getVisibility();
                mRuleStore.markHidden(view, orig);
                setVisibilityInternal(view, View.GONE);
                verboseLog("Hid matched widget: " + matched.displayLabel);
                return;
            }
        }
        if (view instanceof ViewGroup vg) {
            int count = vg.getChildCount();
            for (int i = 0; i < count; i++) {
                View child = vg.getChildAt(i);
                if (child != null) {
                    applyRulesRecursive(child, activityName);
                }
            }
        }
    }

    private void handleToggleHideView(@NonNull View target, @NonNull String label, boolean hide) {
        Activity top = mTopActivityRef.get();
        String activityName = top != null ? top.getClass().getName() : currentActivityName();
        if (hide) {
            ViewRule rule = ViewRule.captureFrom(target, activityName, label);
            mRuleStore.addRule(rule);
            int origVis = mRuleStore.isHiddenView(target) ? View.VISIBLE : target.getVisibility();
            mRuleStore.markHidden(target, origVis);
            setVisibilityInternal(target, View.GONE);
            verboseLog("Persisted hide rule: " + rule.displayLabel + " (" + rule.resEntryName + ")");
        } else {
            ViewRule existing = mRuleStore.findMatchingRule(target, activityName);
            if (existing != null) {
                mRuleStore.removeRule(existing.id);
            }
            int origVis = mRuleStore.unmarkAndGetOriginalVisibility(target);
            setVisibilityInternal(target, origVis);
            verboseLog("Restored widget: " + label);
        }
        mOverlay.onHiddenStateChanged();
    }

    private void handleRestoreRule(@NonNull ViewRule rule) {
        if (mRuleStore.removeRule(rule.id)) {
            mRuleStore.restoreMatchingRemovedRule(rule, this::setVisibilityInternal);
        }
    }

    private void handleClearAllRules() {
        mRuleStore.clearAll(mConfig.clearRulesEpoch);
        restoreAllHiddenViews();
    }

    private void restoreAllHiddenViews() {
        mRuleStore.restoreAllCurrentlyHidden(this::setVisibilityInternal);
    }

    private void setVisibilityInternal(@NonNull View view, int visibility) {
        INTERNAL_VISIBILITY_GUARD.set(Boolean.TRUE);
        try {
            view.setVisibility(visibility);
        } finally {
            INTERNAL_VISIBILITY_GUARD.remove();
        }
    }

    private boolean isInsideOverlay(@NonNull View view) {
        if (mExcludedOverlays.isEmpty()) {
            return false;
        }
        View cur = view;
        while (cur != null) {
            if (mExcludedOverlays.contains(cur)) {
                return true;
            }
            if (!(cur.getParent() instanceof View parentView)) {
                break;
            }
            cur = parentView;
        }
        return false;
    }

    @NonNull
    private String currentActivityName() {
        Activity top = mTopActivityRef.get();
        return top != null ? top.getClass().getName() : "";
    }

    @Nullable
    private static Application findCurrentApplication() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method currentApp = at.getDeclaredMethod("currentApplication");
            Object res = currentApp.invoke(null);
            return res instanceof Application app ? app : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private static Activity findResumedActivity() {
        try {
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Method currentAt = atClass.getDeclaredMethod("currentActivityThread");
            Object at = currentAt.invoke(null);
            if (at == null) {
                return null;
            }
            Field activitiesField = atClass.getDeclaredField("mActivities");
            activitiesField.setAccessible(true);
            Object mapObj = activitiesField.get(at);
            if (!(mapObj instanceof Map<?, ?> map)) {
                return null;
            }
            for (Object record : map.values()) {
                if (record == null) {
                    continue;
                }
                Field pausedField = record.getClass().getDeclaredField("paused");
                pausedField.setAccessible(true);
                if (!pausedField.getBoolean(record)) {
                    Field actField = record.getClass().getDeclaredField("activity");
                    actField.setAccessible(true);
                    Object act = actField.get(record);
                    if (act instanceof Activity activity) {
                        return activity;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private void registerBridgeReceiver(@NonNull Application app) {
        if (mBridgeReceiver != null) {
            return;
        }
        mBridgeReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || !ConfigKeys.ACTION_HOST_BRIDGE.equals(intent.getAction())) {
                    return;
                }
                String expectedToken = mConfig.bridgeToken;
                String providedToken = intent.getStringExtra(ConfigKeys.EXTRA_BRIDGE_TOKEN);
                if (expectedToken == null || expectedToken.isEmpty() || !expectedToken.equals(providedToken)) {
                    return;
                }
                mLogStore.init(app);
                mRuleStore.init(app);

                String op = intent.getStringExtra(ConfigKeys.EXTRA_BRIDGE_OP);
                ResultReceiver rr = intent.getParcelableExtra(
                        ConfigKeys.EXTRA_BRIDGE_RECEIVER, ResultReceiver.class);
                Bundle result = new Bundle();
                int resultCode = 0;

                if (ConfigKeys.OP_PULL_SNAPSHOT.equals(op)) {
                    result.putString(ConfigKeys.RESULT_RULES_JSON, mRuleStore.exportJson(true));
                    result.putInt(ConfigKeys.RESULT_RULE_COUNT, mRuleStore.getRules().size());
                    result.putString(ConfigKeys.RESULT_LOG_TEXT, mLogStore.readAll());
                    resultCode = 1;
                } else if (ConfigKeys.OP_IMPORT_RULES.equals(op)) {
                    String payload = intent.getStringExtra(ConfigKeys.EXTRA_BRIDGE_PAYLOAD);
                    long epoch = intent.getLongExtra(ConfigKeys.EXTRA_BRIDGE_EPOCH, 0L);
                    int imported = mRuleStore.importFromJson(payload, epoch);
                    result.putInt(ConfigKeys.RESULT_IMPORTED_COUNT, imported);
                    result.putString(ConfigKeys.RESULT_RULES_JSON, mRuleStore.exportJson(true));
                    result.putInt(ConfigKeys.RESULT_RULE_COUNT, mRuleStore.getRules().size());
                    resultCode = imported >= 0 ? 1 : 0;
                    if (imported > 0) {
                        Activity top = mTopActivityRef.get();
                        if (top != null && !top.isFinishing() && !top.isDestroyed() && mConfig.widgetHiderEnabled) {
                            applyRulesOnActivity(top);
                        }
                        if (mOverlay.isAttached()) {
                            mOverlay.onHiddenStateChanged();
                        }
                        verboseLog("Imported hidden rules: " + imported);
                    }
                } else if (ConfigKeys.OP_CLEAR_RULES.equals(op)) {
                    long epoch = intent.getLongExtra(ConfigKeys.EXTRA_BRIDGE_EPOCH, 0L);
                    mRuleStore.clearAll(epoch);
                    restoreAllHiddenViews();
                    if (mOverlay.isAttached()) {
                        mOverlay.onHiddenStateChanged();
                    }
                    resultCode = 1;
                } else if (ConfigKeys.OP_CLEAR_LOGS.equals(op)) {
                    long epoch = intent.getLongExtra(ConfigKeys.EXTRA_BRIDGE_EPOCH, 0L);
                    mLogStore.clear(epoch);
                    resultCode = 1;
                }

                if (rr != null) {
                    rr.send(resultCode, result);
                }
            }
        };
        try {
            app.registerReceiver(
                    mBridgeReceiver,
                    new IntentFilter(ConfigKeys.ACTION_HOST_BRIDGE),
                    Context.RECEIVER_EXPORTED
            );
        } catch (Throwable t) {
            mBridgeReceiver = null;
            mXposed.log(Log.WARN, TAG, "Failed to register host bridge receiver", t);
        }
    }

    private void syncImportedRulesFromRemote() {
        long remoteEpoch = mConfig.importRulesEpoch;
        if (remoteEpoch <= 0L || remoteEpoch <= mRuleStore.getLastImportedEpoch()) {
            return;
        }
        try {
            if ((mXposed.getFrameworkProperties() & XposedInterface.PROP_CAP_REMOTE) == 0L) {
                return;
            }
            try (ParcelFileDescriptor pfd = mXposed.openRemoteFile(ConfigKeys.REMOTE_FILE_IMPORTED_RULES);
                 FileInputStream fis = new FileInputStream(pfd.getFileDescriptor())) {
                byte[] bytes = fis.readAllBytes();
                if (bytes.length > 0) {
                    String json = new String(bytes, StandardCharsets.UTF_8);
                    int imported = mRuleStore.importFromJson(json, remoteEpoch);
                    if (imported > 0) {
                        verboseLog("Synced imported rules from remote file: " + imported);
                    }
                }
            }
        } catch (Throwable t) {
            mXposed.log(Log.WARN, TAG, "syncImportedRulesFromRemote skipped", t);
        }
    }

    private void verboseLog(@NonNull String msg) {
        if (mConfig.verboseLog) {
            mXposed.log(Log.INFO, TAG, msg);
            mLogStore.append(TAG, msg);
        }
    }
}
