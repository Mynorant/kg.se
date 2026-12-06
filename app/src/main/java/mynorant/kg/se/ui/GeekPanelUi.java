package mynorant.kg.se.ui;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Pure Android SDK compact geek-style UI factory (flat 5dp-radius containers, 1dp borders, 0.75dp dividers).
 * Zero external library dependencies or app R.* lookups so it can also be injected into host processes.
 */
public final class GeekPanelUi {

    private GeekPanelUi() {
    }

    public static float dp(@NonNull Context context, float value) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                context.getResources().getDisplayMetrics()
        );
    }

    public static int dpInt(@NonNull Context context, float value) {
        return Math.round(dp(context, value));
    }

    @NonNull
    public static TextView createSectionTitle(
            @NonNull Context context,
            @NonNull MonetPalette palette,
            @NonNull String title
    ) {
        TextView tv = new TextView(context);
        tv.setText(title);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTextColor(palette.textSecondary);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.topMargin = dpInt(context, 12);
        lp.bottomMargin = dpInt(context, 4);
        lp.leftMargin = dpInt(context, 2);
        tv.setLayoutParams(lp);
        return tv;
    }

    @NonNull
    public static LinearLayout createGroupContainer(
            @NonNull Context context,
            @NonNull MonetPalette palette
    ) {
        LinearLayout group = new LinearLayout(context);
        group.setOrientation(LinearLayout.VERTICAL);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(context, 5));
        bg.setColor(palette.surface);
        bg.setStroke(Math.max(1, dpInt(context, 1)), palette.border);
        group.setBackground(bg);
        group.setClipToOutline(true);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        group.setLayoutParams(lp);
        return group;
    }

    public static void addDivider(@NonNull LinearLayout container, @NonNull MonetPalette palette) {
        Context context = container.getContext();
        View divider = new View(context);
        divider.setBackgroundColor(palette.divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, dpInt(context, 0.75f))
        );
        int marginH = dpInt(context, 12);
        lp.leftMargin = marginH;
        lp.rightMargin = marginH;
        divider.setLayoutParams(lp);
        container.addView(divider);
    }

    @NonNull
    public static Switch addSwitchRow(
            @NonNull LinearLayout container,
            @NonNull MonetPalette palette,
            @NonNull String label,
            boolean checked,
            @Nullable CompoundButton.OnCheckedChangeListener listener
    ) {
        Context context = container.getContext();
        LinearLayout row = createRowLayout(context, 9);

        TextView titleView = createRowLabel(context, palette, label);
        row.addView(titleView);

        Switch sw = new Switch(context);
        sw.setTextOff("");
        sw.setTextOn("");
        sw.setShowText(false);
        sw.setSwitchMinWidth(dpInt(context, 40));
        sw.setThumbDrawable(buildThumbDrawable(context, palette));
        sw.setTrackDrawable(buildTrackDrawable(context, palette));
        sw.setChecked(checked);
        if (listener != null) {
            sw.setOnCheckedChangeListener(listener);
        }
        row.addView(sw);

        row.setClickable(true);
        row.setFocusable(true);
        row.setBackground(buildRowRipple(palette));
        row.setOnClickListener(v -> sw.toggle());

        container.addView(row);
        return sw;
    }

    @NonNull
    public static TextView addStatusRow(
            @NonNull LinearLayout container,
            @NonNull MonetPalette palette,
            @NonNull String label,
            @NonNull String value,
            boolean active
    ) {
        Context context = container.getContext();
        LinearLayout row = createRowLayout(context, 9);

        TextView titleView = new TextView(context);
        titleView.setText(label);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        titleView.setTextColor(palette.textPrimary);
        titleView.setSingleLine(true);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        titleLp.rightMargin = dpInt(context, 12);
        titleView.setLayoutParams(titleLp);
        row.addView(titleView);

        TextView valueView = new TextView(context);
        valueView.setText(value);
        valueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        valueView.setTypeface(Typeface.MONOSPACE);
        valueView.setTextColor(active ? palette.statusOk : palette.statusMuted);
        valueView.setGravity(Gravity.END);
        valueView.setMaxLines(2);
        valueView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams valueLp = new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
        );
        valueView.setLayoutParams(valueLp);
        row.addView(valueView);

        container.addView(row);
        return valueView;
    }

    @NonNull
    public static TextView addActionRow(
            @NonNull LinearLayout container,
            @NonNull MonetPalette palette,
            @NonNull String label,
            @NonNull String buttonText,
            @NonNull View.OnClickListener onClick
    ) {
        Context context = container.getContext();
        LinearLayout row = createRowLayout(context, 8);

        TextView titleView = createRowLabel(context, palette, label);
        row.addView(titleView);

        TextView button = createActionButton(context, palette, buttonText, true, onClick);
        row.addView(button);
        container.addView(row);
        return button;
    }

    @NonNull
    public static TextView[] addDualActionRow(
            @NonNull LinearLayout container,
            @NonNull MonetPalette palette,
            @NonNull String label,
            @NonNull String firstText,
            @NonNull View.OnClickListener onFirstClick,
            @NonNull String secondText,
            @NonNull View.OnClickListener onSecondClick
    ) {
        Context context = container.getContext();
        LinearLayout row = createRowLayout(context, 8);

        TextView titleView = createRowLabel(context, palette, label);
        row.addView(titleView);

        TextView firstBtn = createActionButton(context, palette, firstText, false, onFirstClick);
        LinearLayout.LayoutParams firstLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        firstLp.rightMargin = dpInt(context, 6);
        firstBtn.setLayoutParams(firstLp);
        row.addView(firstBtn);

        TextView secondBtn = createActionButton(context, palette, secondText, true, onSecondClick);
        row.addView(secondBtn);

        container.addView(row);
        return new TextView[]{firstBtn, secondBtn};
    }

    @NonNull
    public static TextView addLinkRow(
            @NonNull LinearLayout container,
            @NonNull MonetPalette palette,
            @NonNull String label,
            @NonNull String linkText,
            @NonNull View.OnClickListener onClick
    ) {
        Context context = container.getContext();
        LinearLayout row = createRowLayout(context, 9);

        TextView titleView = new TextView(context);
        titleView.setText(label);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        titleView.setTextColor(palette.textPrimary);
        titleView.setSingleLine(true);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        titleLp.rightMargin = dpInt(context, 12);
        titleView.setLayoutParams(titleLp);
        row.addView(titleView);

        TextView valueView = new TextView(context);
        valueView.setText(linkText);
        valueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        valueView.setTypeface(Typeface.MONOSPACE);
        valueView.setTextColor(palette.accent);
        valueView.setGravity(Gravity.END);
        valueView.setSingleLine(true);
        valueView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        valueView.setLayoutParams(new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
        ));
        row.addView(valueView);

        row.setClickable(true);
        row.setFocusable(true);
        row.setBackground(buildRowRipple(palette));
        row.setOnClickListener(onClick);

        container.addView(row);
        return valueView;
    }

    public static void showConfirmDialog(
            @NonNull Context context,
            @NonNull MonetPalette palette,
            @NonNull String message,
            @NonNull String confirmText,
            @NonNull Runnable onConfirm
    ) {
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setShape(GradientDrawable.RECTANGLE);
        cardBg.setCornerRadius(dp(context, 5));
        cardBg.setColor(palette.surface);
        cardBg.setStroke(Math.max(1, dpInt(context, 1)), palette.border);
        card.setBackground(cardBg);
        card.setClipToOutline(true);

        TextView msgTv = new TextView(context);
        msgTv.setText(message);
        msgTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        msgTv.setTextColor(palette.textPrimary);
        msgTv.setTypeface(Typeface.DEFAULT_BOLD);
        msgTv.setPadding(dpInt(context, 16), dpInt(context, 14), dpInt(context, 16), dpInt(context, 14));
        card.addView(msgTv);

        View divider = new View(context);
        divider.setBackgroundColor(palette.divider);
        divider.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, dpInt(context, 0.75f))
        ));
        card.addView(divider);

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        actions.setPadding(dpInt(context, 12), dpInt(context, 10), dpInt(context, 12), dpInt(context, 10));

        TextView cancelBtn = createActionButton(context, palette, "取消", false, v -> dialog.dismiss());
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        cancelLp.rightMargin = dpInt(context, 8);
        cancelBtn.setLayoutParams(cancelLp);
        actions.addView(cancelBtn);

        TextView okBtn = createActionButton(context, palette, confirmText, true, v -> {
            dialog.dismiss();
            onConfirm.run();
        });
        actions.addView(okBtn);
        card.addView(actions);

        int widthPx = Math.min(
                dpInt(context, 288),
                Math.round(context.getResources().getDisplayMetrics().widthPixels * 0.84f)
        );
        dialog.setContentView(card, new ViewGroup.LayoutParams(
                widthPx,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(0x00000000));
            window.setLayout(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
    }

    @NonNull
    private static TextView createActionButton(
            @NonNull Context context,
            @NonNull MonetPalette palette,
            @NonNull String buttonText,
            boolean accentStyle,
            @NonNull View.OnClickListener onClick
    ) {
        TextView button = new TextView(context);
        button.setText(buttonText);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setTextColor(accentStyle ? palette.onAccentContainer : palette.textPrimary);
        button.setSingleLine(true);
        int padH = dpInt(context, 12);
        int padV = dpInt(context, 5);
        button.setPadding(padH, padV, padH, padV);

        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setShape(GradientDrawable.RECTANGLE);
        btnBg.setCornerRadius(dp(context, 4));
        btnBg.setColor(accentStyle ? palette.accentContainer : palette.background);
        btnBg.setStroke(Math.max(1, dpInt(context, 1)), palette.border);

        GradientDrawable btnMask = new GradientDrawable();
        btnMask.setShape(GradientDrawable.RECTANGLE);
        btnMask.setCornerRadius(dp(context, 4));
        btnMask.setColor(0xFFFFFFFF);

        RippleDrawable ripple = new RippleDrawable(
                ColorStateList.valueOf((palette.accent & 0x00FFFFFF) | 0x33000000),
                btnBg,
                btnMask
        );
        button.setBackground(ripple);
        button.setClickable(true);
        button.setFocusable(true);
        button.setOnClickListener(onClick);
        return button;
    }

    @NonNull
    private static LinearLayout createRowLayout(@NonNull Context context, float verticalDp) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int padH = dpInt(context, 12);
        int padV = dpInt(context, verticalDp);
        row.setPadding(padH, padV, padH, padV);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        return row;
    }

    @NonNull
    private static TextView createRowLabel(
            @NonNull Context context,
            @NonNull MonetPalette palette,
            @NonNull String label
    ) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tv.setTextColor(palette.textPrimary);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
        );
        lp.rightMargin = dpInt(context, 12);
        tv.setLayoutParams(lp);
        return tv;
    }

    @NonNull
    private static RippleDrawable buildRowRipple(@NonNull MonetPalette palette) {
        int rippleColor = (palette.accent & 0x00FFFFFF) | 0x1F000000;
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), null, mask);
    }

    @NonNull
    private static StateListDrawable buildTrackDrawable(
            @NonNull Context context,
            @NonNull MonetPalette palette
    ) {
        int width = dpInt(context, 40);
        int height = dpInt(context, 22);
        float radius = dp(context, 11);

        GradientDrawable checked = new GradientDrawable();
        checked.setShape(GradientDrawable.RECTANGLE);
        checked.setCornerRadius(radius);
        checked.setColor(palette.accent);
        checked.setSize(width, height);

        GradientDrawable unchecked = new GradientDrawable();
        unchecked.setShape(GradientDrawable.RECTANGLE);
        unchecked.setCornerRadius(radius);
        unchecked.setColor(palette.trackOff);
        unchecked.setStroke(Math.max(1, dpInt(context, 1)), palette.border);
        unchecked.setSize(width, height);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_checked}, checked);
        states.addState(new int[]{}, unchecked);
        return states;
    }

    @NonNull
    private static StateListDrawable buildThumbDrawable(
            @NonNull Context context,
            @NonNull MonetPalette palette
    ) {
        int sizeOn = dpInt(context, 16);
        int insetOn = dpInt(context, 3);
        GradientDrawable checked = new GradientDrawable();
        checked.setShape(GradientDrawable.OVAL);
        checked.setColor(palette.onAccent);
        checked.setSize(sizeOn + insetOn * 2, sizeOn + insetOn * 2);
        checked.setStroke(insetOn, 0x00000000);

        int sizeOff = dpInt(context, 14);
        int insetOff = dpInt(context, 4);
        GradientDrawable unchecked = new GradientDrawable();
        unchecked.setShape(GradientDrawable.OVAL);
        unchecked.setColor(palette.thumbOff);
        unchecked.setSize(sizeOff + insetOff * 2, sizeOff + insetOff * 2);
        unchecked.setStroke(insetOff, 0x00000000);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_checked}, checked);
        states.addState(new int[]{}, unchecked);
        return states;
    }
}
