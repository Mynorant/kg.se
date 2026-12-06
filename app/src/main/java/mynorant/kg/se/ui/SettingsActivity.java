package mynorant.kg.se.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ResultReceiver;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import mynorant.kg.se.ConfigKeys;
import mynorant.kg.se.XposedBridgeState;
import mynorant.kg.se.xposed.layout.HiddenRuleStore;
import mynorant.kg.se.xposed.layout.ViewRule;

/**
 * Compact geek-style configuration panel built strictly with native Android SDK Views and Monet tokens.
 */
public final class SettingsActivity extends Activity {

    private static final int REQ_IMPORT_RULES = 1001;
    private static final int REQ_EXPORT_RULES = 1002;
    private static final int REQ_EXPORT_LOGS = 1003;

    private static final String CACHE_RULES_FILE = "kg_se_rules_cache.json";
    private static final String CACHE_LOGS_FILE = "kg_se_log_cache.log";

    private interface BridgeCallback {
        void onComplete(boolean ok, @Nullable Bundle data);
    }

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final XposedBridgeState.StateListener mBridgeListener = this::syncStateFromBridge;

    private TextView mModuleStatusView;
    private TextView mFrameworkView;

    private Switch mColdSplashSwitch;
    private Switch mHotSplashSwitch;
    private Switch mPreloadSwitch;
    private Switch mFallbackSwitch;
    private Switch mLayoutInspectorSwitch;
    private Switch mWidgetHiderSwitch;
    private TextView mImportRulesButton;
    private TextView mExportRulesButton;
    private TextView mClearRulesButton;
    private Switch mVerboseLogSwitch;
    private TextView mClearLogsButton;
    private TextView mExportLogsButton;
    private TextView mRepoLinkValueView;

    private String mPendingExportRulesJson;
    private String mPendingExportLogText;
    private boolean mSyncingUi = false;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ensureBridgeToken();
        try {
            buildAndSetContent();
        } catch (Throwable t) {
            Log.e("KuGouSE", "UI init failed", t);
            TextView fallback = new TextView(this);
            fallback.setText("UI init failed: " + t.getClass().getSimpleName() + ": " + t.getMessage());
            fallback.setPadding(48, 96, 48, 48);
            setContentView(fallback);
        }
        XposedBridgeState.addListener(mBridgeListener);
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncStateFromBridge();
        pullHostSnapshotQuietly();
    }

    @Override
    protected void onDestroy() {
        XposedBridgeState.removeListener(mBridgeListener);
        mMainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        buildAndSetContent();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            if (requestCode == REQ_EXPORT_RULES) {
                mPendingExportRulesJson = null;
            } else if (requestCode == REQ_EXPORT_LOGS) {
                mPendingExportLogText = null;
            }
            return;
        }
        Uri uri = data.getData();
        if (requestCode == REQ_IMPORT_RULES) {
            handleImportRulesUri(uri);
        } else if (requestCode == REQ_EXPORT_RULES) {
            String payload = mPendingExportRulesJson;
            mPendingExportRulesJson = null;
            if (payload != null && writeUriText(uri, payload)) {
                flashButtonLabel(mExportRulesButton, "已导出", "导出");
            } else {
                flashButtonLabel(mExportRulesButton, "失败", "导出");
            }
        } else if (requestCode == REQ_EXPORT_LOGS) {
            String payload = mPendingExportLogText;
            mPendingExportLogText = null;
            if (payload != null && writeUriText(uri, payload)) {
                flashButtonLabel(mExportLogsButton, "已导出", "导出");
            } else {
                flashButtonLabel(mExportLogsButton, "失败", "导出");
            }
        }
    }

    private void buildAndSetContent() {
        MonetPalette palette = MonetPalette.resolve(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(palette.background);

        int basePadH = GeekPanelUi.dpInt(this, 14);
        int basePadV = GeekPanelUi.dpInt(this, 10);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets sys = insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(
                    sys.left + basePadH,
                    sys.top + basePadV,
                    sys.right + basePadH,
                    sys.bottom + basePadV
            );
            return insets;
        });

        // Header bar: title + compact version/API tag
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(
                GeekPanelUi.dpInt(this, 2),
                GeekPanelUi.dpInt(this, 4),
                GeekPanelUi.dpInt(this, 2),
                GeekPanelUi.dpInt(this, 10)
        );

        TextView titleView = new TextView(this);
        titleView.setText("酷狗SE");
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setTextColor(palette.textPrimary);
        titleView.setLayoutParams(new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
        ));
        header.addView(titleView);

        TextView metaView = new TextView(this);
        metaView.setText("v1.0 · API102");
        metaView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        metaView.setTypeface(Typeface.MONOSPACE);
        metaView.setTextColor(palette.textSecondary);
        header.addView(metaView);

        root.addView(header);

        View topDivider = new View(this);
        topDivider.setBackgroundColor(palette.divider);
        topDivider.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, GeekPanelUi.dpInt(this, 1))
        ));
        root.addView(topDivider);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
        ));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, GeekPanelUi.dpInt(this, 4), 0, GeekPanelUi.dpInt(this, 12));

        // Section: 运行状态
        content.addView(GeekPanelUi.createSectionTitle(this, palette, "运行状态"));
        LinearLayout statusGroup = GeekPanelUi.createGroupContainer(this, palette);
        boolean activated = XposedBridgeState.isActivated();
        mModuleStatusView = GeekPanelUi.addStatusRow(
                statusGroup,
                palette,
                "模块状态",
                activated ? "已激活" : "未激活",
                activated
        );
        GeekPanelUi.addDivider(statusGroup, palette);
        mFrameworkView = GeekPanelUi.addStatusRow(
                statusGroup,
                palette,
                "框架版本",
                XposedBridgeState.getFrameworkSummary(),
                activated
        );
        content.addView(statusGroup);

        // Section: 开屏拦截
        SharedPreferences prefs = activePrefs();
        content.addView(GeekPanelUi.createSectionTitle(this, palette, "开屏拦截"));
        LinearLayout splashGroup = GeekPanelUi.createGroupContainer(this, palette);
        mColdSplashSwitch = GeekPanelUi.addSwitchRow(
                splashGroup,
                palette,
                "去除冷启动开屏",
                prefs.getBoolean(ConfigKeys.KEY_BLOCK_COLD_SPLASH, ConfigKeys.DEFAULT_BLOCK_COLD_SPLASH),
                (btn, isChecked) -> savePref(ConfigKeys.KEY_BLOCK_COLD_SPLASH, isChecked)
        );
        GeekPanelUi.addDivider(splashGroup, palette);
        mHotSplashSwitch = GeekPanelUi.addSwitchRow(
                splashGroup,
                palette,
                "去除热启动开屏",
                prefs.getBoolean(ConfigKeys.KEY_BLOCK_HOT_SPLASH, ConfigKeys.DEFAULT_BLOCK_HOT_SPLASH),
                (btn, isChecked) -> savePref(ConfigKeys.KEY_BLOCK_HOT_SPLASH, isChecked)
        );
        GeekPanelUi.addDivider(splashGroup, palette);
        mPreloadSwitch = GeekPanelUi.addSwitchRow(
                splashGroup,
                palette,
                "阻断广告预拉取",
                prefs.getBoolean(ConfigKeys.KEY_BLOCK_SPLASH_PRELOAD, ConfigKeys.DEFAULT_BLOCK_SPLASH_PRELOAD),
                (btn, isChecked) -> savePref(ConfigKeys.KEY_BLOCK_SPLASH_PRELOAD, isChecked)
        );
        GeekPanelUi.addDivider(splashGroup, palette);
        mFallbackSwitch = GeekPanelUi.addSwitchRow(
                splashGroup,
                palette,
                "拦截开屏页兜底",
                prefs.getBoolean(ConfigKeys.KEY_BLOCK_SPLASH_FALLBACK, ConfigKeys.DEFAULT_BLOCK_SPLASH_FALLBACK),
                (btn, isChecked) -> savePref(ConfigKeys.KEY_BLOCK_SPLASH_FALLBACK, isChecked)
        );
        content.addView(splashGroup);

        // Section: 布局精简
        content.addView(GeekPanelUi.createSectionTitle(this, palette, "布局精简"));
        LinearLayout layoutGroup = GeekPanelUi.createGroupContainer(this, palette);
        mLayoutInspectorSwitch = GeekPanelUi.addSwitchRow(
                layoutGroup,
                palette,
                "开启布局探测",
                prefs.getBoolean(ConfigKeys.KEY_LAYOUT_INSPECTOR_ENABLED, ConfigKeys.DEFAULT_LAYOUT_INSPECTOR_ENABLED),
                (btn, isChecked) -> savePref(ConfigKeys.KEY_LAYOUT_INSPECTOR_ENABLED, isChecked)
        );
        GeekPanelUi.addDivider(layoutGroup, palette);
        mWidgetHiderSwitch = GeekPanelUi.addSwitchRow(
                layoutGroup,
                palette,
                "启用控件隐藏",
                prefs.getBoolean(ConfigKeys.KEY_WIDGET_HIDER_ENABLED, ConfigKeys.DEFAULT_WIDGET_HIDER_ENABLED),
                (btn, isChecked) -> savePref(ConfigKeys.KEY_WIDGET_HIDER_ENABLED, isChecked)
        );
        GeekPanelUi.addDivider(layoutGroup, palette);
        TextView[] ruleManageBtns = GeekPanelUi.addDualActionRow(
                layoutGroup,
                palette,
                "隐藏规则管理",
                "导入",
                v -> launchImportRulesPicker(),
                "导出",
                v -> triggerExportRules()
        );
        mImportRulesButton = ruleManageBtns[0];
        mExportRulesButton = ruleManageBtns[1];
        GeekPanelUi.addDivider(layoutGroup, palette);
        mClearRulesButton = GeekPanelUi.addActionRow(
                layoutGroup,
                palette,
                "清空隐藏规则",
                "清空",
                v -> triggerClearRules()
        );
        content.addView(layoutGroup);

        // Section: 调试
        content.addView(GeekPanelUi.createSectionTitle(this, palette, "调试"));
        LinearLayout debugGroup = GeekPanelUi.createGroupContainer(this, palette);
        mVerboseLogSwitch = GeekPanelUi.addSwitchRow(
                debugGroup,
                palette,
                "输出拦截日志",
                prefs.getBoolean(ConfigKeys.KEY_VERBOSE_LOG, ConfigKeys.DEFAULT_VERBOSE_LOG),
                (btn, isChecked) -> savePref(ConfigKeys.KEY_VERBOSE_LOG, isChecked)
        );
        GeekPanelUi.addDivider(debugGroup, palette);
        TextView[] logManageBtns = GeekPanelUi.addDualActionRow(
                debugGroup,
                palette,
                "拦截日志管理",
                "清空",
                v -> triggerClearLogs(),
                "导出",
                v -> triggerExportLogs()
        );
        mClearLogsButton = logManageBtns[0];
        mExportLogsButton = logManageBtns[1];
        content.addView(debugGroup);

        // Section: 关于
        content.addView(GeekPanelUi.createSectionTitle(this, palette, "关于"));
        LinearLayout aboutGroup = GeekPanelUi.createGroupContainer(this, palette);
        mRepoLinkValueView = GeekPanelUi.addLinkRow(
                aboutGroup,
                palette,
                "项目仓库",
                ConfigKeys.REPO_DISPLAY,
                v -> openRepository()
        );
        content.addView(aboutGroup);

        scroll.addView(content);
        root.addView(scroll);
        setContentView(root);
        try {
            getWindow().setBackgroundDrawable(new ColorDrawable(palette.background));
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                int lightFlags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(palette.isDark ? 0 : lightFlags, lightFlags);
            }
        } catch (Throwable t) {
            Log.w("KuGouSE", "Window bar appearance setup skipped", t);
        }
        root.requestApplyInsets();
    }

    @NonNull
    private SharedPreferences activePrefs() {
        SharedPreferences remote = XposedBridgeState.getRemotePrefs();
        if (remote != null) {
            return remote;
        }
        return getSharedPreferences(ConfigKeys.PREFS_GROUP, MODE_PRIVATE);
    }

    @NonNull
    private String ensureBridgeToken() {
        SharedPreferences local = getSharedPreferences(ConfigKeys.PREFS_GROUP, MODE_PRIVATE);
        SharedPreferences remote = XposedBridgeState.getRemotePrefs();
        String token = remote != null ? remote.getString(ConfigKeys.KEY_BRIDGE_TOKEN, "") : "";
        if (token == null || token.isEmpty()) {
            token = local.getString(ConfigKeys.KEY_BRIDGE_TOKEN, "");
        }
        if (token == null || token.isEmpty()) {
            token = UUID.randomUUID().toString();
            local.edit().putString(ConfigKeys.KEY_BRIDGE_TOKEN, token).apply();
        }
        if (remote != null && !token.equals(remote.getString(ConfigKeys.KEY_BRIDGE_TOKEN, ""))) {
            remote.edit().putString(ConfigKeys.KEY_BRIDGE_TOKEN, token).apply();
        }
        return token;
    }

    private void savePref(@NonNull String key, boolean value) {
        if (mSyncingUi) {
            return;
        }
        getSharedPreferences(ConfigKeys.PREFS_GROUP, MODE_PRIVATE)
                .edit()
                .putBoolean(key, value)
                .apply();
        SharedPreferences remote = XposedBridgeState.getRemotePrefs();
        if (remote != null) {
            remote.edit().putBoolean(key, value).apply();
        }
    }

    private void syncStateFromBridge() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        MonetPalette palette = MonetPalette.resolve(this);
        boolean activated = XposedBridgeState.isActivated();
        if (mModuleStatusView != null) {
            mModuleStatusView.setText(activated ? "已激活" : "未激活");
            mModuleStatusView.setTextColor(activated ? palette.statusOk : palette.statusMuted);
        }
        if (mFrameworkView != null) {
            mFrameworkView.setText(XposedBridgeState.getFrameworkSummary());
            mFrameworkView.setTextColor(activated ? palette.statusOk : palette.statusMuted);
        }

        String token = ensureBridgeToken();
        SharedPreferences remote = XposedBridgeState.getRemotePrefs();
        if (remote != null) {
            SharedPreferences local = getSharedPreferences(ConfigKeys.PREFS_GROUP, MODE_PRIVATE);
            if (!remote.contains(ConfigKeys.KEY_BLOCK_COLD_SPLASH)) {
                remote.edit()
                        .putBoolean(ConfigKeys.KEY_BLOCK_COLD_SPLASH, local.getBoolean(ConfigKeys.KEY_BLOCK_COLD_SPLASH, ConfigKeys.DEFAULT_BLOCK_COLD_SPLASH))
                        .putBoolean(ConfigKeys.KEY_BLOCK_HOT_SPLASH, local.getBoolean(ConfigKeys.KEY_BLOCK_HOT_SPLASH, ConfigKeys.DEFAULT_BLOCK_HOT_SPLASH))
                        .putBoolean(ConfigKeys.KEY_BLOCK_SPLASH_PRELOAD, local.getBoolean(ConfigKeys.KEY_BLOCK_SPLASH_PRELOAD, ConfigKeys.DEFAULT_BLOCK_SPLASH_PRELOAD))
                        .putBoolean(ConfigKeys.KEY_BLOCK_SPLASH_FALLBACK, local.getBoolean(ConfigKeys.KEY_BLOCK_SPLASH_FALLBACK, ConfigKeys.DEFAULT_BLOCK_SPLASH_FALLBACK))
                        .putBoolean(ConfigKeys.KEY_LAYOUT_INSPECTOR_ENABLED, local.getBoolean(ConfigKeys.KEY_LAYOUT_INSPECTOR_ENABLED, ConfigKeys.DEFAULT_LAYOUT_INSPECTOR_ENABLED))
                        .putBoolean(ConfigKeys.KEY_WIDGET_HIDER_ENABLED, local.getBoolean(ConfigKeys.KEY_WIDGET_HIDER_ENABLED, ConfigKeys.DEFAULT_WIDGET_HIDER_ENABLED))
                        .putLong(ConfigKeys.KEY_CLEAR_RULES_EPOCH, local.getLong(ConfigKeys.KEY_CLEAR_RULES_EPOCH, ConfigKeys.DEFAULT_CLEAR_RULES_EPOCH))
                        .putLong(ConfigKeys.KEY_IMPORT_RULES_EPOCH, local.getLong(ConfigKeys.KEY_IMPORT_RULES_EPOCH, ConfigKeys.DEFAULT_IMPORT_RULES_EPOCH))
                        .putLong(ConfigKeys.KEY_CLEAR_LOGS_EPOCH, local.getLong(ConfigKeys.KEY_CLEAR_LOGS_EPOCH, ConfigKeys.DEFAULT_CLEAR_LOGS_EPOCH))
                        .putString(ConfigKeys.KEY_BRIDGE_TOKEN, token)
                        .putBoolean(ConfigKeys.KEY_VERBOSE_LOG, local.getBoolean(ConfigKeys.KEY_VERBOSE_LOG, ConfigKeys.DEFAULT_VERBOSE_LOG))
                        .apply();
            }
            mSyncingUi = true;
            try {
                if (mColdSplashSwitch != null) {
                    mColdSplashSwitch.setChecked(remote.getBoolean(ConfigKeys.KEY_BLOCK_COLD_SPLASH, ConfigKeys.DEFAULT_BLOCK_COLD_SPLASH));
                }
                if (mHotSplashSwitch != null) {
                    mHotSplashSwitch.setChecked(remote.getBoolean(ConfigKeys.KEY_BLOCK_HOT_SPLASH, ConfigKeys.DEFAULT_BLOCK_HOT_SPLASH));
                }
                if (mPreloadSwitch != null) {
                    mPreloadSwitch.setChecked(remote.getBoolean(ConfigKeys.KEY_BLOCK_SPLASH_PRELOAD, ConfigKeys.DEFAULT_BLOCK_SPLASH_PRELOAD));
                }
                if (mFallbackSwitch != null) {
                    mFallbackSwitch.setChecked(remote.getBoolean(ConfigKeys.KEY_BLOCK_SPLASH_FALLBACK, ConfigKeys.DEFAULT_BLOCK_SPLASH_FALLBACK));
                }
                if (mLayoutInspectorSwitch != null) {
                    mLayoutInspectorSwitch.setChecked(remote.getBoolean(ConfigKeys.KEY_LAYOUT_INSPECTOR_ENABLED, ConfigKeys.DEFAULT_LAYOUT_INSPECTOR_ENABLED));
                }
                if (mWidgetHiderSwitch != null) {
                    mWidgetHiderSwitch.setChecked(remote.getBoolean(ConfigKeys.KEY_WIDGET_HIDER_ENABLED, ConfigKeys.DEFAULT_WIDGET_HIDER_ENABLED));
                }
                if (mVerboseLogSwitch != null) {
                    mVerboseLogSwitch.setChecked(remote.getBoolean(ConfigKeys.KEY_VERBOSE_LOG, ConfigKeys.DEFAULT_VERBOSE_LOG));
                }
            } finally {
                mSyncingUi = false;
            }
        }
    }

    private void triggerClearRules() {
        GeekPanelUi.showConfirmDialog(
                this,
                MonetPalette.resolve(this),
                "确认清空隐藏规则？",
                "确认",
                this::performClearRules
        );
    }

    private void performClearRules() {
        long next = bumpEpoch(ConfigKeys.KEY_CLEAR_RULES_EPOCH, ConfigKeys.DEFAULT_CLEAR_RULES_EPOCH);
        writeCacheFile(CACHE_RULES_FILE, "");
        queryHostBridge(ConfigKeys.OP_CLEAR_RULES, null, next, (ok, data) -> {
            if (!isFinishing() && !isDestroyed()) {
                flashButtonLabel(mClearRulesButton, "已清空", "清空");
            }
        });
    }

    private void triggerClearLogs() {
        GeekPanelUi.showConfirmDialog(
                this,
                MonetPalette.resolve(this),
                "确认清空拦截日志？",
                "确认",
                this::performClearLogs
        );
    }

    private void performClearLogs() {
        long next = bumpEpoch(ConfigKeys.KEY_CLEAR_LOGS_EPOCH, ConfigKeys.DEFAULT_CLEAR_LOGS_EPOCH);
        writeCacheFile(CACHE_LOGS_FILE, "");
        queryHostBridge(ConfigKeys.OP_CLEAR_LOGS, null, next, (ok, data) -> {
            if (!isFinishing() && !isDestroyed()) {
                flashButtonLabel(mClearLogsButton, "已清空", "清空");
            }
        });
    }

    private void launchImportRulesPicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "*/*"});
            startActivityForResult(intent, REQ_IMPORT_RULES);
        } catch (Throwable t) {
            Log.w("KuGouSE", "Failed to launch import picker", t);
            flashButtonLabel(mImportRulesButton, "失败", "导入");
        }
    }

    private void handleImportRulesUri(@NonNull Uri uri) {
        String raw = readUriText(uri);
        List<ViewRule> imported = HiddenRuleStore.parseRulesJson(raw);
        if (imported == null) {
            flashButtonLabel(mImportRulesButton, "格式无效", "导入");
            return;
        }
        String normalized = HiddenRuleStore.serializeRules(imported, false);
        mergeRulesIntoCache(imported);

        long next = bumpEpoch(ConfigKeys.KEY_IMPORT_RULES_EPOCH, ConfigKeys.DEFAULT_IMPORT_RULES_EPOCH);
        XposedBridgeState.writeRemoteFile(ConfigKeys.REMOTE_FILE_IMPORTED_RULES, normalized);

        queryHostBridge(ConfigKeys.OP_IMPORT_RULES, normalized, next, (ok, data) -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (ok && data != null) {
                String updatedJson = data.getString(ConfigKeys.RESULT_RULES_JSON, "");
                if (!updatedJson.isEmpty()) {
                    writeCacheFile(CACHE_RULES_FILE, updatedJson);
                }
                int count = data.getInt(ConfigKeys.RESULT_IMPORTED_COUNT, imported.size());
                flashButtonLabel(mImportRulesButton, count > 0 ? "已导 " + count : "已同步", "导入");
            } else {
                flashButtonLabel(mImportRulesButton, "已导入", "导入");
            }
        });
    }

    private void triggerExportRules() {
        if (mExportRulesButton != null) {
            mExportRulesButton.setEnabled(false);
        }
        queryHostBridge(ConfigKeys.OP_PULL_SNAPSHOT, null, 0L, (ok, data) -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (mExportRulesButton != null) {
                mExportRulesButton.setEnabled(true);
            }
            String json = "";
            if (ok && data != null) {
                json = data.getString(ConfigKeys.RESULT_RULES_JSON, "");
                if (!json.isEmpty()) {
                    writeCacheFile(CACHE_RULES_FILE, json);
                }
                String logText = data.getString(ConfigKeys.RESULT_LOG_TEXT, "");
                if (!logText.isEmpty()) {
                    writeCacheFile(CACHE_LOGS_FILE, logText);
                }
            } else {
                json = readCacheFile(CACHE_RULES_FILE);
            }
            List<ViewRule> rules = HiddenRuleStore.parseRulesJson(json);
            if (rules == null || rules.isEmpty()) {
                flashButtonLabel(mExportRulesButton, "无规则", "导出");
                return;
            }
            mPendingExportRulesJson = HiddenRuleStore.serializeRules(rules, true);
            try {
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("application/json");
                intent.putExtra(Intent.EXTRA_TITLE, "kg_se_hidden_rules.json");
                startActivityForResult(intent, REQ_EXPORT_RULES);
            } catch (Throwable t) {
                mPendingExportRulesJson = null;
                flashButtonLabel(mExportRulesButton, "失败", "导出");
            }
        });
    }

    private void triggerExportLogs() {
        if (mExportLogsButton != null) {
            mExportLogsButton.setEnabled(false);
        }
        queryHostBridge(ConfigKeys.OP_PULL_SNAPSHOT, null, 0L, (ok, data) -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (mExportLogsButton != null) {
                mExportLogsButton.setEnabled(true);
            }
            String logText = "";
            if (ok && data != null) {
                logText = data.getString(ConfigKeys.RESULT_LOG_TEXT, "");
                if (!logText.isEmpty()) {
                    writeCacheFile(CACHE_LOGS_FILE, logText);
                }
                String rulesJson = data.getString(ConfigKeys.RESULT_RULES_JSON, "");
                if (!rulesJson.isEmpty()) {
                    writeCacheFile(CACHE_RULES_FILE, rulesJson);
                }
            } else {
                logText = readCacheFile(CACHE_LOGS_FILE);
            }
            if (logText.trim().isEmpty()) {
                flashButtonLabel(mExportLogsButton, "无日志", "导出");
                return;
            }
            mPendingExportLogText = logText;
            try {
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("text/plain");
                intent.putExtra(Intent.EXTRA_TITLE, "kg_se_intercept.log");
                startActivityForResult(intent, REQ_EXPORT_LOGS);
            } catch (Throwable t) {
                mPendingExportLogText = null;
                flashButtonLabel(mExportLogsButton, "失败", "导出");
            }
        });
    }

    private void pullHostSnapshotQuietly() {
        queryHostBridge(ConfigKeys.OP_PULL_SNAPSHOT, null, 0L, (ok, data) -> {
            if (!ok || data == null || isFinishing() || isDestroyed()) {
                return;
            }
            String rulesJson = data.getString(ConfigKeys.RESULT_RULES_JSON, "");
            if (!rulesJson.isEmpty()) {
                writeCacheFile(CACHE_RULES_FILE, rulesJson);
            }
            String logText = data.getString(ConfigKeys.RESULT_LOG_TEXT, "");
            if (!logText.isEmpty()) {
                writeCacheFile(CACHE_LOGS_FILE, logText);
            }
        });
    }

    private void queryHostBridge(
            @NonNull String op,
            @Nullable String payload,
            long epoch,
            @NonNull BridgeCallback callback
    ) {
        String token = ensureBridgeToken();
        final boolean[] completed = {false};
        Runnable timeoutTask = () -> {
            if (!completed[0]) {
                completed[0] = true;
                callback.onComplete(false, null);
            }
        };
        mMainHandler.postDelayed(timeoutTask, 1200L);

        ResultReceiver rr = new ResultReceiver(mMainHandler) {
            @Override
            protected void onReceiveResult(int resultCode, Bundle resultData) {
                if (completed[0]) {
                    return;
                }
                completed[0] = true;
                mMainHandler.removeCallbacks(timeoutTask);
                callback.onComplete(resultCode > 0, resultData);
            }
        };

        try {
            Intent intent = new Intent(ConfigKeys.ACTION_HOST_BRIDGE);
            intent.setPackage(ConfigKeys.TARGET_PACKAGE);
            intent.putExtra(ConfigKeys.EXTRA_BRIDGE_TOKEN, token);
            intent.putExtra(ConfigKeys.EXTRA_BRIDGE_OP, op);
            if (payload != null) {
                intent.putExtra(ConfigKeys.EXTRA_BRIDGE_PAYLOAD, payload);
            }
            if (epoch > 0L) {
                intent.putExtra(ConfigKeys.EXTRA_BRIDGE_EPOCH, epoch);
            }
            intent.putExtra(ConfigKeys.EXTRA_BRIDGE_RECEIVER, rr);
            sendBroadcast(intent);
        } catch (Throwable t) {
            if (!completed[0]) {
                completed[0] = true;
                mMainHandler.removeCallbacks(timeoutTask);
                callback.onComplete(false, null);
            }
        }
    }

    private long bumpEpoch(@NonNull String key, long defaultVal) {
        SharedPreferences local = getSharedPreferences(ConfigKeys.PREFS_GROUP, MODE_PRIVATE);
        SharedPreferences remote = XposedBridgeState.getRemotePrefs();
        long current = remote != null
                ? remote.getLong(key, defaultVal)
                : local.getLong(key, defaultVal);
        long next = current + 1L;
        local.edit().putLong(key, next).apply();
        if (remote != null) {
            remote.edit().putLong(key, next).apply();
        }
        return next;
    }

    private void mergeRulesIntoCache(@NonNull List<ViewRule> imported) {
        List<ViewRule> existing = HiddenRuleStore.parseRulesJson(readCacheFile(CACHE_RULES_FILE));
        List<ViewRule> merged = existing != null ? new ArrayList<>(existing) : new ArrayList<>();
        for (ViewRule candidate : imported) {
            boolean duplicate = false;
            for (ViewRule rule : merged) {
                if (rule.sameTarget(candidate)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                merged.add(candidate);
            }
        }
        writeCacheFile(CACHE_RULES_FILE, HiddenRuleStore.serializeRules(merged, true));
    }

    @NonNull
    private String readCacheFile(@NonNull String fileName) {
        File file = new File(getFilesDir(), fileName);
        if (!file.exists()) {
            return "";
        }
        try (FileInputStream fis = new FileInputStream(file)) {
            return new String(fis.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private void writeCacheFile(@NonNull String fileName, @NonNull String content) {
        File file = new File(getFilesDir(), fileName);
        if (content.isEmpty()) {
            if (file.exists()) {
                file.delete();
            }
            return;
        }
        try (FileOutputStream fos = new FileOutputStream(file, false)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.flush();
        } catch (Throwable ignored) {
        }
    }

    @Nullable
    private String readUriText(@NonNull Uri uri) {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            if (is == null) {
                return null;
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) >= 0) {
                baos.write(buf, 0, n);
            }
            return baos.toString(StandardCharsets.UTF_8);
        } catch (Throwable t) {
            Log.w("KuGouSE", "Failed to read URI", t);
            return null;
        }
    }

    private boolean writeUriText(@NonNull Uri uri, @NonNull String content) {
        try (OutputStream os = getContentResolver().openOutputStream(uri, "wt")) {
            if (os == null) {
                return false;
            }
            os.write(content.getBytes(StandardCharsets.UTF_8));
            os.flush();
            return true;
        } catch (Throwable t) {
            Log.w("KuGouSE", "Failed to write URI", t);
            return false;
        }
    }

    private void flashButtonLabel(
            @Nullable TextView button,
            @NonNull String tempText,
            @NonNull String resetText
    ) {
        if (button == null || isFinishing() || isDestroyed()) {
            return;
        }
        button.setText(tempText);
        button.postDelayed(() -> {
            if (!isFinishing() && !isDestroyed()) {
                button.setText(resetText);
            }
        }, 1500L);
    }

    private void openRepository() {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(ConfigKeys.REPO_URL));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Throwable ignored) {
            try {
                ClipboardManager cm = getSystemService(ClipboardManager.class);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("repo", ConfigKeys.REPO_URL));
                }
                flashButtonLabel(mRepoLinkValueView, "已复制", ConfigKeys.REPO_DISPLAY);
            } catch (Throwable ignoredAgain) {
            }
        }
    }
}
