package mynorant.kg.se;

import android.content.SharedPreferences;

/**
 * Shared preference constants and live configuration holder across module UI and hook process.
 */
public final class ConfigKeys {
    public static final String TARGET_PACKAGE = "com.kugou.android";
    public static final String PREFS_GROUP = "kg_se_config";
    public static final String REPO_URL = "https://github.com/Mynorant/kg.se";
    public static final String REPO_DISPLAY = "github.com/Mynorant/kg.se";
    public static final String REMOTE_FILE_IMPORTED_RULES = "kg_se_imported_rules.json";

    public static final String KEY_BLOCK_COLD_SPLASH = "block_cold_splash";
    public static final String KEY_BLOCK_HOT_SPLASH = "block_hot_splash";
    public static final String KEY_BLOCK_SPLASH_PRELOAD = "block_splash_preload";
    public static final String KEY_BLOCK_SPLASH_FALLBACK = "block_splash_fallback";
    public static final String KEY_LAYOUT_INSPECTOR_ENABLED = "layout_inspector_enabled";
    public static final String KEY_WIDGET_HIDER_ENABLED = "widget_hider_enabled";
    public static final String KEY_CLEAR_RULES_EPOCH = "clear_rules_epoch";
    public static final String KEY_IMPORT_RULES_EPOCH = "import_rules_epoch";
    public static final String KEY_CLEAR_LOGS_EPOCH = "clear_logs_epoch";
    public static final String KEY_BRIDGE_TOKEN = "bridge_token";
    public static final String KEY_VERBOSE_LOG = "verbose_log";

    public static final String ACTION_HOST_BRIDGE = "mynorant.kg.se.ACTION_HOST_BRIDGE";
    public static final String EXTRA_BRIDGE_TOKEN = "token";
    public static final String EXTRA_BRIDGE_OP = "op";
    public static final String EXTRA_BRIDGE_PAYLOAD = "payload";
    public static final String EXTRA_BRIDGE_EPOCH = "epoch";
    public static final String EXTRA_BRIDGE_RECEIVER = "receiver";

    public static final String OP_PULL_SNAPSHOT = "pull_snapshot";
    public static final String OP_IMPORT_RULES = "import_rules";
    public static final String OP_CLEAR_RULES = "clear_rules";
    public static final String OP_CLEAR_LOGS = "clear_logs";

    public static final String RESULT_RULES_JSON = "rules_json";
    public static final String RESULT_RULE_COUNT = "rule_count";
    public static final String RESULT_LOG_TEXT = "log_text";
    public static final String RESULT_IMPORTED_COUNT = "imported_count";

    public static final boolean DEFAULT_BLOCK_COLD_SPLASH = true;
    public static final boolean DEFAULT_BLOCK_HOT_SPLASH = true;
    public static final boolean DEFAULT_BLOCK_SPLASH_PRELOAD = true;
    public static final boolean DEFAULT_BLOCK_SPLASH_FALLBACK = true;
    public static final boolean DEFAULT_LAYOUT_INSPECTOR_ENABLED = false;
    public static final boolean DEFAULT_WIDGET_HIDER_ENABLED = true;
    public static final long DEFAULT_CLEAR_RULES_EPOCH = 0L;
    public static final long DEFAULT_IMPORT_RULES_EPOCH = 0L;
    public static final long DEFAULT_CLEAR_LOGS_EPOCH = 0L;
    public static final boolean DEFAULT_VERBOSE_LOG = false;

    private ConfigKeys() {
    }

    /**
     * Thread-safe live configuration snapshot updated via SharedPreferences callbacks.
     */
    public static final class ModuleConfig {
        public volatile boolean blockColdSplash = DEFAULT_BLOCK_COLD_SPLASH;
        public volatile boolean blockHotSplash = DEFAULT_BLOCK_HOT_SPLASH;
        public volatile boolean blockSplashPreload = DEFAULT_BLOCK_SPLASH_PRELOAD;
        public volatile boolean blockSplashFallback = DEFAULT_BLOCK_SPLASH_FALLBACK;
        public volatile boolean layoutInspectorEnabled = DEFAULT_LAYOUT_INSPECTOR_ENABLED;
        public volatile boolean widgetHiderEnabled = DEFAULT_WIDGET_HIDER_ENABLED;
        public volatile long clearRulesEpoch = DEFAULT_CLEAR_RULES_EPOCH;
        public volatile long importRulesEpoch = DEFAULT_IMPORT_RULES_EPOCH;
        public volatile long clearLogsEpoch = DEFAULT_CLEAR_LOGS_EPOCH;
        public volatile String bridgeToken = "";
        public volatile boolean verboseLog = DEFAULT_VERBOSE_LOG;

        public void reload(SharedPreferences prefs) {
            if (prefs == null) {
                return;
            }
            blockColdSplash = prefs.getBoolean(KEY_BLOCK_COLD_SPLASH, DEFAULT_BLOCK_COLD_SPLASH);
            blockHotSplash = prefs.getBoolean(KEY_BLOCK_HOT_SPLASH, DEFAULT_BLOCK_HOT_SPLASH);
            blockSplashPreload = prefs.getBoolean(KEY_BLOCK_SPLASH_PRELOAD, DEFAULT_BLOCK_SPLASH_PRELOAD);
            blockSplashFallback = prefs.getBoolean(KEY_BLOCK_SPLASH_FALLBACK, DEFAULT_BLOCK_SPLASH_FALLBACK);
            layoutInspectorEnabled = prefs.getBoolean(KEY_LAYOUT_INSPECTOR_ENABLED, DEFAULT_LAYOUT_INSPECTOR_ENABLED);
            widgetHiderEnabled = prefs.getBoolean(KEY_WIDGET_HIDER_ENABLED, DEFAULT_WIDGET_HIDER_ENABLED);
            clearRulesEpoch = prefs.getLong(KEY_CLEAR_RULES_EPOCH, DEFAULT_CLEAR_RULES_EPOCH);
            importRulesEpoch = prefs.getLong(KEY_IMPORT_RULES_EPOCH, DEFAULT_IMPORT_RULES_EPOCH);
            clearLogsEpoch = prefs.getLong(KEY_CLEAR_LOGS_EPOCH, DEFAULT_CLEAR_LOGS_EPOCH);
            String token = prefs.getString(KEY_BRIDGE_TOKEN, "");
            bridgeToken = token != null ? token : "";
            verboseLog = prefs.getBoolean(KEY_VERBOSE_LOG, DEFAULT_VERBOSE_LOG);
        }
    }
}
