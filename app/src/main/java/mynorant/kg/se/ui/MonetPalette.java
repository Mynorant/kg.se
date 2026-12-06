package mynorant.kg.se.ui;

import android.content.Context;
import android.content.res.Configuration;

import androidx.annotation.NonNull;

/**
 * Resolves Monet system dynamic colors with pure Android SDK tokens for both light and dark modes.
 */
public final class MonetPalette {
    public final boolean isDark;
    public final int background;
    public final int surface;
    public final int border;
    public final int divider;
    public final int textPrimary;
    public final int textSecondary;
    public final int accent;
    public final int onAccent;
    public final int accentContainer;
    public final int onAccentContainer;
    public final int trackOff;
    public final int thumbOff;
    public final int statusOk;
    public final int statusMuted;

    private MonetPalette(
            boolean isDark,
            int background,
            int surface,
            int border,
            int divider,
            int textPrimary,
            int textSecondary,
            int accent,
            int onAccent,
            int accentContainer,
            int onAccentContainer,
            int trackOff,
            int thumbOff,
            int statusOk,
            int statusMuted
    ) {
        this.isDark = isDark;
        this.background = background;
        this.surface = surface;
        this.border = border;
        this.divider = divider;
        this.textPrimary = textPrimary;
        this.textSecondary = textSecondary;
        this.accent = accent;
        this.onAccent = onAccent;
        this.accentContainer = accentContainer;
        this.onAccentContainer = onAccentContainer;
        this.trackOff = trackOff;
        this.thumbOff = thumbOff;
        this.statusOk = statusOk;
        this.statusMuted = statusMuted;
    }

    @NonNull
    public static MonetPalette resolve(@NonNull Context context) {
        int nightMask = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        boolean dark = nightMask == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            return new MonetPalette(
                    true,
                    safeColor(context, android.R.color.system_background_dark, 0xFF111315),
                    safeColor(context, android.R.color.system_surface_container_low_dark, 0xFF191C1E),
                    safeColor(context, android.R.color.system_outline_variant_dark, 0xFF2E3236),
                    safeColor(context, android.R.color.system_outline_variant_dark, 0xFF282C30),
                    safeColor(context, android.R.color.system_on_surface_dark, 0xFFE3E5E8),
                    safeColor(context, android.R.color.system_on_surface_variant_dark, 0xFF9AA0A6),
                    safeColor(context, android.R.color.system_primary_dark, 0xFF8AB4F8),
                    safeColor(context, android.R.color.system_on_primary_dark, 0xFF062E6F),
                    safeColor(context, android.R.color.system_primary_container_dark, 0xFF1E3A5F),
                    safeColor(context, android.R.color.system_on_primary_container_dark, 0xFFD2E3FC),
                    safeColor(context, android.R.color.system_surface_container_high_dark, 0xFF282C30),
                    safeColor(context, android.R.color.system_outline_dark, 0xFF8E918F),
                    safeColor(context, android.R.color.system_primary_dark, 0xFF8AB4F8),
                    safeColor(context, android.R.color.system_on_surface_variant_dark, 0xFF9AA0A6)
            );
        }
        return new MonetPalette(
                false,
                safeColor(context, android.R.color.system_background_light, 0xFFF4F6F8),
                safeColor(context, android.R.color.system_surface_container_lowest_light, 0xFFFFFFFF),
                safeColor(context, android.R.color.system_outline_variant_light, 0xFFD5D9DF),
                safeColor(context, android.R.color.system_outline_variant_light, 0xFFE1E4E8),
                safeColor(context, android.R.color.system_on_surface_light, 0xFF1A1C1E),
                safeColor(context, android.R.color.system_on_surface_variant_light, 0xFF5E6368),
                safeColor(context, android.R.color.system_primary_light, 0xFF1A73E8),
                safeColor(context, android.R.color.system_on_primary_light, 0xFFFFFFFF),
                safeColor(context, android.R.color.system_primary_container_light, 0xFFD2E3FC),
                safeColor(context, android.R.color.system_on_primary_container_light, 0xFF041E49),
                safeColor(context, android.R.color.system_surface_container_high_light, 0xFFE3E6EB),
                safeColor(context, android.R.color.system_outline_light, 0xFF747775),
                safeColor(context, android.R.color.system_primary_light, 0xFF1A73E8),
                safeColor(context, android.R.color.system_on_surface_variant_light, 0xFF5E6368)
        );
    }

    private static int safeColor(@NonNull Context context, int resId, int fallback) {
        try {
            return context.getColor(resId);
        } catch (Throwable ignored) {
            return fallback;
        }
    }
}
