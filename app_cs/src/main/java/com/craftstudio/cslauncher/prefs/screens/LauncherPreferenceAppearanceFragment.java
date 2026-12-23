package com.craftstudio.cslauncher.prefs.screens;

import android.os.Bundle;

import androidx.preference.ListPreference;
import androidx.preference.MultiSelectListPreference;
import androidx.preference.Preference;

import com.craftstudio.cslauncher.utils.AnimationManager;
import com.craftstudio.cslauncher.utils.ThemeManager;

import java.util.HashSet;
import java.util.Set;

import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.CSLauncherApplication;
import com.craftstudio.cslauncher.LauncherActivity;
import com.craftstudio.cslauncher.prefs.CustomSeekBarPreference;
import com.craftstudio.cslauncher.utils.LauncherBackground;

/**
 * Theme, color, orientation and animation settings of the launcher.
 */
public class LauncherPreferenceAppearanceFragment extends LauncherPreferenceFragment {
    @Override
    protected int[] pageHeader() {
        return new int[]{R.drawable.ic_pe_image, R.string.preference_appearance_title, R.string.preference_appearance_description};
    }


    private final androidx.activity.result.ActivityResultLauncher<String[]> mBgPicker =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null || getContext() == null) return;
                final android.content.Context ctx = requireContext().getApplicationContext();
                CSLauncherApplication.sExecutorService.execute(() -> {
                    boolean ok = LauncherBackground.setFromUri(ctx, uri);
                    if (!isAdded()) return;
                    requireActivity().runOnUiThread(() -> {
                        if (!isAdded()) return;
                        android.widget.Toast.makeText(requireContext(),
                                ok ? R.string.custom_bg_saved : R.string.custom_bg_failed,
                                android.widget.Toast.LENGTH_SHORT).show();
                        refreshBackgroundUI();
                    });
                });
            });

    @Override
    public void onCreatePreferences(Bundle b, String str) {
        addPreferencesFromResource(R.xml.pref_appearance);
        setupCustomColorVisibility();
        setupAnimationPreference();
        setupCustomBackgroundPreferences();
    }

    private void setupCustomBackgroundPreferences() {
        Preference pick = findPreference("custom_bg_pick");
        Preference remove = findPreference("custom_bg_remove");
        CustomSeekBarPreference dim = findPreference("customBgDim");
        CustomSeekBarPreference glass = findPreference("customBgGlassAlpha");
        if (dim != null) {
            dim.setSuffix(" %");
            dim.setValue(com.craftstudio.cslauncher.prefs.LauncherPreferences.PREF_BG_DIM);
            dim.setOnPreferenceChangeListener((p, v) -> {
                if (v instanceof Integer && getActivity() instanceof LauncherActivity) {
                    int val = (Integer) v;
                    com.craftstudio.cslauncher.prefs.LauncherPreferences.PREF_BG_DIM = val;
                    p.getSharedPreferences().edit().putInt("customBgDim", val).apply();
                    ((LauncherActivity) getActivity()).refreshGlobalBackground();
                }
                return true;
            });
        }
        if (glass != null) {
            glass.setSuffix(" %");
            glass.setValue(com.craftstudio.cslauncher.prefs.LauncherPreferences.PREF_GLASS_ALPHA);
            glass.setOnPreferenceChangeListener((p, v) -> {
                if (v instanceof Integer && getActivity() instanceof LauncherActivity) {
                    int val = (Integer) v;
                    com.craftstudio.cslauncher.prefs.LauncherPreferences.PREF_GLASS_ALPHA = val;
                    p.getSharedPreferences().edit().putInt("customBgGlassAlpha", val).apply();
                    ((LauncherActivity) getActivity()).refreshGlobalBackground();
                }
                return true;
            });
        }
        if (pick != null) {
            pick.setOnPreferenceClickListener(p -> {
                mBgPicker.launch(new String[]{"image/*", "video/*"});
                return true;
            });
        }
        if (remove != null) {
            remove.setOnPreferenceClickListener(p -> {
                LauncherBackground.remove(requireContext());
                android.widget.Toast.makeText(requireContext(), R.string.custom_bg_removed, android.widget.Toast.LENGTH_SHORT).show();
                refreshBackgroundUI();
                return true;
            });
        }
        refreshBackgroundUI();
    }

    private void refreshBackgroundUI() {
        if (!isAdded() || getContext() == null) return;
        boolean hasBg = LauncherBackground.isGlassActive(requireContext());
        Preference remove = findPreference("custom_bg_remove");
        Preference dim = findPreference("customBgDim");
        Preference glass = findPreference("customBgGlassAlpha");
        if (remove != null) remove.setVisible(hasBg);
        if (dim != null) dim.setVisible(hasBg);
        if (glass != null) glass.setVisible(hasBg);
        if (getActivity() instanceof LauncherActivity) {
            ((LauncherActivity) getActivity()).refreshGlobalBackground();
        }
    }

    /** The custom color is only relevant, and only shown, when the custom color source is selected */
    private void setupCustomColorVisibility() {
        ListPreference sourcePreference = requirePreference(ThemeManager.PREF_COLOR_SOURCE, ListPreference.class);
        Preference customColorPreference = requirePreference(ThemeManager.PREF_CUSTOM_COLOR);
        customColorPreference.setVisible(ThemeManager.SOURCE_CUSTOM.equals(sourcePreference.getValue()));
        sourcePreference.setOnPreferenceChangeListener((preference, newValue) -> {
            customColorPreference.setVisible(ThemeManager.SOURCE_CUSTOM.equals(newValue));
            return true;
        });
    }

    private void setupAnimationPreference() {
        MultiSelectListPreference animationPreference =
                requirePreference(AnimationManager.PREF_TYPES, MultiSelectListPreference.class);

        // "None" excludes every other type: picking it clears the rest, picking anything else clears it
        animationPreference.setOnPreferenceChangeListener((preference, newValue) -> {
            @SuppressWarnings("unchecked")
            Set<String> selected = new HashSet<>((Set<String>) newValue);
            if (selected.contains(AnimationManager.TYPE_NONE) && selected.size() > 1) {
                Set<String> previous = ((MultiSelectListPreference) preference).getValues();
                if (previous.contains(AnimationManager.TYPE_NONE)) {
                    selected.remove(AnimationManager.TYPE_NONE);
                } else {
                    selected.clear();
                    selected.add(AnimationManager.TYPE_NONE);
                }
                ((MultiSelectListPreference) preference).setValues(selected);
                return false;
            }
            return true;
        });

        animationPreference.setSummaryProvider((Preference.SummaryProvider<MultiSelectListPreference>) preference -> {
            Set<String> values = preference.getValues();
            CharSequence[] entries = preference.getEntries();
            CharSequence[] entryValues = preference.getEntryValues();
            if (values.isEmpty() || values.contains(AnimationManager.TYPE_NONE)) return entries[0];
            StringBuilder summary = new StringBuilder();
            for (int i = 0; i < entryValues.length; i++) {
                if (!values.contains(entryValues[i].toString())) continue;
                if (summary.length() > 0) summary.append(", ");
                summary.append(entries[i]);
            }
            return summary.toString();
        });
    }
}
