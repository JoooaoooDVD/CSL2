package com.craftstudio.cslauncher.prefs.screens;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import androidx.annotation.NonNull;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.SwitchPreferenceCompat;

import com.craftstudio.cslauncher.R;

import com.craftstudio.cslauncher.game.renderer.RendererCache;
import com.craftstudio.cslauncher.game.renderer.def.Renderers;
import com.craftstudio.cslauncher.game.renderer.extra.GLESProvider;
import com.craftstudio.cslauncher.prefs.CustomSeekBarPreference;
import com.craftstudio.cslauncher.prefs.LauncherPreferences;
import com.craftstudio.cslauncher.utils.GpuUtils;

/**
 * Fragment for any settings video related
 */
public class LauncherPreferenceVideoFragment extends LauncherPreferenceFragment {
    @Override
    protected int[] pageHeader() {
        return new int[]{R.drawable.ic_st_monitor, R.string.preference_video_title, R.string.preference_video_description};
    }

    private Boolean hasAngle = null;
    @Override
    public void onCreatePreferences(Bundle b, String str) {
        addPreferencesFromResource(R.xml.pref_video);
        int resolution = (int) (LauncherPreferences.PREF_SCALE_FACTOR * 100);

        CustomSeekBarPreference resolutionSeekbar = requirePreference("resolutionRatio",
                CustomSeekBarPreference.class);
        resolutionSeekbar.setSuffix(" %");

        // #724 bug fix
        if (resolution < 25) {
            resolutionSeekbar.setValue(100);
        } else {
            resolutionSeekbar.setValue(resolution);
        }

        // Sustained performance is only available since Nougat
        SwitchPreferenceCompat sustainedPerfSwitch = requirePreference("sustainedPerformance",
                SwitchPreferenceCompat.class);
        sustainedPerfSwitch.setVisible(Build.VERSION.SDK_INT >= Build.VERSION_CODES.N);
        sustainedPerfSwitch.setChecked(LauncherPreferences.PREF_SUSTAINED_PERFORMANCE);

        requirePreference("alternate_surface", SwitchPreferenceCompat.class).setChecked(LauncherPreferences.PREF_USE_ALTERNATE_SURFACE);
        requirePreference("force_vsync", SwitchPreferenceCompat.class).setChecked(LauncherPreferences.PREF_FORCE_VSYNC);

        Preference driverPreference = requirePreference("zinkPreferSystemDriver");
        PackageManager packageManager = driverPreference.getContext().getPackageManager();
        boolean supportsTurnip = GpuUtils.checkVulkanSupport(packageManager) && GpuUtils.getGlInfo().isAdreno();
        driverPreference.setVisible(supportsTurnip);

        // Show the bundled ANGLE switch only if the bundled ANGLE libraries are actually present
        if(hasAngle == null) {
            hasAngle = new GLESProvider.ExternalAngleProvider(requireContext()).supported();
        }
        SwitchPreferenceCompat angleSwitch = requirePreference("use_angle", SwitchPreferenceCompat.class);
        angleSwitch.setVisible(hasAngle);
        angleSwitch.setChecked(LauncherPreferences.PREF_USE_ANGLE);

        // System ANGLE is only shipped by the OS on Android 15+ (API 35)
        SwitchPreferenceCompat systemAngleSwitch = requirePreference("use_system_angle", SwitchPreferenceCompat.class);
        systemAngleSwitch.setVisible(Build.VERSION.SDK_INT >= 35);
        systemAngleSwitch.setChecked(LauncherPreferences.PREF_USE_SYSTEM_ANGLE);
        // The two ANGLE sources are mutually exclusive
        angleSwitch.setOnPreferenceChangeListener((preference, newValue) -> {
            if(Boolean.TRUE.equals(newValue)) systemAngleSwitch.setChecked(false);
            return true;
        });
        systemAngleSwitch.setOnPreferenceChangeListener((preference, newValue) -> {
            if(Boolean.TRUE.equals(newValue)) angleSwitch.setChecked(false);
            return true;
        });

        ListPreference rendererListPreference = requirePreference("renderer",
                ListPreference.class);
        RendererCache list = RendererCache.getCompatibleRenderers(getContext());
        rendererListPreference.setEntries(list.rendererDisplayNames);
        rendererListPreference.setEntryValues(list.rendererIds.toArray(new String[0]));

        setupPerformancePreferences(resolutionSeekbar, sustainedPerfSwitch, rendererListPreference);
        computeVisibility();
    }

    private void setupPerformancePreferences(CustomSeekBarPreference resolutionSeekbar,
                                             SwitchPreferenceCompat sustainedPerfSwitch,
                                             ListPreference rendererListPreference) {
        ListPreference perfProfile = findPreference(com.craftstudio.cslauncher.utils.PerformanceTuner.PREF_PROFILE);
        if (perfProfile != null) {
            perfProfile.setValue(com.craftstudio.cslauncher.utils.PerformanceTuner.activeProfile());
        }
        SwitchPreferenceCompat highRefresh = findPreference(com.craftstudio.cslauncher.utils.PerformanceTuner.PREF_HIGH_REFRESH);
        if (highRefresh != null) highRefresh.setChecked(LauncherPreferences.PREF_HIGH_REFRESH);
        SwitchPreferenceCompat noGlError = findPreference(com.craftstudio.cslauncher.utils.PerformanceTuner.PREF_NO_GL_ERROR);
        if (noGlError != null) noGlError.setChecked(LauncherPreferences.PREF_NO_GL_ERROR);
        SwitchPreferenceCompat shaderCache = findPreference(com.craftstudio.cslauncher.utils.PerformanceTuner.PREF_SHADER_CACHE);
        if (shaderCache != null) shaderCache.setChecked(LauncherPreferences.PREF_SHADER_CACHE);
        SwitchPreferenceCompat bigCore = findPreference("bigCoreAffinity");
        if (bigCore != null) bigCore.setChecked(LauncherPreferences.PREF_BIG_CORE_AFFINITY);
        SwitchPreferenceCompat glThread = findPreference(com.craftstudio.cslauncher.utils.PerformanceTuner.PREF_MESA_GLTHREAD);
        if (glThread != null) glThread.setChecked(LauncherPreferences.PREF_MESA_GLTHREAD);
        SwitchPreferenceCompat autoOptions = findPreference(com.craftstudio.cslauncher.utils.PerformanceTuner.PREF_AUTO_OPTIMIZE_MC);
        if (autoOptions != null) autoOptions.setChecked(LauncherPreferences.PREF_AUTO_OPTIMIZE_MC);

        Preference applyRecommended = findPreference("perfApplyRecommended");
        if (applyRecommended != null) {
            applyRecommended.setOnPreferenceClickListener(p -> {
                String summary = com.craftstudio.cslauncher.utils.PerformanceTuner.applyRecommended(requireContext());
                if (perfProfile != null) perfProfile.setValue(LauncherPreferences.PREF_PERF_PROFILE);
                if (highRefresh != null) highRefresh.setChecked(LauncherPreferences.PREF_HIGH_REFRESH);
                if (noGlError != null) noGlError.setChecked(LauncherPreferences.PREF_NO_GL_ERROR);
                if (shaderCache != null) shaderCache.setChecked(LauncherPreferences.PREF_SHADER_CACHE);
                if (bigCore != null) bigCore.setChecked(LauncherPreferences.PREF_BIG_CORE_AFFINITY);
                if (glThread != null) glThread.setChecked(LauncherPreferences.PREF_MESA_GLTHREAD);
                sustainedPerfSwitch.setChecked(LauncherPreferences.PREF_SUSTAINED_PERFORMANCE);
                requirePreference("alternate_surface", SwitchPreferenceCompat.class)
                        .setChecked(LauncherPreferences.PREF_USE_ALTERNATE_SURFACE);
                requirePreference("force_vsync", SwitchPreferenceCompat.class)
                        .setChecked(LauncherPreferences.PREF_FORCE_VSYNC);
                resolutionSeekbar.setValue((int) (LauncherPreferences.PREF_SCALE_FACTOR * 100));
                rendererListPreference.setValue(LauncherPreferences.PREF_RENDERER);
                computeVisibility();
                android.widget.Toast.makeText(requireContext(), summary, android.widget.Toast.LENGTH_LONG).show();
                return true;
            });
        }
    }

    @Override
    public void onDisplayPreferenceDialog(@NonNull Preference preference) {
        if ("renderer".equals(preference.getKey()) && preference instanceof ListPreference && getContext() != null) {
            ListPreference pref = (ListPreference) preference;
            CharSequence[] entries = pref.getEntries();
            CharSequence[] values = pref.getEntryValues();
            java.util.List<String> ids = new java.util.ArrayList<>();
            java.util.List<String> names = new java.util.ArrayList<>();
            for (int i = 0; i < values.length; i++) {
                ids.add(values[i].toString());
                names.add(i < entries.length ? entries[i].toString() : values[i].toString());
            }
            int selected = ids.indexOf(pref.getValue());
            new com.kdt.mcgui.RendererPickerDialog(requireContext(), ids, names, selected, null, index -> {
                if (index < 0 || index >= ids.size()) return;
                String value = ids.get(index);
                if (pref.callChangeListener(value)) pref.setValue(value);
            }).show();
            return;
        }
        super.onDisplayPreferenceDialog(preference);
    }

    @Override
    public void onResume() {
        super.onResume();
        Activity activity = getActivity();
        if(activity != null) {
            requirePreference("ignoreNotch").setVisible(LauncherPreferences.hasNotch(activity));
        }
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences p, String s) {
        super.onSharedPreferenceChanged(p, s);
        computeVisibility();
    }

    private void computeVisibility(){
        requirePreference("force_vsync", SwitchPreferenceCompat.class)
                .setVisible(LauncherPreferences.PREF_USE_ALTERNATE_SURFACE);

        boolean isMobileGluesRenderer = Renderers.MOBILEGLUES_RENDERER.equals(LauncherPreferences.PREF_RENDERER)
                || Renderers.CSGE_RENDERER.equals(LauncherPreferences.PREF_RENDERER);
        requirePreference("renderer_settings").setVisible(isMobileGluesRenderer);
    }
}
