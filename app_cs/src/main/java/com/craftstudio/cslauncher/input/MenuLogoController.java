package com.craftstudio.cslauncher.input;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

import androidx.annotation.NonNull;

import com.craftstudio.cslauncher.prefs.LauncherPreferences;

/**
 * Manages the floating transparent CS Launcher logo button used to open the in-game drawer
 * and control editor menu: resizable via Quick Settings, draggable anywhere on screen with
 * persisted position, and hideable from Control Customization.
 */
public final class MenuLogoController {
    public static final int MIN_SIZE_DP = 24;
    public static final int MAX_SIZE_DP = 96;
    public static final int DEFAULT_SIZE_DP = 44;

    private MenuLogoController() {}

    public static int dpToPx(@NonNull Context ctx, int dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }

    public static void applySize(@NonNull View logo, int sizeDp) {
        int clamped = Math.max(MIN_SIZE_DP, Math.min(MAX_SIZE_DP, sizeDp));
        int px = dpToPx(logo.getContext(), clamped);
        ViewGroup.LayoutParams lp = logo.getLayoutParams();
        if (lp != null && (lp.width != px || lp.height != px)) {
            lp.width = px;
            lp.height = px;
            logo.setLayoutParams(lp);
        }
    }

    public static void applyVisibility(@NonNull View logo, boolean isEditor, boolean hasMenuButtonOverride) {
        boolean visible = LauncherPreferences.PREF_MENU_LOGO_VISIBLE && !hasMenuButtonOverride;
        if (isEditor) {
            logo.setVisibility(View.VISIBLE);
            logo.setAlpha(LauncherPreferences.PREF_MENU_LOGO_VISIBLE ? 1f : 0.28f);
        } else {
            logo.setVisibility(visible ? View.VISIBLE : View.GONE);
            logo.setAlpha(1f);
        }
    }

    public static void applyPosition(@NonNull View logo) {
        float xFrac = LauncherPreferences.PREF_MENU_LOGO_X;
        float yFrac = LauncherPreferences.PREF_MENU_LOGO_Y;
        if (xFrac < 0f || yFrac < 0f) return;
        View parent = logo.getParent() instanceof View ? (View) logo.getParent() : null;
        if (parent == null) return;
        parent.post(() -> {
            int maxX = Math.max(0, parent.getWidth() - logo.getWidth());
            int maxY = Math.max(0, parent.getHeight() - logo.getHeight());
            if (maxX == 0 && maxY == 0) return;
            logo.setX(Math.max(0f, Math.min(maxX, xFrac * maxX)));
            logo.setY(Math.max(0f, Math.min(maxY, yFrac * maxY)));
        });
    }

    public static void resetPosition(@NonNull View logo) {
        LauncherPreferences.PREF_MENU_LOGO_X = -1f;
        LauncherPreferences.PREF_MENU_LOGO_Y = -1f;
        if (LauncherPreferences.DEFAULT_PREF != null) {
            LauncherPreferences.DEFAULT_PREF.edit()
                    .putFloat("menuLogoX", -1f)
                    .putFloat("menuLogoY", -1f)
                    .apply();
        }
        logo.setTranslationX(0f);
        logo.setTranslationY(0f);
        logo.requestLayout();
    }

    @SuppressLint("ClickableViewAccessibility")
    public static void attach(@NonNull View logo, boolean isEditor, @NonNull Runnable onTap) {
        applySize(logo, LauncherPreferences.PREF_MENU_LOGO_SIZE);
        applyVisibility(logo, isEditor, false);
        applyPosition(logo);

        final int touchSlop = ViewConfiguration.get(logo.getContext()).getScaledTouchSlop();
        logo.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY, startX, startY;
            private boolean dragging;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                View parent = v.getParent() instanceof View ? (View) v.getParent() : null;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        startX = v.getX();
                        startY = v.getY();
                        dragging = false;
                        v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).start();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = event.getRawX() - downRawX;
                        float dy = event.getRawY() - downRawY;
                        if (!dragging && (dx * dx + dy * dy) > touchSlop * touchSlop) {
                            dragging = true;
                        }
                        if (dragging && parent != null) {
                            int maxX = Math.max(0, parent.getWidth() - v.getWidth());
                            int maxY = Math.max(0, parent.getHeight() - v.getHeight());
                            float nx = Math.max(0f, Math.min(maxX, startX + dx));
                            float ny = Math.max(0f, Math.min(maxY, startY + dy));
                            v.setX(nx);
                            v.setY(ny);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                        if (dragging && parent != null) {
                            int maxX = Math.max(1, parent.getWidth() - v.getWidth());
                            int maxY = Math.max(1, parent.getHeight() - v.getHeight());
                            float fx = Math.max(0f, Math.min(1f, v.getX() / maxX));
                            float fy = Math.max(0f, Math.min(1f, v.getY() / maxY));
                            LauncherPreferences.PREF_MENU_LOGO_X = fx;
                            LauncherPreferences.PREF_MENU_LOGO_Y = fy;
                            if (LauncherPreferences.DEFAULT_PREF != null) {
                                LauncherPreferences.DEFAULT_PREF.edit()
                                        .putFloat("menuLogoX", fx)
                                        .putFloat("menuLogoY", fy)
                                        .apply();
                            }
                        } else {
                            onTap.run();
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                        return true;
                }
                return false;
            }
        });
    }
}
