package mynorant.kg.se.xposed.layout;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.webkit.WebView;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Snapshot node of KuGou's live View hierarchy with prioritized visual labels, safe thumbnails,
 * and reverse-Z screen-clipped hit-testing.
 */
public final class ViewNode {

    private static final int MAX_SCAN_DEPTH = 48;
    private static final int MAX_NODES = 1200;

    @NonNull
    public final WeakReference<View> viewRef;
    @Nullable
    public ViewNode parent;
    @NonNull
    public final List<ViewNode> children = new ArrayList<>();

    public int depth;
    @NonNull
    public final String primaryLabel;
    @NonNull
    public final String secondaryTag;
    @Nullable
    public final Bitmap thumbnail;
    public final boolean hiddenByUs;
    @Nullable
    public final String matchedRuleId;
    @NonNull
    public final Rect screenBounds;
    public boolean expanded;

    private ViewNode(
            @NonNull View view,
            int depth,
            @NonNull String primaryLabel,
            @NonNull String secondaryTag,
            @Nullable Bitmap thumbnail,
            boolean hiddenByUs,
            @Nullable String matchedRuleId,
            @NonNull Rect screenBounds,
            boolean expanded
    ) {
        this.viewRef = new WeakReference<>(view);
        this.depth = depth;
        this.primaryLabel = primaryLabel;
        this.secondaryTag = secondaryTag;
        this.thumbnail = thumbnail;
        this.hiddenByUs = hiddenByUs;
        this.matchedRuleId = matchedRuleId;
        this.screenBounds = screenBounds;
        this.expanded = expanded;
    }

    public void recycleThumbnails() {
        if (thumbnail != null && !thumbnail.isRecycled()) {
            thumbnail.recycle();
        }
        for (ViewNode child : children) {
            child.recycleThumbnails();
        }
    }

    public void recomputeDepths(int currentDepth) {
        this.depth = currentDepth;
        this.expanded = currentDepth <= 2;
        for (ViewNode child : children) {
            child.parent = this;
            child.recomputeDepths(currentDepth + 1);
        }
    }

    @Nullable
    public ViewNode findByView(@Nullable View target) {
        if (target == null) {
            return null;
        }
        if (viewRef.get() == target) {
            return this;
        }
        for (ViewNode child : children) {
            ViewNode found = child.findByView(target);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    public void expandAncestors() {
        ViewNode p = this.parent;
        while (p != null) {
            p.expanded = true;
            p = p.parent;
        }
    }

    @Nullable
    public static ViewNode scanHierarchy(
            @NonNull Activity activity,
            @NonNull HiddenRuleStore store,
            @NonNull Set<View> excludedOverlays,
            @Nullable View highlightedView
    ) {
        View root = activity.findViewById(android.R.id.content);
        if (root == null) {
            root = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
        }
        if (root == null) {
            return null;
        }
        String activityName = activity.getClass().getName();
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        Rect screenRect = new Rect(0, 0, dm.widthPixels, dm.heightPixels);
        int thumbPx = Math.max(24, Math.min(64, Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 20f, dm))));
        int[] counter = new int[]{0};
        ViewNode rootNode = buildNodeRecursive(
                root,
                0,
                activityName,
                store,
                excludedOverlays,
                highlightedView,
                screenRect,
                thumbPx,
                counter
        );
        if (rootNode != null) {
            rootNode.recomputeDepths(0);
        }
        return rootNode;
    }

    @Nullable
    private static ViewNode buildNodeRecursive(
            @NonNull View view,
            int rawDepth,
            @NonNull String activityName,
            @NonNull HiddenRuleStore store,
            @NonNull Set<View> excludedOverlays,
            @Nullable View highlightedView,
            @NonNull Rect screenRect,
            int thumbPx,
            @NonNull int[] counter
    ) {
        if (rawDepth > MAX_SCAN_DEPTH || counter[0] >= MAX_NODES) {
            return null;
        }
        if (excludedOverlays.contains(view)) {
            return null;
        }
        boolean hiddenByUs = store.isHiddenView(view);
        boolean isHighlighted = view == highlightedView;

        Rect bounds = new Rect();
        boolean visibleOnScreen = computeOnScreenRect(view, screenRect, bounds);
        if (!visibleOnScreen && !hiddenByUs && !isHighlighted) {
            return null;
        }

        List<ViewNode> childNodes = new ArrayList<>();
        if (view instanceof ViewGroup vg && counter[0] < MAX_NODES) {
            int count = vg.getChildCount();
            boolean[] skipChild = computeOccludedChildren(vg, count, screenRect, highlightedView, store);
            for (int i = 0; i < count && counter[0] < MAX_NODES; i++) {
                if (skipChild[i]) {
                    continue;
                }
                View child = vg.getChildAt(i);
                if (child == null) {
                    continue;
                }
                ViewNode childNode = buildNodeRecursive(
                        child,
                        rawDepth + 1,
                        activityName,
                        store,
                        excludedOverlays,
                        highlightedView,
                        screenRect,
                        thumbPx,
                        counter
                );
                if (childNode != null) {
                    childNodes.add(childNode);
                }
            }
        }

        String resName = ViewRule.resolveResEntryName(view);
        String directText = ViewRule.extractDirectText(view);
        Bitmap thumb = extractThumbnail(view, thumbPx);
        boolean isContainer = view instanceof ViewGroup;
        boolean interactive = view.isClickable() || view.isLongClickable();

        // Skip completely empty invisible non-interactive containers even when they carry a resource ID.
        if (isContainer && childNodes.isEmpty() && !hiddenByUs && !isHighlighted && !interactive
                && directText.isEmpty() && thumb == null
                && !hasVisibleBackground(view) && !hasVisibleForeground(view)) {
            return null;
        }

        // Compress redundant pass-through ViewGroups that carry no label, icon, ID, or hidden state.
        if (isContainer && !hiddenByUs && !isHighlighted && !interactive
                && resName.isEmpty() && directText.isEmpty() && thumb == null) {
            if (childNodes.isEmpty()) {
                return null;
            }
            if (childNodes.size() == 1) {
                return childNodes.get(0);
            }
        }

        // Skip plain empty non-interactive Views that have no children, text, graphic, or ID.
        if (!isContainer && !hiddenByUs && !isHighlighted && !interactive
                && resName.isEmpty() && directText.isEmpty() && thumb == null) {
            return null;
        }

        String childSummary = isContainer && directText.isEmpty()
                ? ViewRule.collectChildTextSummary((ViewGroup) view, 0, 2)
                : "";

        String primaryLabel;
        String secondaryTag;
        if (!directText.isEmpty()) {
            primaryLabel = directText;
            secondaryTag = !resName.isEmpty() ? "#" + resName : simpleClassName(view);
        } else if (!childSummary.isEmpty()) {
            primaryLabel = childSummary;
            secondaryTag = !resName.isEmpty() ? "#" + resName : simpleClassName(view);
        } else if (thumb != null) {
            primaryLabel = !resName.isEmpty() ? "#" + resName : simpleClassName(view);
            secondaryTag = !resName.isEmpty() ? simpleClassName(view) : "图标";
        } else if (!resName.isEmpty()) {
            primaryLabel = "#" + resName;
            secondaryTag = simpleClassName(view);
        } else {
            primaryLabel = simpleClassName(view);
            secondaryTag = isContainer ? ("组(" + childNodes.size() + ")") : "";
        }

        String matchedRuleId = null;
        if (hiddenByUs) {
            ViewRule rule = store.findMatchingRule(view, activityName);
            if (rule != null) {
                matchedRuleId = rule.id;
            }
        }

        counter[0]++;
        ViewNode node = new ViewNode(
                view,
                rawDepth,
                primaryLabel,
                secondaryTag,
                thumb,
                hiddenByUs,
                matchedRuleId,
                bounds,
                rawDepth <= 1
        );
        for (ViewNode child : childNodes) {
            child.parent = node;
            node.children.add(child);
        }
        return node;
    }

    /**
     * Precision reverse-Z, reverse-drawing-order hit-test using screen-clipped visible bounds.
     */
    @Nullable
    public static View hitTest(
            @NonNull View root,
            float rawX,
            float rawY,
            @NonNull Set<View> excludedOverlays
    ) {
        DisplayMetrics dm = root.getResources().getDisplayMetrics();
        Rect screenRect = new Rect(0, 0, dm.widthPixels, dm.heightPixels);
        View hit = hitTestInternal(root, rawX, rawY, screenRect, excludedOverlays, true);
        if (hit != null) {
            return hit;
        }
        return hitTestInternal(root, rawX, rawY, screenRect, excludedOverlays, false);
    }

    @Nullable
    private static View hitTestInternal(
            @NonNull View root,
            float rawX,
            float rawY,
            @NonNull Rect screenRect,
            @NonNull Set<View> excludedOverlays,
            boolean strict
    ) {
        if (excludedOverlays.contains(root)) {
            return null;
        }
        Rect rect = new Rect();
        if (!computeOnScreenRect(root, screenRect, rect)) {
            return null;
        }
        int x = Math.round(rawX);
        int y = Math.round(rawY);
        if (!rect.contains(x, y)) {
            return null;
        }
        boolean fullScreen = isFullScreenCoverage(rect, screenRect);
        if (root instanceof ViewGroup vg) {
            int count = vg.getChildCount();
            if (count > 0) {
                List<Integer> order = getReverseDrawOrder(vg, count);
                for (int idx : order) {
                    View child = vg.getChildAt(idx);
                    if (child == null) {
                        continue;
                    }
                    View hit = hitTestInternal(child, rawX, rawY, screenRect, excludedOverlays, strict);
                    if (hit != null) {
                        return hit;
                    }
                }
            }
            if (count == 0 && fullScreen && !hasOpaqueSolidBackground(vg)) {
                return null;
            }
            if (hasOpaqueSolidBackground(vg)) {
                return (!fullScreen || hasVisibleUiContent(vg, screenRect, 0)) ? vg : null;
            }
            if (fullScreen) {
                return null;
            }
            if (vg.isClickable() || vg.isLongClickable()
                    || hasVisibleBackground(vg) || hasVisibleForeground(vg)) {
                return vg;
            }
            return null;
        }

        boolean hasText = !ViewRule.extractDirectText(root).isEmpty();
        if (hasText) {
            return root;
        }
        boolean hasGraphic = hasLeafGraphic(root);
        boolean interactive = root.isClickable() || root.isLongClickable();

        if (root.getClass() == View.class) {
            if (!hasVisibleBackground(root) && !hasVisibleForeground(root)) {
                return (!fullScreen && interactive) ? root : null;
            }
            if (fullScreen && !hasOpaqueSolidBackground(root) && strict) {
                return null;
            }
            return root;
        }

        if (fullScreen) {
            if (strict) {
                return (isInteractiveFullScreenLeaf(root) || hasOpaqueSolidBackground(root)) ? root : null;
            }
            return (hasGraphic || interactive || isInteractiveFullScreenLeaf(root)) ? root : null;
        }

        if (root instanceof ImageView iv) {
            return (isVisibleDrawable(iv.getDrawable())
                    || hasVisibleBackground(root)
                    || hasVisibleForeground(root)
                    || interactive) ? root : null;
        }
        if (root instanceof TextView) {
            return (hasGraphic || interactive) ? root : null;
        }
        return root;
    }

    /**
     * Finds the primary scrollable/pager or meaningful container currently visible around (hintX, hintY).
     */
    @Nullable
    public static View findPrimaryViewportContainer(
            @NonNull Activity activity,
            float hintX,
            float hintY,
            @NonNull Set<View> excludedOverlays
    ) {
        View root = activity.findViewById(android.R.id.content);
        if (root == null) {
            root = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
        }
        if (root == null) {
            return null;
        }
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        Rect screenRect = new Rect(0, 0, dm.widthPixels, dm.heightPixels);
        float x = hintX >= 0f ? hintX : dm.widthPixels * 0.5f;
        float y = hintY >= 0f ? hintY : dm.heightPixels * 0.45f;

        View hit = hitTest(root, x, y, excludedOverlays);
        if (hit == null) {
            hit = hitTest(root, dm.widthPixels * 0.5f, dm.heightPixels * 0.45f, excludedOverlays);
        }
        if (hit == null) {
            return root;
        }

        int minHeight = Math.round(dm.heightPixels * 0.18f);
        int minWidth = Math.round(dm.widthPixels * 0.45f);
        View cur = hit;
        View firstMeaningfulGroup = null;
        while (cur != null && cur != root) {
            Rect curRect = new Rect();
            boolean onScreen = computeOnScreenRect(cur, screenRect, curRect);
            if (onScreen && cur instanceof ViewGroup vg) {
                if (firstMeaningfulGroup == null && countVisibleChildren(vg, screenRect) >= 2) {
                    firstMeaningfulGroup = cur;
                }
                boolean meaningfulSize = curRect.height() >= minHeight || curRect.width() >= minWidth;
                if (meaningfulSize && isScrollableOrPager(cur)) {
                    return cur;
                }
            }
            ViewParent parent = cur.getParent();
            cur = parent instanceof View ? (View) parent : null;
        }
        return firstMeaningfulGroup != null ? firstMeaningfulGroup : hit;
    }

    private static boolean computeOnScreenRect(
            @NonNull View view,
            @NonNull Rect screenRect,
            @NonNull Rect outRect
    ) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() <= 0.01f || !view.isAttachedToWindow()) {
            return false;
        }
        int w = view.getWidth();
        int h = view.getHeight();
        if (w <= 0 || h <= 0) {
            return false;
        }
        int[] screenLoc = new int[2];
        int[] winLoc = new int[2];
        view.getLocationOnScreen(screenLoc);
        view.getLocationInWindow(winLoc);
        outRect.set(screenLoc[0], screenLoc[1], screenLoc[0] + w, screenLoc[1] + h);
        Rect vis = new Rect();
        if (!view.getGlobalVisibleRect(vis)) {
            return false;
        }
        vis.offset(screenLoc[0] - winLoc[0], screenLoc[1] - winLoc[1]);
        if (!outRect.intersect(vis)) {
            return false;
        }
        return outRect.intersect(screenRect) && outRect.width() > 0 && outRect.height() > 0;
    }

    @NonNull
    private static List<Integer> getReverseDrawOrder(@NonNull ViewGroup vg, int count) {
        List<Integer> order = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            order.add(i);
        }
        order.sort((a, b) -> {
            View va = vg.getChildAt(a);
            View vb = vg.getChildAt(b);
            float za = va != null ? va.getZ() : 0f;
            float zb = vb != null ? vb.getZ() : 0f;
            int cmp = Float.compare(zb, za);
            return cmp != 0 ? cmp : Integer.compare(b, a);
        });
        return order;
    }

    @NonNull
    private static boolean[] computeOccludedChildren(
            @NonNull ViewGroup vg,
            int count,
            @NonNull Rect screenRect,
            @Nullable View highlightedView,
            @NonNull HiddenRuleStore store
    ) {
        boolean[] skip = new boolean[count];
        if (count <= 1) {
            return skip;
        }
        List<Integer> reverseOrder = getReverseDrawOrder(vg, count);
        List<Rect> opaquePanels = new ArrayList<>();

        for (int idx : reverseOrder) {
            View child = vg.getChildAt(idx);
            if (child == null) {
                continue;
            }
            Rect childRect = new Rect();
            if (!computeOnScreenRect(child, screenRect, childRect)) {
                continue;
            }
            boolean occluded = false;
            for (Rect panel : opaquePanels) {
                if (panel.contains(childRect)) {
                    occluded = true;
                    break;
                }
            }
            if (occluded && !containsTargetOrHidden(child, highlightedView, store)) {
                skip[idx] = true;
                continue;
            }
            if (child.getAlpha() >= 0.95f
                    && isFullScreenCoverage(childRect, screenRect)
                    && hasOpaqueSolidBackground(child)
                    && child instanceof ViewGroup childVg
                    && hasVisibleUiContent(childVg, screenRect, 0)) {
                opaquePanels.add(childRect);
            }
        }
        return skip;
    }

    private static boolean isFullScreenCoverage(@NonNull Rect rect, @NonNull Rect screenRect) {
        return rect.width() >= screenRect.width() * 0.85f
                && rect.height() >= screenRect.height() * 0.80f;
    }

    private static boolean isOpaqueColorDrawable(@Nullable Drawable d) {
        Drawable cur = d != null ? d.getCurrent() : null;
        return cur instanceof ColorDrawable cd
                && (cd.getColor() >>> 24) >= 250
                && cur.getAlpha() >= 250;
    }

    private static boolean hasOpaqueSolidBackground(@NonNull View view) {
        return isOpaqueColorDrawable(view.getBackground());
    }

    private static boolean isVisibleDrawable(@Nullable Drawable d) {
        if (d == null) {
            return false;
        }
        Drawable cur = d.getCurrent();
        if (cur == null || cur.getAlpha() <= 2) {
            return false;
        }
        if (cur instanceof ColorDrawable cd && (cd.getColor() >>> 24) <= 2) {
            return false;
        }
        return true;
    }

    private static boolean hasVisibleBackground(@NonNull View view) {
        return isVisibleDrawable(view.getBackground());
    }

    private static boolean hasVisibleForeground(@NonNull View view) {
        return isVisibleDrawable(view.getForeground());
    }

    private static boolean isInteractiveFullScreenLeaf(@NonNull View view) {
        return view instanceof WebView
                || view instanceof SurfaceView
                || view instanceof TextureView;
    }

    private static boolean hasLeafGraphic(@NonNull View view) {
        if (view instanceof ImageView iv && isVisibleDrawable(iv.getDrawable())) {
            return true;
        }
        if (view instanceof TextView tv) {
            for (Drawable d : tv.getCompoundDrawablesRelative()) {
                if (isVisibleDrawable(d)) {
                    return true;
                }
            }
            for (Drawable d : tv.getCompoundDrawables()) {
                if (isVisibleDrawable(d)) {
                    return true;
                }
            }
        }
        return hasVisibleBackground(view) || hasVisibleForeground(view);
    }

    private static boolean hasVisibleUiContent(
            @NonNull ViewGroup vg,
            @NonNull Rect screenRect,
            int depth
    ) {
        if (depth > 5) {
            return false;
        }
        int count = vg.getChildCount();
        Rect tmp = new Rect();
        for (int i = 0; i < count; i++) {
            View child = vg.getChildAt(i);
            if (child == null || !computeOnScreenRect(child, screenRect, tmp)) {
                continue;
            }
            if (!ViewRule.extractDirectText(child).isEmpty()) {
                return true;
            }
            if (child instanceof ImageView iv && isVisibleDrawable(iv.getDrawable())) {
                return true;
            }
            boolean fullScreen = isFullScreenCoverage(tmp, screenRect);
            if (!fullScreen && (child.isClickable() || child.isLongClickable() || hasLeafGraphic(child))) {
                return true;
            }
            if (child instanceof ViewGroup childVg && hasVisibleUiContent(childVg, screenRect, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsTargetOrHidden(
            @NonNull View root,
            @Nullable View highlightedView,
            @NonNull HiddenRuleStore store
    ) {
        if (root == highlightedView || store.isHiddenView(root)) {
            return true;
        }
        if (root instanceof ViewGroup vg) {
            int count = vg.getChildCount();
            for (int i = 0; i < count; i++) {
                View child = vg.getChildAt(i);
                if (child != null && containsTargetOrHidden(child, highlightedView, store)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isScrollableOrPager(@NonNull View view) {
        if (view.canScrollVertically(1) || view.canScrollVertically(-1)
                || view.canScrollHorizontally(1) || view.canScrollHorizontally(-1)) {
            return true;
        }
        String name = view.getClass().getName();
        return name.contains("RecyclerView")
                || name.contains("ViewPager")
                || name.contains("ScrollView")
                || name.contains("ListView");
    }

    private static int countVisibleChildren(@NonNull ViewGroup vg, @NonNull Rect screenRect) {
        int visible = 0;
        Rect tmp = new Rect();
        int count = vg.getChildCount();
        for (int i = 0; i < count; i++) {
            View child = vg.getChildAt(i);
            if (child != null && computeOnScreenRect(child, screenRect, tmp)) {
                visible++;
                if (visible >= 2) {
                    return visible;
                }
            }
        }
        return visible;
    }

    @NonNull
    private static String simpleClassName(@NonNull View view) {
        String name = view.getClass().getSimpleName();
        return TextUtils.isEmpty(name) ? "View" : name;
    }

    @Nullable
    private static Bitmap extractThumbnail(@NonNull View view, int sizePx) {
        Drawable candidate = pickDrawable(view);
        if (candidate == null) {
            return null;
        }
        if (candidate instanceof BitmapDrawable bd) {
            Bitmap src = bd.getBitmap();
            if (src != null && !src.isRecycled() && src.getWidth() > 0 && src.getHeight() > 0) {
                try {
                    return Bitmap.createScaledBitmap(src, sizePx, sizePx, true);
                } catch (Throwable ignored) {
                    return null;
                }
            }
        }
        Bitmap out = null;
        Rect savedBounds = candidate.copyBounds();
        try {
            out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            candidate.setBounds(0, 0, sizePx, sizePx);
            candidate.draw(canvas);
            if (!hasVisiblePixel(out)) {
                out.recycle();
                return null;
            }
            return out;
        } catch (Throwable ignored) {
            if (out != null && !out.isRecycled()) {
                out.recycle();
            }
            return null;
        } finally {
            try {
                candidate.setBounds(savedBounds);
            } catch (Throwable ignored) {
            }
        }
    }

    @Nullable
    private static Drawable pickDrawable(@NonNull View view) {
        if (view instanceof ImageView iv) {
            Drawable d = iv.getDrawable();
            if (isUsefulDrawable(d)) {
                return d;
            }
        }
        if (view instanceof TextView tv) {
            for (Drawable d : tv.getCompoundDrawablesRelative()) {
                if (isUsefulDrawable(d)) {
                    return d;
                }
            }
            for (Drawable d : tv.getCompoundDrawables()) {
                if (isUsefulDrawable(d)) {
                    return d;
                }
            }
        }
        if (!(view instanceof ViewGroup)) {
            Drawable bg = view.getBackground();
            if (isUsefulDrawable(bg)) {
                return bg;
            }
        }
        return null;
    }

    private static boolean isUsefulDrawable(@Nullable Drawable drawable) {
        return drawable != null && !(drawable instanceof ColorDrawable);
    }

    private static boolean hasVisiblePixel(@NonNull Bitmap bmp) {
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int stepX = Math.max(1, w / 6);
        int stepY = Math.max(1, h / 6);
        for (int y = 0; y < h; y += stepY) {
            for (int x = 0; x < w; x += stepX) {
                if ((bmp.getPixel(x, y) >>> 24) > 8) {
                    return true;
                }
            }
        }
        return false;
    }
}
