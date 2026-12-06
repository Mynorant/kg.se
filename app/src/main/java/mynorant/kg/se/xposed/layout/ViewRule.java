package mynorant.kg.se.xposed.layout;

import android.content.res.Resources;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resilient view fingerprint persisted across app restarts and minor updates without numeric R.id assumptions.
 */
public final class ViewRule {

    private static final ConcurrentHashMap<Integer, String> RES_NAME_CACHE = new ConcurrentHashMap<>();
    private static final int MAX_ID_PATH_DEPTH = 4;
    private static final int MAX_STRUCTURAL_DEPTH = 4;
    private static final int MAX_TEXT_ANCHOR_LEN = 20;

    @NonNull
    public final String id;
    @NonNull
    public final String activityName;
    @NonNull
    public final String resEntryName;
    @NonNull
    public final String className;
    @NonNull
    public final String idPath;
    @NonNull
    public final String structuralPath;
    @NonNull
    public final String textAnchor;
    @NonNull
    public final String displayLabel;
    public final long createdAt;

    public ViewRule(
            @NonNull String id,
            @NonNull String activityName,
            @NonNull String resEntryName,
            @NonNull String className,
            @NonNull String idPath,
            @NonNull String structuralPath,
            @NonNull String textAnchor,
            @NonNull String displayLabel,
            long createdAt
    ) {
        this.id = id;
        this.activityName = activityName;
        this.resEntryName = resEntryName;
        this.className = className;
        this.idPath = idPath;
        this.structuralPath = structuralPath;
        this.textAnchor = textAnchor;
        this.displayLabel = displayLabel;
        this.createdAt = createdAt;
    }

    @NonNull
    public static String resolveResEntryName(@NonNull View view) {
        int id = view.getId();
        if (id == View.NO_ID || id == 0) {
            return "";
        }
        String cached = RES_NAME_CACHE.get(id);
        if (cached != null) {
            return cached;
        }
        String resolved = "";
        try {
            Resources res = view.getResources();
            if (res != null) {
                String name = res.getResourceEntryName(id);
                if (name != null) {
                    resolved = name;
                }
            }
        } catch (Throwable ignored) {
            resolved = "";
        }
        if (RES_NAME_CACHE.size() > 4096) {
            RES_NAME_CACHE.clear();
        }
        RES_NAME_CACHE.put(id, resolved);
        return resolved;
    }

    @NonNull
    public static ViewRule captureFrom(
            @NonNull View view,
            @NonNull String activityName,
            @NonNull String displayLabel
    ) {
        String resEntryName = resolveResEntryName(view);
        String className = view.getClass().getName();
        String idPath = buildIdPath(view);
        String structuralPath = buildStructuralPath(view);
        String textAnchor = extractTextAnchor(view);
        String safeLabel = TextUtils.isEmpty(displayLabel)
                ? (!resEntryName.isEmpty() ? "#" + resEntryName : view.getClass().getSimpleName())
                : displayLabel;
        return new ViewRule(
                UUID.randomUUID().toString(),
                activityName,
                resEntryName,
                className,
                idPath,
                structuralPath,
                textAnchor,
                safeLabel,
                System.currentTimeMillis()
        );
    }

    public boolean matches(@NonNull View view, @NonNull String currentActivityName) {
        if (!activityName.isEmpty() && !activityName.equals(currentActivityName)) {
            return false;
        }
        String targetRes = resolveResEntryName(view);
        if (!resEntryName.isEmpty()) {
            if (!resEntryName.equals(targetRes)) {
                return false;
            }
            if (!idPath.isEmpty() && !idPath.equals(buildIdPath(view))) {
                return false;
            }
            if (!textAnchor.isEmpty()) {
                return matchesTextAnchor(view, textAnchor);
            }
            if (idPath.isEmpty() && !structuralPath.isEmpty()) {
                return structuralPath.equals(buildStructuralPath(view));
            }
            return true;
        }
        // No resource ID: require class + idPath + structuralPath + (textAnchor if recorded)
        if (!className.equals(view.getClass().getName())) {
            return false;
        }
        if (!idPath.equals(buildIdPath(view))) {
            return false;
        }
        if (!structuralPath.equals(buildStructuralPath(view))) {
            return false;
        }
        if (!textAnchor.isEmpty()) {
            return matchesTextAnchor(view, textAnchor);
        }
        return true;
    }

    public boolean sameTarget(@NonNull ViewRule other) {
        return activityName.equals(other.activityName)
                && resEntryName.equals(other.resEntryName)
                && className.equals(other.className)
                && idPath.equals(other.idPath)
                && structuralPath.equals(other.structuralPath)
                && textAnchor.equals(other.textAnchor);
    }

    @NonNull
    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("id", id);
        obj.put("activityName", activityName);
        obj.put("resEntryName", resEntryName);
        obj.put("className", className);
        obj.put("idPath", idPath);
        obj.put("structuralPath", structuralPath);
        obj.put("textAnchor", textAnchor);
        obj.put("displayLabel", displayLabel);
        obj.put("createdAt", createdAt);
        return obj;
    }

    @Nullable
    public static ViewRule fromJson(@NonNull JSONObject obj) {
        String resEntryName = obj.optString("resEntryName", "");
        String className = obj.optString("className", "");
        String structuralPath = obj.optString("structuralPath", "");
        if (resEntryName.isEmpty() && className.isEmpty() && structuralPath.isEmpty()) {
            return null;
        }
        String id = obj.optString("id", "");
        if (id.isEmpty()) {
            id = UUID.randomUUID().toString();
        }
        return new ViewRule(
                id,
                obj.optString("activityName", ""),
                resEntryName,
                className,
                obj.optString("idPath", ""),
                structuralPath,
                obj.optString("textAnchor", ""),
                obj.optString("displayLabel", ""),
                obj.optLong("createdAt", 0L)
        );
    }

    @NonNull
    static String buildIdPath(@NonNull View view) {
        List<String> names = new ArrayList<>(MAX_ID_PATH_DEPTH);
        ViewParent parent = view.getParent();
        while (parent instanceof View pView && names.size() < MAX_ID_PATH_DEPTH) {
            if (pView.getId() == android.R.id.content) {
                break;
            }
            String entry = resolveResEntryName(pView);
            if (!entry.isEmpty()) {
                names.add(0, entry);
            }
            parent = pView.getParent();
        }
        return TextUtils.join("/", names);
    }

    @NonNull
    static String buildStructuralPath(@NonNull View view) {
        List<String> steps = new ArrayList<>(MAX_STRUCTURAL_DEPTH);
        View current = view;
        for (int i = 0; i < MAX_STRUCTURAL_DEPTH; i++) {
            ViewParent parent = current.getParent();
            if (!(parent instanceof ViewGroup vg)) {
                break;
            }
            int sameTypeIdx = 0;
            String simpleName = current.getClass().getSimpleName();
            if (simpleName.isEmpty()) {
                simpleName = "View";
            }
            String fullName = current.getClass().getName();
            int count = vg.getChildCount();
            for (int c = 0; c < count; c++) {
                View child = vg.getChildAt(c);
                if (child == current) {
                    break;
                }
                if (child != null && child.getClass().getName().equals(fullName)) {
                    sameTypeIdx++;
                }
            }
            steps.add(0, simpleName + "[" + sameTypeIdx + "]");
            if (vg.getId() == android.R.id.content || !resolveResEntryName(vg).isEmpty()) {
                break;
            }
            current = vg;
        }
        return TextUtils.join("/", steps);
    }

    @NonNull
    static String extractTextAnchor(@NonNull View view) {
        String direct = extractDirectText(view);
        if (!direct.isEmpty()) {
            return direct;
        }
        if (view instanceof ViewGroup vg) {
            String childText = collectChildTextSummary(vg, 0, 2);
            if (!childText.isEmpty() && childText.length() <= MAX_TEXT_ANCHOR_LEN) {
                return childText;
            }
        }
        return "";
    }

    private static boolean matchesTextAnchor(@NonNull View view, @NonNull String expected) {
        String direct = extractDirectText(view);
        if (expected.equals(direct)) {
            return true;
        }
        if (view instanceof ViewGroup vg) {
            String summary = collectChildTextSummary(vg, 0, 2);
            return expected.equals(summary);
        }
        return false;
    }

    @NonNull
    static String extractDirectText(@NonNull View view) {
        if (view instanceof TextView tv) {
            CharSequence cs = tv.getText();
            String s = sanitizeText(cs);
            if (!s.isEmpty() && s.length() <= MAX_TEXT_ANCHOR_LEN) {
                return s;
            }
        }
        CharSequence desc = view.getContentDescription();
        String d = sanitizeText(desc);
        if (!d.isEmpty() && d.length() <= MAX_TEXT_ANCHOR_LEN) {
            return d;
        }
        return "";
    }

    @NonNull
    static String collectChildTextSummary(@NonNull ViewGroup vg, int depth, int maxItems) {
        if (depth > 3) {
            return "";
        }
        List<String> parts = new ArrayList<>(maxItems);
        collectChildTextRecursive(vg, depth, maxItems, parts);
        return TextUtils.join(" · ", parts);
    }

    private static void collectChildTextRecursive(
            @NonNull ViewGroup vg,
            int depth,
            int maxItems,
            @NonNull List<String> out
    ) {
        if (depth > 3 || out.size() >= maxItems) {
            return;
        }
        int count = vg.getChildCount();
        for (int i = 0; i < count && out.size() < maxItems; i++) {
            View child = vg.getChildAt(i);
            if (child == null) {
                continue;
            }
            if (child instanceof TextView tv) {
                String text = sanitizeText(tv.getText());
                if (!text.isEmpty() && text.length() <= 24 && !out.contains(text)) {
                    out.add(text);
                }
            } else {
                String desc = sanitizeText(child.getContentDescription());
                if (!desc.isEmpty() && desc.length() <= 24 && !out.contains(desc)) {
                    out.add(desc);
                }
                if (child instanceof ViewGroup childGroup) {
                    collectChildTextRecursive(childGroup, depth + 1, maxItems, out);
                }
            }
        }
    }

    @NonNull
    static String sanitizeText(@Nullable CharSequence cs) {
        if (cs == null) {
            return "";
        }
        String s = cs.toString().replace('\n', ' ').replace('\r', ' ').trim();
        return s;
    }
}
