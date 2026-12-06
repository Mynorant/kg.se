package mynorant.kg.se.xposed.layout;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import mynorant.kg.se.ui.GeekPanelUi;
import mynorant.kg.se.ui.MonetPalette;

/**
 * Draggable, collapsible, resizable in-host floating layout inspector & widget-hider UI.
 * Built strictly with pure Android SDK Views and Monet dynamic tokens.
 */
public final class FloatingInspectorOverlay {

    public interface HostActions {
        void onToggleHideView(@NonNull View target, @NonNull String label, boolean hide);
        void onRestoreRule(@NonNull ViewRule rule);
        void onClearAllRules();
    }

    private final HiddenRuleStore mRuleStore;
    private final Set<View> mExcludedOverlays;
    private final HostActions mActions;

    private WeakReference<Activity> mActivityRef = new WeakReference<>(null);
    private FrameLayout mOverlayRoot;
    private HighlightOverlayView mHighlightView;
    private LinearLayout mPanelContainer;
    private TextView mCollapsedPill;
    private ScrollView mScrollView;
    private LinearLayout mListContainer;
    private TextView mModeChip;
    private TextView mTabChip;

    private ViewNode mRootNode;
    private WeakReference<View> mHighlightedTargetRef = new WeakReference<>(null);
    private final Map<ViewNode, View> mNodeRowMap = new HashMap<>();
    private final Set<View> mExpandedViews = Collections.newSetFromMap(new WeakHashMap<>());
    private final Set<View> mCollapsedViews = Collections.newSetFromMap(new WeakHashMap<>());

    // Shared in-memory window geometry across Activity transitions
    private float mPanelX = -1f;
    private float mPanelY = -1f;
    private int mPanelW = -1;
    private int mPanelH = -1;
    private boolean mCollapsed = false;
    private boolean mPickMode = true;
    private boolean mShowHiddenTab = false;

    public FloatingInspectorOverlay(
            @NonNull HiddenRuleStore ruleStore,
            @NonNull Set<View> excludedOverlays,
            @NonNull HostActions actions
    ) {
        mRuleStore = ruleStore;
        mExcludedOverlays = excludedOverlays;
        mActions = actions;
    }

    public boolean isAttached() {
        return mOverlayRoot != null && mOverlayRoot.isAttachedToWindow();
    }

    public boolean isPickMode() {
        return mPickMode && !mCollapsed;
    }

    public boolean isPointInsidePanel(float rawX, float rawY) {
        View active = mCollapsed ? mCollapsedPill : mPanelContainer;
        if (active == null || !active.isAttachedToWindow() || active.getVisibility() != View.VISIBLE) {
            return false;
        }
        int[] loc = new int[2];
        active.getLocationOnScreen(loc);
        return rawX >= loc[0] && rawX <= loc[0] + active.getWidth()
                && rawY >= loc[1] && rawY <= loc[1] + active.getHeight();
    }

    public void attachTo(@NonNull Activity activity) {
        Activity current = mActivityRef.get();
        if (current == activity && isAttached()) {
            mOverlayRoot.bringToFront();
            return;
        }
        detach();

        View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
        if (!(decor instanceof FrameLayout decorFrame)) {
            return;
        }

        mActivityRef = new WeakReference<>(activity);
        Context ctx = activity;
        MonetPalette palette = MonetPalette.resolve(ctx);

        mOverlayRoot = new FrameLayout(ctx);
        mOverlayRoot.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));
        mOverlayRoot.setElevation(GeekPanelUi.dp(ctx, 24));
        mExcludedOverlays.add(mOverlayRoot);

        mHighlightView = new HighlightOverlayView(ctx, palette);
        mHighlightView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));
        mOverlayRoot.addView(mHighlightView);

        ensureInitialGeometry(activity);
        buildPanel(ctx, palette);
        buildCollapsedPill(ctx, palette);

        mOverlayRoot.addView(mPanelContainer);
        mOverlayRoot.addView(mCollapsedPill);
        applyCollapsedState();

        decorFrame.addView(mOverlayRoot);
        mOverlayRoot.bringToFront();
        refreshLayout();
    }

    public void detach() {
        clearListAndRecycleTree();
        mNodeRowMap.clear();
        mHighlightedTargetRef = new WeakReference<>(null);
        if (mOverlayRoot != null) {
            mExcludedOverlays.remove(mOverlayRoot);
            if (mOverlayRoot.getParent() instanceof ViewGroup parent) {
                parent.removeView(mOverlayRoot);
            }
        }
        mOverlayRoot = null;
        mHighlightView = null;
        mPanelContainer = null;
        mCollapsedPill = null;
        mScrollView = null;
        mListContainer = null;
        mModeChip = null;
        mTabChip = null;
        mActivityRef = new WeakReference<>(null);
    }

    public void refreshLayout() {
        Activity activity = mActivityRef.get();
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || mListContainer == null) {
            return;
        }
        if (mShowHiddenTab) {
            renderHiddenRulesTab(activity);
            return;
        }
        int savedScrollY = mScrollView != null ? mScrollView.getScrollY() : 0;
        View highlighted = mHighlightedTargetRef.get();
        ViewNode scanned = ViewNode.scanHierarchy(activity, mRuleStore, mExcludedOverlays, highlighted);
        clearListAndRecycleTree();
        mRootNode = scanned;
        if (mRootNode != null) {
            applySavedExpansionState(mRootNode, highlighted, null);
        }
        renderLayoutTree(activity, highlighted);
        updateHighlightRect(highlighted);
        restoreScrollPosition(savedScrollY);
    }

    public void refreshForActiveViewport(@Nullable View activeViewport) {
        Activity activity = mActivityRef.get();
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || mListContainer == null) {
            return;
        }
        if (mShowHiddenTab || mCollapsed) {
            return;
        }
        View highlighted = mHighlightedTargetRef.get();
        if (highlighted != null && (!highlighted.isAttachedToWindow()
                || (highlighted.getVisibility() != View.VISIBLE && !mRuleStore.isHiddenView(highlighted)))) {
            highlighted = null;
            mHighlightedTargetRef = new WeakReference<>(null);
        }
        ViewNode scanned = ViewNode.scanHierarchy(activity, mRuleStore, mExcludedOverlays, highlighted);
        clearListAndRecycleTree();
        mRootNode = scanned;
        if (mRootNode != null) {
            applySavedExpansionState(mRootNode, highlighted, activeViewport);
        }
        renderLayoutTree(activity, highlighted);
        updateHighlightRect(highlighted);

        if (activeViewport != null && mRootNode != null) {
            ViewNode vpNode = mRootNode.findByView(activeViewport);
            if (vpNode != null) {
                View row = mNodeRowMap.get(vpNode);
                if (row != null && mScrollView != null) {
                    mScrollView.post(() -> {
                        if (mScrollView != null && row.isAttachedToWindow()) {
                            int targetY = Math.max(0, row.getTop() - GeekPanelUi.dpInt(activity, 12));
                            mScrollView.smoothScrollTo(0, targetY);
                        }
                    });
                }
            }
        }
    }

    public void locateAndHighlight(@NonNull View target) {
        Activity activity = mActivityRef.get();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        if (mCollapsed) {
            mCollapsed = false;
            applyCollapsedState();
        }
        mShowHiddenTab = false;
        updateTabChip(activity);

        mHighlightedTargetRef = new WeakReference<>(target);
        ViewNode scanned = ViewNode.scanHierarchy(activity, mRuleStore, mExcludedOverlays, target);
        clearListAndRecycleTree();
        mRootNode = scanned;
        if (mRootNode != null) {
            applySavedExpansionState(mRootNode, target, null);
        }
        ViewNode found = mRootNode != null ? mRootNode.findByView(target) : null;
        if (found != null) {
            expandAndRecordAncestors(found);
        }
        renderLayoutTree(activity, target);
        updateHighlightRect(target);

        if (found != null) {
            View row = mNodeRowMap.get(found);
            if (row != null && mScrollView != null) {
                mScrollView.post(() -> {
                    if (mScrollView != null && row.isAttachedToWindow()) {
                        int targetY = Math.max(0, row.getTop() - GeekPanelUi.dpInt(activity, 28));
                        mScrollView.smoothScrollTo(0, targetY);
                    }
                });
            }
        }
    }

    private void applySavedExpansionState(
            @NonNull ViewNode root,
            @Nullable View highlightedTarget,
            @Nullable View activeViewport
    ) {
        applySavedExpansionRecursive(root);
        if (highlightedTarget != null) {
            ViewNode hlNode = root.findByView(highlightedTarget);
            if (hlNode != null) {
                expandAndRecordAncestors(hlNode);
            }
        }
        if (activeViewport != null) {
            ViewNode vpNode = root.findByView(activeViewport);
            if (vpNode != null) {
                vpNode.expandAncestors();
                vpNode.expanded = true;
                for (ViewNode child : vpNode.children) {
                    if (!child.children.isEmpty()) {
                        child.expanded = true;
                    }
                }
            }
        }
    }

    private void applySavedExpansionRecursive(@NonNull ViewNode node) {
        View v = node.viewRef.get();
        if (v != null && mExpandedViews.contains(v)) {
            node.expanded = true;
        } else if (v != null && mCollapsedViews.contains(v)) {
            node.expanded = false;
        } else {
            node.expanded = node.depth <= 2;
        }
        for (ViewNode child : node.children) {
            applySavedExpansionRecursive(child);
        }
    }

    private void expandAndRecordAncestors(@NonNull ViewNode node) {
        ViewNode p = node.parent;
        while (p != null) {
            p.expanded = true;
            View pv = p.viewRef.get();
            if (pv != null) {
                mExpandedViews.add(pv);
                mCollapsedViews.remove(pv);
            }
            p = p.parent;
        }
    }

    private void setNodeExpanded(@NonNull ViewNode node, boolean expanded) {
        node.expanded = expanded;
        View v = node.viewRef.get();
        if (v != null) {
            if (expanded) {
                mExpandedViews.add(v);
                mCollapsedViews.remove(v);
            } else {
                mCollapsedViews.add(v);
                mExpandedViews.remove(v);
            }
        }
    }

    private void restoreScrollPosition(int scrollY) {
        if (mScrollView == null || scrollY <= 0) {
            return;
        }
        mScrollView.post(() -> {
            if (mScrollView != null) {
                mScrollView.scrollTo(0, scrollY);
            }
        });
    }

    public void onHiddenStateChanged() {
        Activity activity = mActivityRef.get();
        if (activity != null && isAttached()) {
            updateTabChip(activity);
            refreshLayout();
        }
    }

    private void ensureInitialGeometry(@NonNull Activity activity) {
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int screenW = dm.widthPixels;
        int screenH = dm.heightPixels;
        if (mPanelW <= 0) {
            mPanelW = Math.min(GeekPanelUi.dpInt(activity, 316), screenW - GeekPanelUi.dpInt(activity, 24));
        }
        if (mPanelH <= 0) {
            mPanelH = Math.min(GeekPanelUi.dpInt(activity, 368), (int) (screenH * 0.56f));
        }
        int topSafe = getTopSafeInset(activity);
        if (mPanelX < 0f) {
            mPanelX = Math.max(GeekPanelUi.dp(activity, 12), screenW - mPanelW - GeekPanelUi.dp(activity, 12));
        }
        if (mPanelY < 0f) {
            mPanelY = topSafe + GeekPanelUi.dp(activity, 12);
        }
        clampGeometry(activity);
    }

    private void clampGeometry(@NonNull Activity activity) {
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int minW = GeekPanelUi.dpInt(activity, 220);
        int maxW = Math.max(minW, dm.widthPixels - GeekPanelUi.dpInt(activity, 16));
        int minH = GeekPanelUi.dpInt(activity, 180);
        int maxH = Math.max(minH, dm.heightPixels - GeekPanelUi.dpInt(activity, 64));
        mPanelW = Math.max(minW, Math.min(maxW, mPanelW));
        mPanelH = Math.max(minH, Math.min(maxH, mPanelH));

        int activeW = mCollapsed ? GeekPanelUi.dpInt(activity, 92) : mPanelW;
        int activeH = mCollapsed ? GeekPanelUi.dpInt(activity, 34) : mPanelH;
        float maxX = Math.max(0f, dm.widthPixels - activeW);
        float maxY = Math.max(0f, dm.heightPixels - activeH);
        mPanelX = Math.max(0f, Math.min(maxX, mPanelX));
        mPanelY = Math.max(0f, Math.min(maxY, mPanelY));
    }

    private static int getTopSafeInset(@NonNull Activity activity) {
        try {
            View decor = activity.getWindow().getDecorView();
            WindowInsets insets = decor.getRootWindowInsets();
            if (insets != null) {
                return insets.getInsets(WindowInsets.Type.statusBars()).top;
            }
        } catch (Throwable ignored) {
        }
        return GeekPanelUi.dpInt(activity, 28);
    }

    private void buildPanel(@NonNull Context ctx, @NonNull MonetPalette palette) {
        mPanelContainer = new LinearLayout(ctx);
        mPanelContainer.setOrientation(LinearLayout.VERTICAL);
        FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(mPanelW, mPanelH);
        mPanelContainer.setLayoutParams(panelLp);
        mPanelContainer.setX(mPanelX);
        mPanelContainer.setY(mPanelY);
        mPanelContainer.setClipToOutline(true);
        mPanelContainer.setClickable(true);

        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setShape(GradientDrawable.RECTANGLE);
        panelBg.setCornerRadius(GeekPanelUi.dp(ctx, 5));
        panelBg.setColor((palette.surface & 0x00FFFFFF) | 0xF2000000);
        panelBg.setStroke(Math.max(1, GeekPanelUi.dpInt(ctx, 1)), palette.border);
        mPanelContainer.setBackground(panelBg);

        // Draggable compact header
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int padH = GeekPanelUi.dpInt(ctx, 8);
        int padV = GeekPanelUi.dpInt(ctx, 6);
        header.setPadding(padH, padV, padH, padV);

        TextView title = new TextView(ctx);
        title.setText("布局探测");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(palette.textPrimary);
        title.setSingleLine(true);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(title);

        mModeChip = buildHeaderChip(ctx, palette, mPickMode ? "拾取" : "操作", mPickMode, v -> {
            mPickMode = !mPickMode;
            updateModeChip(ctx);
        });
        header.addView(mModeChip);

        mTabChip = buildHeaderChip(ctx, palette, formatTabLabel(), mShowHiddenTab, v -> {
            mShowHiddenTab = !mShowHiddenTab;
            updateTabChip(ctx);
            refreshLayout();
        });
        header.addView(mTabChip);

        TextView refreshChip = buildHeaderChip(ctx, palette, "刷新", false, v -> refreshLayout());
        header.addView(refreshChip);

        TextView collapseChip = buildHeaderChip(ctx, palette, "收起", false, v -> {
            mCollapsed = true;
            applyCollapsedState();
        });
        header.addView(collapseChip);

        attachDragBehavior(header, true);
        mPanelContainer.addView(header);

        View topDivider = new View(ctx);
        topDivider.setBackgroundColor(palette.divider);
        topDivider.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, GeekPanelUi.dpInt(ctx, 0.75f))
        ));
        mPanelContainer.addView(topDivider);

        mScrollView = new ScrollView(ctx);
        mScrollView.setVerticalScrollBarEnabled(true);
        mScrollView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
        ));

        mListContainer = new LinearLayout(ctx);
        mListContainer.setOrientation(LinearLayout.VERTICAL);
        mListContainer.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        mScrollView.addView(mListContainer);
        mPanelContainer.addView(mScrollView);

        // Bottom resize strip
        View bottomDivider = new View(ctx);
        bottomDivider.setBackgroundColor(palette.divider);
        bottomDivider.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, GeekPanelUi.dpInt(ctx, 0.75f))
        ));
        mPanelContainer.addView(bottomDivider);

        LinearLayout footer = new LinearLayout(ctx);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        footer.setPadding(GeekPanelUi.dpInt(ctx, 8), GeekPanelUi.dpInt(ctx, 3), GeekPanelUi.dpInt(ctx, 6), GeekPanelUi.dpInt(ctx, 3));

        TextView resizeHandle = new TextView(ctx);
        resizeHandle.setText("◢");
        resizeHandle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        resizeHandle.setTextColor(palette.textSecondary);
        resizeHandle.setPadding(GeekPanelUi.dpInt(ctx, 10), GeekPanelUi.dpInt(ctx, 2), GeekPanelUi.dpInt(ctx, 4), GeekPanelUi.dpInt(ctx, 2));
        attachResizeBehavior(resizeHandle);
        footer.addView(resizeHandle);
        mPanelContainer.addView(footer);
    }

    private void buildCollapsedPill(@NonNull Context ctx, @NonNull MonetPalette palette) {
        mCollapsedPill = new TextView(ctx);
        mCollapsedPill.setText("酷狗SE");
        mCollapsedPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        mCollapsedPill.setTypeface(Typeface.DEFAULT_BOLD);
        mCollapsedPill.setTextColor(palette.onAccentContainer);
        mCollapsedPill.setGravity(Gravity.CENTER);
        int padH = GeekPanelUi.dpInt(ctx, 12);
        int padV = GeekPanelUi.dpInt(ctx, 6);
        mCollapsedPill.setPadding(padH, padV, padH, padV);
        mCollapsedPill.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        mCollapsedPill.setX(mPanelX);
        mCollapsedPill.setY(mPanelY);

        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setShape(GradientDrawable.RECTANGLE);
        pillBg.setCornerRadius(GeekPanelUi.dp(ctx, 4));
        pillBg.setColor((palette.accentContainer & 0x00FFFFFF) | 0xEB000000);
        pillBg.setStroke(Math.max(1, GeekPanelUi.dpInt(ctx, 1)), palette.accent);
        mCollapsedPill.setBackground(pillBg);

        attachDragBehavior(mCollapsedPill, false);
    }

    private void applyCollapsedState() {
        if (mPanelContainer != null) {
            mPanelContainer.setVisibility(mCollapsed ? View.GONE : View.VISIBLE);
        }
        if (mCollapsedPill != null) {
            mCollapsedPill.setVisibility(mCollapsed ? View.VISIBLE : View.GONE);
            mCollapsedPill.setX(mPanelX);
            mCollapsedPill.setY(mPanelY);
        }
        if (mPanelContainer != null && !mCollapsed) {
            Activity activity = mActivityRef.get();
            if (activity != null) {
                clampGeometry(activity);
            }
            mPanelContainer.setX(mPanelX);
            mPanelContainer.setY(mPanelY);
            ViewGroup.LayoutParams lp = mPanelContainer.getLayoutParams();
            lp.width = mPanelW;
            lp.height = mPanelH;
            mPanelContainer.setLayoutParams(lp);
        }
    }

    @NonNull
    private TextView buildHeaderChip(
            @NonNull Context ctx,
            @NonNull MonetPalette palette,
            @NonNull String text,
            boolean active,
            @NonNull View.OnClickListener onClick
    ) {
        TextView chip = new TextView(ctx);
        chip.setText(text);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setSingleLine(true);
        int padH = GeekPanelUi.dpInt(ctx, 7);
        int padV = GeekPanelUi.dpInt(ctx, 3);
        chip.setPadding(padH, padV, padH, padV);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.leftMargin = GeekPanelUi.dpInt(ctx, 4);
        chip.setLayoutParams(lp);

        applyChipStyle(ctx, palette, chip, active);
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setOnClickListener(onClick);
        return chip;
    }

    private static void applyChipStyle(
            @NonNull Context ctx,
            @NonNull MonetPalette palette,
            @NonNull TextView chip,
            boolean active
    ) {
        chip.setTextColor(active ? palette.onAccentContainer : palette.textSecondary);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(GeekPanelUi.dp(ctx, 4));
        bg.setColor(active ? palette.accentContainer : palette.background);
        bg.setStroke(Math.max(1, GeekPanelUi.dpInt(ctx, 1)), active ? palette.accent : palette.border);

        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.RECTANGLE);
        mask.setCornerRadius(GeekPanelUi.dp(ctx, 4));
        mask.setColor(0xFFFFFFFF);

        chip.setBackground(new RippleDrawable(
                ColorStateList.valueOf((palette.accent & 0x00FFFFFF) | 0x33000000),
                bg,
                mask
        ));
    }

    private void updateModeChip(@NonNull Context ctx) {
        if (mModeChip == null) {
            return;
        }
        mModeChip.setText(mPickMode ? "拾取" : "操作");
        applyChipStyle(ctx, MonetPalette.resolve(ctx), mModeChip, mPickMode);
    }

    private void updateTabChip(@NonNull Context ctx) {
        if (mTabChip == null) {
            return;
        }
        mTabChip.setText(formatTabLabel());
        applyChipStyle(ctx, MonetPalette.resolve(ctx), mTabChip, mShowHiddenTab);
    }

    @NonNull
    private String formatTabLabel() {
        if (mShowHiddenTab) {
            return "布局";
        }
        int count = mRuleStore.getRules().size();
        return count > 0 ? "已隐 " + count : "已隐";
    }

    private void attachDragBehavior(@NonNull View handle, boolean isPanelHeader) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            private float startRawX;
            private float startRawY;
            private float startPanelX;
            private float startPanelY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        startRawX = event.getRawX();
                        startRawY = event.getRawY();
                        startPanelX = mPanelX;
                        startPanelY = mPanelY;
                        moved = false;
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        float dx = event.getRawX() - startRawX;
                        float dy = event.getRawY() - startRawY;
                        if (Math.hypot(dx, dy) > 8f) {
                            moved = true;
                        }
                        mPanelX = startPanelX + dx;
                        mPanelY = startPanelY + dy;
                        Activity act = mActivityRef.get();
                        if (act != null) {
                            clampGeometry(act);
                        }
                        View target = isPanelHeader ? mPanelContainer : mCollapsedPill;
                        if (target != null) {
                            target.setX(mPanelX);
                            target.setY(mPanelY);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP -> {
                        if (!isPanelHeader && !moved) {
                            mCollapsed = false;
                            applyCollapsedState();
                            refreshLayout();
                        }
                        return true;
                    }
                    default -> {
                        return false;
                    }
                }
            }
        });
    }

    private void attachResizeBehavior(@NonNull View handle) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            private float startRawX;
            private float startRawY;
            private int startW;
            private int startH;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        startRawX = event.getRawX();
                        startRawY = event.getRawY();
                        startW = mPanelW;
                        startH = mPanelH;
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        mPanelW = Math.round(startW + (event.getRawX() - startRawX));
                        mPanelH = Math.round(startH + (event.getRawY() - startRawY));
                        Activity act = mActivityRef.get();
                        if (act != null) {
                            clampGeometry(act);
                        }
                        if (mPanelContainer != null) {
                            ViewGroup.LayoutParams lp = mPanelContainer.getLayoutParams();
                            lp.width = mPanelW;
                            lp.height = mPanelH;
                            mPanelContainer.setLayoutParams(lp);
                            mPanelContainer.setX(mPanelX);
                            mPanelContainer.setY(mPanelY);
                        }
                        return true;
                    }
                    default -> {
                        return false;
                    }
                }
            }
        });
    }

    private void clearListAndRecycleTree() {
        if (mListContainer != null) {
            mListContainer.removeAllViews();
        }
        mNodeRowMap.clear();
        if (mRootNode != null) {
            mRootNode.recycleThumbnails();
            mRootNode = null;
        }
    }

    private void renderLayoutTree(@NonNull Activity activity, @Nullable View highlightedTarget) {
        if (mListContainer == null) {
            return;
        }
        mListContainer.removeAllViews();
        mNodeRowMap.clear();
        MonetPalette palette = MonetPalette.resolve(activity);
        if (mRootNode == null) {
            addEmptyStateRow(activity, palette, "当前界面无可探测控件");
            return;
        }
        boolean[] hasRows = new boolean[]{false};
        renderNodeRecursive(activity, palette, mRootNode, highlightedTarget, hasRows);
        if (!hasRows[0]) {
            addEmptyStateRow(activity, palette, "当前界面无可探测控件");
        }
    }

    private void renderNodeRecursive(
            @NonNull Activity activity,
            @NonNull MonetPalette palette,
            @NonNull ViewNode node,
            @Nullable View highlightedTarget,
            @NonNull boolean[] hasRows
    ) {
        View target = node.viewRef.get();
        if (target == null) {
            return;
        }
        if (hasRows[0]) {
            GeekPanelUi.addDivider(mListContainer, palette);
        }
        hasRows[0] = true;

        boolean isHighlighted = target == highlightedTarget;
        LinearLayout row = buildNodeRow(activity, palette, node, target, isHighlighted);
        mNodeRowMap.put(node, row);
        mListContainer.addView(row);

        if (node.expanded) {
            for (ViewNode child : node.children) {
                renderNodeRecursive(activity, palette, child, highlightedTarget, hasRows);
            }
        }
    }

    @NonNull
    private LinearLayout buildNodeRow(
            @NonNull Activity activity,
            @NonNull MonetPalette palette,
            @NonNull ViewNode node,
            @NonNull View target,
            boolean isHighlighted
    ) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int indent = Math.min(8, node.depth) * GeekPanelUi.dpInt(activity, 10);
        int padStart = GeekPanelUi.dpInt(activity, 8) + indent;
        int padEnd = GeekPanelUi.dpInt(activity, 8);
        int padV = GeekPanelUi.dpInt(activity, 7);
        row.setPadding(padStart, padV, padEnd, padV);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        if (isHighlighted) {
            GradientDrawable hlBg = new GradientDrawable();
            hlBg.setColor(palette.accentContainer);
            row.setBackground(hlBg);
        } else {
            GradientDrawable mask = new GradientDrawable();
            mask.setColor(0xFFFFFFFF);
            row.setBackground(new RippleDrawable(
                    ColorStateList.valueOf((palette.accent & 0x00FFFFFF) | 0x22000000),
                    null,
                    mask
            ));
        }

        // Left highlight bar when selected
        if (isHighlighted) {
            View bar = new View(activity);
            bar.setBackgroundColor(palette.accent);
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                    GeekPanelUi.dpInt(activity, 2.5f),
                    GeekPanelUi.dpInt(activity, 22)
            );
            barLp.rightMargin = GeekPanelUi.dpInt(activity, 5);
            bar.setLayoutParams(barLp);
            row.addView(bar);
        }

        // Expand/collapse toggle
        TextView expander = new TextView(activity);
        expander.setGravity(Gravity.CENTER);
        expander.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        expander.setTextColor(palette.textSecondary);
        int expW = GeekPanelUi.dpInt(activity, 28);
        LinearLayout.LayoutParams expLp = new LinearLayout.LayoutParams(expW, GeekPanelUi.dpInt(activity, 32));
        expander.setLayoutParams(expLp);
        if (!node.children.isEmpty()) {
            expander.setText(node.expanded ? "▾" : "▸");
            expander.setClickable(true);
            expander.setFocusable(true);
            expander.setOnClickListener(v -> {
                int scrollY = mScrollView != null ? mScrollView.getScrollY() : 0;
                setNodeExpanded(node, !node.expanded);
                renderLayoutTree(activity, mHighlightedTargetRef.get());
                restoreScrollPosition(scrollY);
            });
        } else {
            expander.setText("·");
        }
        row.addView(expander);

        // Graphic preview thumbnail when present
        if (node.thumbnail != null && !node.thumbnail.isRecycled()) {
            ImageView thumbView = new ImageView(activity);
            thumbView.setImageBitmap(node.thumbnail);
            thumbView.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int thumbSize = GeekPanelUi.dpInt(activity, 20);
            LinearLayout.LayoutParams thumbLp = new LinearLayout.LayoutParams(thumbSize, thumbSize);
            thumbLp.rightMargin = GeekPanelUi.dpInt(activity, 6);
            thumbView.setLayoutParams(thumbLp);
            row.addView(thumbView);
        }

        // Labels (rendered text / icon priority, code ID secondary)
        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.rightMargin = GeekPanelUi.dpInt(activity, 8);
        textCol.setLayoutParams(colLp);

        TextView primaryTv = new TextView(activity);
        primaryTv.setText(node.primaryLabel);
        primaryTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        primaryTv.setTextColor(isHighlighted ? palette.onAccentContainer : palette.textPrimary);
        primaryTv.setSingleLine(true);
        primaryTv.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(primaryTv);

        if (!node.secondaryTag.isEmpty()) {
            TextView secTv = new TextView(activity);
            secTv.setText(node.secondaryTag);
            secTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            secTv.setTypeface(Typeface.MONOSPACE);
            secTv.setTextColor(isHighlighted ? palette.onAccentContainer : palette.textSecondary);
            secTv.setSingleLine(true);
            secTv.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(secTv);
        }
        row.addView(textCol);

        // Per-widget visibility toggle Switch (ON = visible, OFF = hidden & persisted)
        Switch sw = buildCompactSwitch(activity, palette, !node.hiddenByUs);
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            mActions.onToggleHideView(target, node.primaryLabel, !isChecked);
        });
        row.addView(sw);

        row.setClickable(true);
        row.setOnClickListener(v -> {
            int scrollY = mScrollView != null ? mScrollView.getScrollY() : 0;
            if (isHighlighted && !node.children.isEmpty()) {
                setNodeExpanded(node, !node.expanded);
            }
            mHighlightedTargetRef = new WeakReference<>(target);
            renderLayoutTree(activity, target);
            restoreScrollPosition(scrollY);
            updateHighlightRect(target);
        });

        return row;
    }

    private void renderHiddenRulesTab(@NonNull Activity activity) {
        if (mListContainer == null) {
            return;
        }
        mListContainer.removeAllViews();
        MonetPalette palette = MonetPalette.resolve(activity);
        List<ViewRule> rules = mRuleStore.getRules();
        if (rules.isEmpty()) {
            addEmptyStateRow(activity, palette, "暂无持久化隐藏控件");
            return;
        }

        GeekPanelUi.addActionRow(mListContainer, palette, "已存规则 " + rules.size() + " 项", "清空", v ->
                GeekPanelUi.showConfirmDialog(
                        activity,
                        palette,
                        "确认清空隐藏规则？",
                        "确认",
                        () -> {
                            mActions.onClearAllRules();
                            updateTabChip(activity);
                            refreshLayout();
                        }
                )
        );

        for (ViewRule rule : rules) {
            GeekPanelUi.addDivider(mListContainer, palette);
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(
                    GeekPanelUi.dpInt(activity, 10),
                    GeekPanelUi.dpInt(activity, 8),
                    GeekPanelUi.dpInt(activity, 10),
                    GeekPanelUi.dpInt(activity, 8)
            );

            LinearLayout col = new LinearLayout(activity);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            colLp.rightMargin = GeekPanelUi.dpInt(activity, 8);
            col.setLayoutParams(colLp);

            TextView labelTv = new TextView(activity);
            labelTv.setText(rule.displayLabel);
            labelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            labelTv.setTextColor(palette.textPrimary);
            labelTv.setSingleLine(true);
            labelTv.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(labelTv);

            String meta = !rule.resEntryName.isEmpty() ? "#" + rule.resEntryName : rule.structuralPath;
            if (!meta.isEmpty()) {
                TextView metaTv = new TextView(activity);
                metaTv.setText(meta);
                metaTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
                metaTv.setTypeface(Typeface.MONOSPACE);
                metaTv.setTextColor(palette.textSecondary);
                metaTv.setSingleLine(true);
                metaTv.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(metaTv);
            }
            row.addView(col);

            TextView restoreBtn = buildHeaderChip(activity, palette, "恢复", true, v -> {
                mActions.onRestoreRule(rule);
                updateTabChip(activity);
                refreshLayout();
            });
            row.addView(restoreBtn);
            mListContainer.addView(row);
        }
    }

    private void addEmptyStateRow(
            @NonNull Context ctx,
            @NonNull MonetPalette palette,
            @NonNull String text
    ) {
        if (mListContainer == null) {
            return;
        }
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTextColor(palette.textSecondary);
        tv.setGravity(Gravity.CENTER);
        int pad = GeekPanelUi.dpInt(ctx, 20);
        tv.setPadding(pad, pad, pad, pad);
        mListContainer.addView(tv);
    }

    private void updateHighlightRect(@Nullable View target) {
        if (mHighlightView == null) {
            return;
        }
        if (target == null || !target.isAttachedToWindow() || mRuleStore.isHiddenView(target)) {
            mHighlightView.setTargetRect(null);
            return;
        }
        Rect rect = new Rect();
        if (target.getGlobalVisibleRect(rect) && rect.width() > 0 && rect.height() > 0) {
            mHighlightView.setTargetRect(rect);
        } else {
            mHighlightView.setTargetRect(null);
        }
    }

    @NonNull
    private static Switch buildCompactSwitch(
            @NonNull Context ctx,
            @NonNull MonetPalette palette,
            boolean checked
    ) {
        Switch sw = new Switch(ctx);
        sw.setTextOff("");
        sw.setTextOn("");
        sw.setShowText(false);
        sw.setSwitchMinWidth(GeekPanelUi.dpInt(ctx, 34));

        int trackW = GeekPanelUi.dpInt(ctx, 34);
        int trackH = GeekPanelUi.dpInt(ctx, 18);
        float trackR = GeekPanelUi.dp(ctx, 9);

        GradientDrawable trackOn = new GradientDrawable();
        trackOn.setShape(GradientDrawable.RECTANGLE);
        trackOn.setCornerRadius(trackR);
        trackOn.setColor(palette.accent);
        trackOn.setSize(trackW, trackH);

        GradientDrawable trackOff = new GradientDrawable();
        trackOff.setShape(GradientDrawable.RECTANGLE);
        trackOff.setCornerRadius(trackR);
        trackOff.setColor(palette.trackOff);
        trackOff.setStroke(Math.max(1, GeekPanelUi.dpInt(ctx, 1)), palette.border);
        trackOff.setSize(trackW, trackH);

        StateListDrawable tracks = new StateListDrawable();
        tracks.addState(new int[]{android.R.attr.state_checked}, trackOn);
        tracks.addState(new int[]{}, trackOff);
        sw.setTrackDrawable(tracks);

        int sizeOn = GeekPanelUi.dpInt(ctx, 12);
        int insetOn = GeekPanelUi.dpInt(ctx, 3);
        GradientDrawable thumbOn = new GradientDrawable();
        thumbOn.setShape(GradientDrawable.OVAL);
        thumbOn.setColor(palette.onAccent);
        thumbOn.setSize(sizeOn + insetOn * 2, sizeOn + insetOn * 2);
        thumbOn.setStroke(insetOn, 0x00000000);

        int sizeOff = GeekPanelUi.dpInt(ctx, 10);
        int insetOff = GeekPanelUi.dpInt(ctx, 4);
        GradientDrawable thumbOff = new GradientDrawable();
        thumbOff.setShape(GradientDrawable.OVAL);
        thumbOff.setColor(palette.thumbOff);
        thumbOff.setSize(sizeOff + insetOff * 2, sizeOff + insetOff * 2);
        thumbOff.setStroke(insetOff, 0x00000000);

        StateListDrawable thumbs = new StateListDrawable();
        thumbs.addState(new int[]{android.R.attr.state_checked}, thumbOn);
        thumbs.addState(new int[]{}, thumbOff);
        sw.setThumbDrawable(thumbs);

        sw.setChecked(checked);
        return sw;
    }

    private static final class HighlightOverlayView extends View {
        private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mTagBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mTagTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Rect mTargetRect;

        HighlightOverlayView(@NonNull Context context, @NonNull MonetPalette palette) {
            super(context);
            mFillPaint.setStyle(Paint.Style.FILL);
            mFillPaint.setColor((palette.accent & 0x00FFFFFF) | 0x24000000);

            mStrokePaint.setStyle(Paint.Style.STROKE);
            mStrokePaint.setStrokeWidth(GeekPanelUi.dp(context, 2f));
            mStrokePaint.setColor(palette.accent);

            mTagBgPaint.setStyle(Paint.Style.FILL);
            mTagBgPaint.setColor(palette.accent);

            mTagTextPaint.setColor(palette.onAccent);
            mTagTextPaint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 10f, context.getResources().getDisplayMetrics()));
            mTagTextPaint.setTypeface(Typeface.MONOSPACE);
        }

        void setTargetRect(@Nullable Rect rect) {
            mTargetRect = rect != null ? new Rect(rect) : null;
            invalidate();
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            super.onDraw(canvas);
            if (mTargetRect == null || mTargetRect.isEmpty()) {
                return;
            }
            int[] myLoc = new int[2];
            getLocationOnScreen(myLoc);
            RectF box = new RectF(
                    mTargetRect.left - myLoc[0],
                    mTargetRect.top - myLoc[1],
                    mTargetRect.right - myLoc[0],
                    mTargetRect.bottom - myLoc[1]
            );
            canvas.drawRect(box, mFillPaint);
            canvas.drawRect(box, mStrokePaint);

            String dim = mTargetRect.width() + "x" + mTargetRect.height();
            float textW = mTagTextPaint.measureText(dim);
            float padH = GeekPanelUi.dp(getContext(), 4);
            float tagH = GeekPanelUi.dp(getContext(), 15);
            float tagTop = Math.max(0f, box.top - tagH);
            RectF tagRect = new RectF(box.left, tagTop, box.left + textW + padH * 2, tagTop + tagH);
            canvas.drawRoundRect(tagRect, GeekPanelUi.dp(getContext(), 3), GeekPanelUi.dp(getContext(), 3), mTagBgPaint);
            Paint.FontMetrics fm = mTagTextPaint.getFontMetrics();
            float baseline = tagRect.centerY() - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(dim, tagRect.left + padH, baseline, mTagTextPaint);
        }
    }
}
