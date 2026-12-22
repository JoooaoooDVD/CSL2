package com.craftstudio.cslauncher.prefs.screens;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.Manifest;
import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.preference.Preference;

import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.prefs.SettingsPopup;

import com.craftstudio.cslauncher.LauncherActivity;
import com.craftstudio.cslauncher.CSLauncherApplication;
import com.craftstudio.cslauncher.Tools;
import com.craftstudio.cslauncher.progresskeeper.ProgressKeeper;
import com.craftstudio.cslauncher.tasks.DataMigrator;

import org.apache.commons.io.FileUtils;

import java.io.File;
import java.io.IOException;

public class LauncherPreferenceMiscellaneousFragment extends LauncherPreferenceFragment {
    @Override
    protected int[] pageHeader() {
        return new int[]{R.drawable.ic_pe_cube, R.string.preference_misc_title, R.string.preference_misc_description};
    }


    private final ActivityResultLauncher<Uri> mMigrateLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocumentTree(), (uri) -> {
                if(uri != null) {
                    new com.craftstudio.cslauncher.prefs.SettingsPopup(getLauncherActivity())
                            .title(R.string.migration_progress_warning_title)
                            .icon(androidx.core.content.ContextCompat.getDrawable(getLauncherActivity(), R.drawable.ic_px_data_import))
                            .message(R.string.migration_progress_warning_summary)
                            .positive(android.R.string.ok, () -> new DataMigrator(getLauncherActivity(), uri).migrateData())
                            .negative(android.R.string.cancel, null)
                            .show();
                }
            }
    );

    @Override
    public void onCreatePreferences(Bundle b, String str) {
        mVisibilityUpdater = this::updateVisibility;
        addPreferencesFromResource(R.xml.pref_misc);
        Preference importPreference = requirePreference("runDataMigration");
        importPreference.setOnPreferenceClickListener(preference -> {
            if(ProgressKeeper.getTaskCount() > 0) {
                Toast.makeText(getContext(), R.string.tasks_ongoing, Toast.LENGTH_SHORT).show();
                return true;
            }
            mMigrateLauncher.launch(null);
            return true;
        });
        setupCacheClearPreference();
        setupMicrophoneRequestPreference();
        setupDiscordPreferences();
        setupExternalMediaBridgePreferences();
        requirePreference("tutorialCenter").setOnPreferenceClickListener(preference -> {
            androidx.fragment.app.FragmentActivity activity = getActivity();
            if (activity != null) com.craftstudio.cslauncher.tutorial.TutorialCenterFragment.open(activity);
            return true;
        });
        updateVisibility();
    }

    private void setupDiscordPreferences() {
        Preference preview = requirePreference("discordPreview");
        preview.setOnPreferenceClickListener(preference -> {
            com.craftstudio.cslauncher.discord.CSDiscordRpcSheet.show(requireActivity());
            return true;
        });
        Preference enabled = findPreference(com.craftstudio.cslauncher.discord.DiscordPresenceManager.PREF_ENABLED);
        if (enabled != null) {
            enabled.setOnPreferenceChangeListener((preference, newValue) -> {
                boolean on = Boolean.TRUE.equals(newValue);
                com.craftstudio.cslauncher.discord.DiscordPresenceManager.getInstance(requireContext()).setEnabled(on);
                return true;
            });
        }
    }

    private void setupExternalMediaBridgePreferences() {
        androidx.preference.SwitchPreferenceCompat toggle = findPreference(
                com.craftstudio.cslauncher.media.CsMediaBridgeService.PREF_ENABLED);
        Preference accessBtn = findPreference("externalMediaAccess");
        boolean supported = com.craftstudio.cslauncher.media.CsMediaBridgeService.isSupported();
        if (toggle != null) {
            toggle.setVisible(supported);
            toggle.setOnPreferenceChangeListener((preference, newValue) -> {
                boolean wantOn = Boolean.TRUE.equals(newValue);
                if (!wantOn) {
                    com.craftstudio.cslauncher.media.CsMediaBridgeService.stop(requireContext());
                    if (accessBtn != null) accessBtn.setVisible(false);
                    return true;
                }
                boolean hasAccess = com.craftstudio.cslauncher.media.CsMediaBridgeService.hasNotificationAccess(requireContext());
                new SettingsPopup(requireContext())
                        .title(R.string.media_bridge_consent_title)
                        .icon(androidx.core.content.ContextCompat.getDrawable(requireContext(), R.drawable.ic_cs_sound))
                        .message(R.string.media_bridge_consent_body)
                        .positive(hasAccess ? R.string.media_bridge_consent_enable : R.string.media_bridge_consent_enable_settings, () -> {
                            toggle.setChecked(true);
                            if (accessBtn != null) {
                                accessBtn.setVisible(!com.craftstudio.cslauncher.media.CsMediaBridgeService.hasNotificationAccess(requireContext()));
                            }
                            if (!com.craftstudio.cslauncher.media.CsMediaBridgeService.hasNotificationAccess(requireContext())) {
                                com.craftstudio.cslauncher.media.CsMediaBridgeService.openNotificationAccessSettings(requireContext());
                            }
                        })
                        .negative(android.R.string.cancel, null)
                        .show();
                return false;
            });
        }
        if (accessBtn != null) {
            accessBtn.setOnPreferenceClickListener(p -> {
                com.craftstudio.cslauncher.media.CsMediaBridgeService.openNotificationAccessSettings(requireContext());
                return true;
            });
        }
        updateExternalMediaAccessVisibility();
    }

    private void updateExternalMediaAccessVisibility() {
        Preference accessBtn = findPreference("externalMediaAccess");
        androidx.preference.SwitchPreferenceCompat toggle = findPreference(
                com.craftstudio.cslauncher.media.CsMediaBridgeService.PREF_ENABLED);
        if (accessBtn == null) return;
        boolean supported = com.craftstudio.cslauncher.media.CsMediaBridgeService.isSupported();
        boolean optedIn = toggle != null && toggle.isChecked();
        boolean hasAccess = com.craftstudio.cslauncher.media.CsMediaBridgeService.hasNotificationAccess(requireContext());
        accessBtn.setVisible(supported && optedIn && !hasAccess);
    }

    private void updateVisibility(){
        requirePreference("microphoneAccessRequest").setVisible(!getLauncherActivity().checkForPermissionRationale(33, Manifest.permission.RECORD_AUDIO));

        requirePreference("clearMetadataCache").setVisible(new File(Tools.DIR_CACHE, "string_cache").exists());
    }

    private void setupMicrophoneRequestPreference() {
        Preference mRequestMicrophonePermissionPreference = requirePreference("microphoneAccessRequest");
        Activity activity = getActivity();
        if(activity instanceof LauncherActivity) {
            mRequestMicrophonePermissionPreference.setOnPreferenceClickListener(preference -> {
                ((LauncherActivity) activity).askForPermission(23, Manifest.permission.RECORD_AUDIO);
                return true;
            });
        } else {
            mRequestMicrophonePermissionPreference.setVisible(false);
        }
    }
    private void setupCacheClearPreference() {
        Preference clearPreference = requirePreference("clearMetadataCache");
        clearPreference.setOnPreferenceClickListener(preference -> {
            if(ProgressKeeper.getTaskCount() > 0) {
                Toast.makeText(getContext(), R.string.tasks_ongoing, Toast.LENGTH_SHORT).show();
                return true;
            }
            CSLauncherApplication.sExecutorService.submit(() -> {
                try {
                    FileUtils.deleteDirectory(new File(Tools.DIR_CACHE, "string_cache"));
                } catch (IOException e) {
                    Tools.showErrorRemote(getLauncherActivity(), R.string.preference_metadata_clear_fail, e);
                    return;
                }
                Tools.runOnUiThread(() -> {
                    Toast.makeText(getLauncherActivity(), R.string.preference_metadata_clear_complete, Toast.LENGTH_LONG).show();
                    updateVisibility();
                });
            });
            return true;
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        updateExternalMediaAccessVisibility();
    }
}
