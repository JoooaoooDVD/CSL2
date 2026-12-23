package com.craftstudio.cslauncher.input;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

import androidx.annotation.NonNull;

import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.Tools;
import com.craftstudio.cslauncher.prefs.LauncherPreferences;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Manages the floating transparent CS Launcher logo button used to open the in-game drawer
 * and control editor menu: resizable via Quick Settings, draggable anywhere on screen with
 * cross-process file-backed persistence (never resets between :launcher and :game), and
 * hideable from Control Customization.
 *
 * <p>Default position is slightly left of top-center ({@code x=0.34, y=0.03}).
 */
public final class MenuLogoController {
    public static final int MIN_SIZE_DP = 24;
    public static final int MAX_SIZE_DP = 96;
    public static final int DEFAULT_SIZE_DP = 44;
    public static final float DEFAULT_X_FRAC = 0.34f;
    public static final float DEFAULT_Y_FRAC = 0.03f;

    private static final String STATE_FILE = "menu_logo.cfg";

    private MenuLogoController() {}

    private static File stateFile() {
        return new File(Tools.DIR_DATA, STATE_FILE);
    }

    /** Loads the latest persisted position/size/visibility from disk (safe across :launcher and :game). */
    public static void loadState() {
        File f = stateFile();
        if (!f.isFile()) return;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) Math.min(256, f.length())];
            int n = in.read(buf);
            if (n <= 0) return;
            String[] parts = new String(buf, 0, n, StandardCharsets.UTF_8).trim().split(",");
            if (parts.length >= 2) {
                float x = Float.parseFloat(parts[0]);
                float y = Float.parseFloat(parts[1]);
                if (!Float.isNaN(x) && !Float.isNaN(y)) {
                    LauncherPreferences.PREF_MENU_LOGO_X = x;
                    LauncherPreferences.PREF_MENU_LOGO_Y = y;
                }
            }
            if (parts.length >= 3) {
                int sz = Integer.parseInt(parts[2]);
                LauncherPreferences.PREF_MENU_LOGO_SIZE = Math.max(MIN_SIZE_DP, Math.min(MAX_SIZE_DP, sz));
            }
            if (parts.length >= 4) {
                LauncherPreferences.PREF_MENU_LOGO_VISIBLE = "1".equals(parts[3]) || "true".equalsIgnoreCase(parts[3]);
            }
        } catch (Throwable ignored) {}
    }

    /** Saves current logo state both to disk (instant cross-process visibility) and SharedPreferences. */
    public static void saveState() {
        float x = LauncherPreferences.PREF_MENU_LOGO_X;
        float y = LauncherPreferences.PREF_MENU_LOGO_Y;
        int sz = Math.max(MIN_SIZE_DP, Math.min(MAX_SIZE_DP, LauncherPreferences.PREF_MENU_LOGO_SIZE));
        boolean vis = LauncherPreferences.PREF_MENU_LOGO_VISIBLE;
        try {
            File f = stateFile();
            if (f.getParentFile() != null) //noinspection ResultOfMethodCallIgnored
                f.getParentFile().mkdirs();
            String data = String.format(Locale.US, "%.5f,%.5f,%d,%d", x, y, sz, vis ? 1 : 0);
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(data.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {}
        if (LauncherPreferences.DEFAULT_PREF != null) {
            LauncherPreferences.DEFAULT_PREF.edit()
                    .putFloat("menuLogoX", x)
                    .putFloat("menuLogoY", y)
                    .putInt("menuLogoSize", sz)
                    .putBoolean("menuLogoVisible", vis)
                    .apply();
        }
    }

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
        loadState();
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
        loadState();
        View parent = logo.getParent() instanceof View ? (View) logo.getParent() : null;
        if (parent == null) return;
        Runnable place = () -> {
            int pw = parent.getWidth();
            int ph = parent.getHeight();
            int vw = logo.getWidth();
            int vh = logo.getHeight();
            if (pw <= 0 || ph <= 0 || vw <= 0 || vh <= 0) return;
            float xFrac = LauncherPreferences.PREF_MENU_LOGO_X;
            float yFrac = LauncherPreferences.PREF_MENU_LOGO_Y;
            if (xFrac < 0f || yFrac < 0f) {
                xFrac = DEFAULT_X_FRAC;
                yFrac = DEFAULT_Y_FRAC;
            }
            int maxX = Math.max(0, pw - vw);
            int maxY = Math.max(0, ph - vh);
            logo.setX(Math.max(0f, Math.min(maxX, xFrac * maxX)));
            logo.setY(Math.max(0f, Math.min(maxY, yFrac * maxY)));
        };
        parent.post(place);
        if (logo.getTag(R.id.drawer_button) == null) {
            View.OnLayoutChangeListener listener = (v, l, t, r, b, ol, ot, or, ob) -> {
                if ((r - l) != (or - ol) || (b - t) != (ob - ot)) {
                    place.run();
                }
            };
            parent.addOnLayoutChangeListener(listener);
            logo.setTag(R.id.drawer_button, listener);
        }
    }

    public static void resetPosition(@NonNull View logo) {
        LauncherPreferences.PREF_MENU_LOGO_X = DEFAULT_X_FRAC;
        LauncherPreferences.PREF_MENU_LOGO_Y = DEFAULT_Y_FRAC;
        saveState();
        applyPosition(logo);
    }

    @SuppressLint("ClickableViewAccessibility")
    public static void attach(@NonNull View logo, boolean isEditor, @NonNull Runnable onTap) {
        loadState();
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
                            v.setX(Math.max(0f, Math.min(maxX, startX + dx)));
                            v.setY(Math.max(0f, Math.min(maxY, startY + dy)));
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                        if (dragging && parent != null) {
                            int maxX = Math.max(1, parent.getWidth() - v.getWidth());
                            int maxY = Math.max(1, parent.getHeight() - v.getHeight());
                            LauncherPreferences.PREF_MENU_LOGO_X = Math.max(0f, Math.min(1f, v.getX() / maxX));
                            LauncherPreferences.PREF_MENU_LOGO_Y = Math.max(0f, Math.min(1f, v.getY() / maxY));
                            saveState();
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
