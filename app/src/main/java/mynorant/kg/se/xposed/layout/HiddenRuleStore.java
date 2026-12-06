package mynorant.kg.se.xposed.layout;

import android.content.Context;
import android.util.Log;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Atomic JSON store for persisted widget-hiding rules inside the host app's private storage,
 * plus weak tracking of currently hidden Views and their original visibilities.
 */
public final class HiddenRuleStore {

    public interface ViewAction {
        void accept(@NonNull View view, int originalVisibility);
    }

    private static final String TAG = "KgSeRuleStore";
    private static final String FILE_NAME = "kg_se_hidden_rules.json";

    private final List<ViewRule> mRules = new ArrayList<>();
    private final Set<String> mTargetedResNames = new HashSet<>();
    private final Map<View, Integer> mHiddenOriginalVisibility =
            Collections.synchronizedMap(new WeakHashMap<>());

    private volatile boolean mHasNoIdRules = false;
    private volatile boolean mInitialized = false;
    private volatile long mLastClearedEpoch = 0L;
    private volatile long mLastImportedEpoch = 0L;
    private File mStoreFile;

    public synchronized void init(@NonNull Context context) {
        if (mInitialized && mStoreFile != null) {
            return;
        }
        mStoreFile = new File(context.getFilesDir(), FILE_NAME);
        loadFromDisk();
        mInitialized = true;
    }

    public synchronized boolean isEmpty() {
        return mRules.isEmpty();
    }

    @NonNull
    public synchronized List<ViewRule> getRules() {
        return new ArrayList<>(mRules);
    }

    public synchronized long getLastClearedEpoch() {
        return mLastClearedEpoch;
    }

    public synchronized long getLastImportedEpoch() {
        return mLastImportedEpoch;
    }

    @Nullable
    public static List<ViewRule> parseRulesJson(@Nullable String json) {
        if (json == null || json.trim().isEmpty()) {
            return null;
        }
        try {
            Object parsed = new JSONTokener(json).nextValue();
            JSONArray arr = null;
            if (parsed instanceof JSONObject root) {
                arr = root.optJSONArray("rules");
            } else if (parsed instanceof JSONArray rawArr) {
                arr = rawArr;
            }
            if (arr == null) {
                return null;
            }
            List<ViewRule> result = new ArrayList<>(arr.length());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item != null) {
                    ViewRule rule = ViewRule.fromJson(item);
                    if (rule != null) {
                        result.add(rule);
                    }
                }
            }
            return result;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to parse rules JSON", t);
            return null;
        }
    }

    @NonNull
    public static String serializeRules(@NonNull List<ViewRule> rules, boolean pretty) {
        try {
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("exportedAt", System.currentTimeMillis());
            JSONArray arr = new JSONArray();
            for (ViewRule rule : rules) {
                arr.put(rule.toJson());
            }
            root.put("rules", arr);
            return pretty ? root.toString(2) : root.toString();
        } catch (Throwable t) {
            Log.w(TAG, "Failed to serialize rules", t);
            return "{\"version\":1,\"rules\":[]}";
        }
    }

    @NonNull
    public synchronized String exportJson(boolean pretty) {
        return serializeRules(mRules, pretty);
    }

    public synchronized int importFromJson(@Nullable String json, long importEpoch) {
        if (importEpoch > 0L && importEpoch <= mLastImportedEpoch) {
            return 0;
        }
        List<ViewRule> candidates = parseRulesJson(json);
        if (candidates == null) {
            return -1;
        }
        int added = 0;
        for (ViewRule candidate : candidates) {
            boolean duplicate = false;
            for (ViewRule existing : mRules) {
                if (existing.sameTarget(candidate)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                mRules.add(candidate);
                added++;
            }
        }
        if (importEpoch > mLastImportedEpoch) {
            mLastImportedEpoch = importEpoch;
        }
        if (added > 0 || importEpoch > 0L) {
            rebuildIndex();
            saveToDisk();
        }
        return added;
    }

    public synchronized void addRule(@NonNull ViewRule rule) {
        for (ViewRule existing : mRules) {
            if (existing.sameTarget(rule)) {
                return;
            }
        }
        mRules.add(rule);
        rebuildIndex();
        saveToDisk();
    }

    public synchronized boolean removeRule(@NonNull String ruleId) {
        boolean removed = false;
        Iterator<ViewRule> it = mRules.iterator();
        while (it.hasNext()) {
            if (ruleId.equals(it.next().id)) {
                it.remove();
                removed = true;
            }
        }
        if (removed) {
            rebuildIndex();
            saveToDisk();
        }
        return removed;
    }

    public synchronized void clearAll(long newEpoch) {
        if (newEpoch > mLastClearedEpoch) {
            mLastClearedEpoch = newEpoch;
        }
        mRules.clear();
        rebuildIndex();
        saveToDisk();
    }

    public synchronized void syncClearedEpoch(long remoteEpoch, @Nullable Runnable onCleared) {
        if (remoteEpoch > mLastClearedEpoch) {
            mLastClearedEpoch = remoteEpoch;
            mRules.clear();
            rebuildIndex();
            saveToDisk();
            if (onCleared != null) {
                onCleared.run();
            }
        }
    }

    /**
     * Ultra-fast pre-filter for View.setVisibility hot path.
     */
    public boolean quickCandidateCheck(@NonNull View view) {
        if (!mInitialized) {
            return false;
        }
        if (mHiddenOriginalVisibility.containsKey(view)) {
            return true;
        }
        if (mRules.isEmpty()) {
            return false;
        }
        if (mHasNoIdRules) {
            return true;
        }
        String resName = ViewRule.resolveResEntryName(view);
        return !resName.isEmpty() && mTargetedResNames.contains(resName);
    }

    @Nullable
    public synchronized ViewRule findMatchingRule(@NonNull View view, @NonNull String activityName) {
        if (mRules.isEmpty()) {
            return null;
        }
        String resName = ViewRule.resolveResEntryName(view);
        if (!mHasNoIdRules && (resName.isEmpty() || !mTargetedResNames.contains(resName))) {
            return null;
        }
        for (ViewRule rule : mRules) {
            if (rule.matches(view, activityName)) {
                return rule;
            }
        }
        return null;
    }

    public void markHidden(@NonNull View view, int originalVisibility) {
        if (!mHiddenOriginalVisibility.containsKey(view)) {
            mHiddenOriginalVisibility.put(view, originalVisibility);
        }
    }

    public boolean isHiddenView(@NonNull View view) {
        return mHiddenOriginalVisibility.containsKey(view);
    }

    public void updateOriginalVisibility(@NonNull View view, int newVisibility) {
        if (mHiddenOriginalVisibility.containsKey(view)) {
            mHiddenOriginalVisibility.put(view, newVisibility);
        }
    }

    public int unmarkAndGetOriginalVisibility(@NonNull View view) {
        Integer orig = mHiddenOriginalVisibility.remove(view);
        return orig != null ? orig : View.VISIBLE;
    }

    public void restoreAllCurrentlyHidden(@NonNull ViewAction action) {
        List<Map.Entry<View, Integer>> snapshot;
        synchronized (mHiddenOriginalVisibility) {
            snapshot = new ArrayList<>(mHiddenOriginalVisibility.entrySet());
            mHiddenOriginalVisibility.clear();
        }
        for (Map.Entry<View, Integer> entry : snapshot) {
            View v = entry.getKey();
            if (v != null) {
                int vis = entry.getValue() != null ? entry.getValue() : View.VISIBLE;
                action.accept(v, vis);
            }
        }
    }

    public void restoreMatchingRemovedRule(@NonNull ViewRule removedRule, @NonNull ViewAction action) {
        List<Map.Entry<View, Integer>> snapshot;
        synchronized (mHiddenOriginalVisibility) {
            snapshot = new ArrayList<>(mHiddenOriginalVisibility.entrySet());
        }
        for (Map.Entry<View, Integer> entry : snapshot) {
            View v = entry.getKey();
            if (v == null) {
                continue;
            }
            if (removedRule.matches(v, removedRule.activityName)) {
                mHiddenOriginalVisibility.remove(v);
                int vis = entry.getValue() != null ? entry.getValue() : View.VISIBLE;
                action.accept(v, vis);
            }
        }
    }

    private void rebuildIndex() {
        mTargetedResNames.clear();
        boolean hasNoId = false;
        for (ViewRule rule : mRules) {
            if (rule.resEntryName.isEmpty()) {
                hasNoId = true;
            } else {
                mTargetedResNames.add(rule.resEntryName);
            }
        }
        mHasNoIdRules = hasNoId;
    }

    private void loadFromDisk() {
        if (mStoreFile == null || !mStoreFile.exists()) {
            return;
        }
        try (FileInputStream fis = new FileInputStream(mStoreFile)) {
            byte[] bytes = fis.readAllBytes();
            String json = new String(bytes, StandardCharsets.UTF_8);
            JSONObject root = new JSONObject(json);
            mLastClearedEpoch = root.optLong("clearedEpoch", 0L);
            mLastImportedEpoch = root.optLong("importedEpoch", 0L);
            JSONArray arr = root.optJSONArray("rules");
            mRules.clear();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item != null) {
                        ViewRule rule = ViewRule.fromJson(item);
                        if (rule != null) {
                            mRules.add(rule);
                        }
                    }
                }
            }
            rebuildIndex();
        } catch (Throwable t) {
            Log.w(TAG, "Failed to read rule store", t);
        }
    }

    private void saveToDisk() {
        if (mStoreFile == null) {
            return;
        }
        File parent = mStoreFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tmpFile = new File(mStoreFile.getAbsolutePath() + ".tmp");
        try {
            JSONObject root = new JSONObject();
            root.put("clearedEpoch", mLastClearedEpoch);
            root.put("importedEpoch", mLastImportedEpoch);
            JSONArray arr = new JSONArray();
            for (ViewRule rule : mRules) {
                arr.put(rule.toJson());
            }
            root.put("rules", arr);
            byte[] data = root.toString().getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream fos = new FileOutputStream(tmpFile)) {
                fos.write(data);
                fos.getFD().sync();
            }
            if (!tmpFile.renameTo(mStoreFile)) {
                if (mStoreFile.exists()) {
                    mStoreFile.delete();
                }
                tmpFile.renameTo(mStoreFile);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to save rule store", t);
            if (tmpFile.exists()) {
                tmpFile.delete();
            }
        }
    }
}
