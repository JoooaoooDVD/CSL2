package com.craftstudio.cslauncher.input;

import android.app.Activity;
import android.content.Context;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.Tools;
import com.craftstudio.cslauncher.prefs.LauncherPreferences;
import com.craftstudio.cslauncher.prefs.SettingsPopup;

import java.io.File;
import java.io.IOException;

/**
 * Lets players pick between Classic Normal Default controls and Bedrock-style controls (with
 * joystick and custom icons) on first visit to Control Customization, and anytime from the
 * editor menu.
 */
public final class ControlPresetPicker {
    public static final String PREF_CHOSEN = "ctrlPresetChosen";
    public static final String PREF_PRESET = "ctrlPreset";
    public static final String PRESET_NORMAL = "normal";
    public static final String PRESET_BEDROCK = "bedrock";

    private ControlPresetPicker() {}

    public static boolean hasChosen(@NonNull Context ctx) {
        return LauncherPreferences.DEFAULT_PREF != null
                && LauncherPreferences.DEFAULT_PREF.getBoolean(PREF_CHOSEN, false);
    }

    public static boolean isBedrock(@NonNull Context ctx) {
        return LauncherPreferences.DEFAULT_PREF != null
                && PRESET_BEDROCK.equals(LauncherPreferences.DEFAULT_PREF.getString(PREF_PRESET, PRESET_NORMAL));
    }

    public static boolean applyPreset(@NonNull Context ctx, boolean bedrock) {
        String assetName = bedrock ? "default_bedrock.json" : "default_normal.json";
        try {
            Tools.copyAssetFile(ctx.getAssets(), assetName, new File(Tools.CTRLDEF_FILE), true);
            LauncherPreferences.PREF_DEFAULTCTRL_PATH = Tools.CTRLDEF_FILE;
            if (LauncherPreferences.DEFAULT_PREF != null) {
                LauncherPreferences.DEFAULT_PREF.edit()
                        .putBoolean(PREF_CHOSEN, true)
                        .putString(PREF_PRESET, bedrock ? PRESET_BEDROCK : PRESET_NORMAL)
                        .putString("defaultCtrl", Tools.CTRLDEF_FILE)
                        .apply();
            }
            return true;
        } catch (IOException e) {
            Toast.makeText(ctx, "Failed to apply control preset: " + e.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    public static void showPicker(@NonNull Activity activity, @Nullable Runnable onApplied) {
        String[] choices = new String[]{
                activity.getString(R.string.ctrl_preset_normal),
                activity.getString(R.string.ctrl_preset_bedrock)
        };
        int checked = isBedrock(activity) ? 1 : 0;
        new SettingsPopup(activity)
                .title(activity.getString(R.string.ctrl_preset_title))
                .subtitle(activity.getString(R.string.ctrl_preset_subtitle))
                .icon(ContextCompat.getDrawable(activity, R.drawable.ic_dock_controls))
                .singleChoice(choices, checked, idx -> {
                    boolean bedrock = (idx == 1);
                    if (applyPreset(activity, bedrock)) {
                        Toast.makeText(activity,
                                bedrock ? R.string.ctrl_preset_applied_bedrock : R.string.ctrl_preset_applied_normal,
                                Toast.LENGTH_SHORT).show();
                        if (onApplied != null) onApplied.run();
                    }
                })
                .negative(android.R.string.cancel, () -> {
                    if (!hasChosen(activity) && LauncherPreferences.DEFAULT_PREF != null) {
                        LauncherPreferences.DEFAULT_PREF.edit().putBoolean(PREF_CHOSEN, true).apply();
                    }
                })
                .show();
    }

    public static void showIfFirstTime(@NonNull Activity activity, @Nullable Runnable onApplied) {
        if (hasChosen(activity)) return;
        showPicker(activity, onApplied);
    }
}
