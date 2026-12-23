package com.craftstudio.cslauncher;

import com.craftstudio.cslauncher.utils.AnimationManager;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import static android.content.res.Configuration.ORIENTATION_LANDSCAPE;
import static android.content.res.Configuration.ORIENTATION_PORTRAIT;
import android.Manifest;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.system.Os;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.PopupMenu;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.craftstudio.cslauncher.utils.storage.StorageRoot;
import androidx.appcompat.app.AlertDialog;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentContainerView;
import androidx.fragment.app.FragmentManager;

import com.kdt.mcgui.ProgressLayout;

import com.craftstudio.cslauncher.authenticator.accounts.Account;
import com.craftstudio.cslauncher.authenticator.accounts.Accounts;
import com.craftstudio.cslauncher.extra.ExtraConstants;
import com.craftstudio.cslauncher.extra.ExtraCore;
import com.craftstudio.cslauncher.extra.ExtraListener;
import com.craftstudio.cslauncher.fragments.GamepadMapperFragment;
import com.craftstudio.cslauncher.fragments.MainMenuFragment;
import com.craftstudio.cslauncher.fragments.MicrosoftLoginFragment;
import com.craftstudio.cslauncher.fragments.SelectAuthFragment;
import com.craftstudio.cslauncher.fragments.SettingsHostFragment;
import com.craftstudio.cslauncher.instances.Instance;
import com.craftstudio.cslauncher.instances.InstanceInstaller;
import com.craftstudio.cslauncher.instances.Instances;
import com.craftstudio.cslauncher.utils.lifecycle.ContextAwareDoneListener;
import com.craftstudio.cslauncher.utils.lifecycle.ContextExecutor;
import com.craftstudio.cslauncher.modding.modpacks.imagecache.IconCacheJanitor;
import com.craftstudio.cslauncher.prefs.LauncherPreferences;
import com.craftstudio.cslauncher.prefs.screens.LauncherPreferenceFragment;
import com.craftstudio.cslauncher.progresskeeper.ProgressKeeper;
import com.craftstudio.cslauncher.progresskeeper.TaskCountListener;
import com.craftstudio.cslauncher.services.ProgressServiceKeeper;
import com.craftstudio.cslauncher.tasks.mojson.MoJsonExtras;
import com.craftstudio.cslauncher.tasks.AsyncVersionList;
import com.craftstudio.cslauncher.tasks.mojson.MoJsonDownloader;
import com.craftstudio.cslauncher.utils.NotificationUtils;
import com.craftstudio.cslauncher.utils.TopNavDock;

public class LauncherActivity extends BaseActivity {
    public static final String SETTING_FRAGMENT_TAG = "SETTINGS_FRAGMENT";

    private FragmentContainerView mFragmentView;
    private ImageButton mSettingsButton;
    private android.widget.ImageView mGlobalBgImage;
    private com.kdt.mcgui.CenterCropVideoView mGlobalBgVideo;
    private View mGlobalBgDim, mUiShell, mSideRail;
    private android.graphics.drawable.Drawable mGlobalBgDrawable;
    private String mGlobalBgKey;
    private int mGlobalBgLoadId;
    @Nullable private com.craftstudio.cslauncher.friends.ui.FriendsBell mFriendsBell;
    private ProgressLayout mProgressLayout;
    private ProgressServiceKeeper mProgressServiceKeeper;
    private NotificationManager mNotificationManager;
    private static ActivityResultLauncher<String> mRequestPermissionLauncher;

    /* Allows to switch from one button "type" to another */
    private final FragmentManager.FragmentLifecycleCallbacks mFragmentCallbackListener = new FragmentManager.FragmentLifecycleCallbacks() {
        @Override
        public void onFragmentResumed(@NonNull FragmentManager fm, @NonNull Fragment f) {
            // Also called for the screens of the right pane of the main menu
            updateSettingsButton();
        }
    };

    /* Listener for the back button in settings */
    private final ExtraListener<String> mBackPreferenceListener = (key, value) -> {
        if(value.equals("true")) onBackPressed();
        return false;
    };

    /* Listener for the auth method selection screen */
    private final ExtraListener<Boolean> mSelectAuthMethod = (key, value) -> {
        // The "false" value is used to stop auth method selection
        FragmentManager manager = getSupportFragmentManager();
        if(!value || manager.isStateSaved()) return false;
        Fragment fragment = manager.findFragmentById(mFragmentView.getId());
        // Allow starting the add account only from the main menu, should it be moved to fragment itself ?
        if(!(fragment instanceof MainMenuFragment)) return false;

        Tools.swapFragment(this, SelectAuthFragment.class, SelectAuthFragment.TAG, null);
        return false;
    };

    /* Listener for the settings button: opens the settings, or closes them when they are open */
    private final View.OnClickListener mSettingButtonListener = v -> {
        FragmentManager manager = getSupportFragmentManager();
        if(manager.isStateSaved()) return;
        Fragment fragment = manager.findFragmentById(mFragmentView.getId());
        if(fragment != null && SETTING_FRAGMENT_TAG.equals(fragment.getTag())) {
            manager.popBackStack();
            return;
        }
        // The settings replace the whole screen, they are not opened in the right pane.
        // In landscape they have two panes of their own
        Class<? extends Fragment> settingsClass = getResources().getConfiguration().orientation == ORIENTATION_LANDSCAPE
                ? SettingsHostFragment.class : LauncherPreferenceFragment.class;
        Tools.swapFragmentFullScreen(this, settingsClass, SETTING_FRAGMENT_TAG, null);
    };

    /**
     * Top bar dock click: the destination always opens in the main menu, so any full screen
     * screen above it (settings, account...) is closed first.
     */
    private void onDockItemClicked(int id) {
        if(id == R.id.nav_controls) {
            // Touch controls editor: separate activity, whatever screen is open stays as it is
            startActivity(new Intent(this, CustomControlsActivity.class));
            return;
        }
        FragmentManager manager = getSupportFragmentManager();
        if(manager.isStateSaved()) return;
        Fragment current = manager.findFragmentById(R.id.container_fragment);
        if(!(current instanceof MainMenuFragment) || current.getView() == null) {
            manager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
            current = manager.findFragmentById(R.id.container_fragment);
        }
        if(current instanceof MainMenuFragment) ((MainMenuFragment) current).navigate(id);
    }

    /** Applies or removes the full-launcher custom background (Image / GIF / Video) and Zalith-style glass shell. */
    public void refreshGlobalBackground() {
        if (mGlobalBgImage == null || mGlobalBgVideo == null || mGlobalBgDim == null || mUiShell == null) return;
        String kind = com.craftstudio.cslauncher.utils.LauncherBackground.getKind(this);
        if (kind == null) {
            mGlobalBgKey = null;
            mGlobalBgLoadId++;
            mGlobalBgVideo.release();
            mGlobalBgVideo.setVisibility(View.GONE);
            com.craftstudio.cslauncher.utils.LauncherBackground.startIfAnimated(mGlobalBgDrawable, false);
            mGlobalBgDrawable = null;
            mGlobalBgImage.setImageDrawable(null);
            mGlobalBgImage.setVisibility(View.GONE);
            mGlobalBgDim.setVisibility(View.GONE);
            mUiShell.setBackgroundResource(R.drawable.bg_home_backdrop);
            if (mSideRail != null) mSideRail.setBackgroundResource(R.drawable.bg_side_rail);
            return;
        }

        // Glassmorphism active: make outer shell transparent & side rail frosted glass
        mUiShell.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        mGlobalBgDim.setVisibility(View.VISIBLE);
        mGlobalBgDim.setBackgroundColor(com.craftstudio.cslauncher.utils.LauncherBackground.getDimColor(this));
        if (mSideRail != null) {
            mSideRail.setBackground(com.craftstudio.cslauncher.utils.LauncherBackground.makeGlassDrawable(this, 0f, true));
        }

        java.io.File file = com.craftstudio.cslauncher.utils.LauncherBackground.getFile();
        String newKey = kind + ":" + file.length() + ":" + file.lastModified();
        if (newKey.equals(mGlobalBgKey)) {
            if (com.craftstudio.cslauncher.utils.LauncherBackground.KIND_VIDEO.equals(kind)) {
                mGlobalBgVideo.resumePlayback();
            } else {
                com.craftstudio.cslauncher.utils.LauncherBackground.startIfAnimated(mGlobalBgDrawable, true);
            }
            return;
        }
        mGlobalBgKey = newKey;
        final int loadId = ++mGlobalBgLoadId;

        if (com.craftstudio.cslauncher.utils.LauncherBackground.KIND_VIDEO.equals(kind)) {
            com.craftstudio.cslauncher.utils.LauncherBackground.startIfAnimated(mGlobalBgDrawable, false);
            mGlobalBgDrawable = null;
            mGlobalBgImage.setImageDrawable(null);
            mGlobalBgImage.setVisibility(View.GONE);
            mGlobalBgVideo.setVisibility(View.VISIBLE);
            mGlobalBgVideo.setVideoPath(file.getAbsolutePath());
        } else {
            mGlobalBgVideo.release();
            mGlobalBgVideo.setVisibility(View.GONE);
            CSLauncherApplication.sExecutorService.execute(() -> {
                android.graphics.drawable.Drawable decoded =
                        com.craftstudio.cslauncher.utils.LauncherBackground.decodeImage(file);
                runOnUiThread(() -> {
                    if (loadId != mGlobalBgLoadId || isFinishing() || isDestroyed()) return;
                    if (decoded == null) {
                        com.craftstudio.cslauncher.utils.LauncherBackground.remove(this);
                        refreshGlobalBackground();
                        return;
                    }
                    mGlobalBgDrawable = decoded;
                    mGlobalBgImage.setImageDrawable(decoded);
                    mGlobalBgImage.setVisibility(View.VISIBLE);
                    com.craftstudio.cslauncher.utils.LauncherBackground.startIfAnimated(decoded, true);
                });
            });
        }
    }

    private final ExtraListener<Boolean> mLaunchGameListener = (key, value) -> {
        if(mProgressLayout.hasProcesses()){
            Toast.makeText(this, R.string.tasks_ongoing, Toast.LENGTH_LONG).show();
            return false;
        }

        Instance selectedInstance = Instances.loadSelectedInstance();

        if(selectedInstance == null) {
            Toast.makeText(this, R.string.no_instance, Toast.LENGTH_LONG).show();
            return false;
        }

        if(selectedInstance.installer != null) {
            selectedInstance.installer.start();
            return false;
        }

        if (selectedInstance.isHorizon()) {
            launchHorizon(selectedInstance);
            return false;
        }

        if (!Tools.isValidString(selectedInstance.versionId)){
            Toast.makeText(this, R.string.error_no_version, Toast.LENGTH_LONG).show();
            return false;
        }

        if(Accounts.getCurrent() == null){
            Toast.makeText(this, R.string.no_saved_accounts, Toast.LENGTH_LONG).show();
            ExtraCore.setValue(ExtraConstants.SELECT_AUTH_METHOD, true);
            return false;
        }
        String normalizedVersionId = MoJsonExtras.normalizeVersionId(selectedInstance.versionId);
        JVersionList.Version mcVersion = MoJsonExtras.getListedVersion(normalizedVersionId);
        com.craftstudio.cslauncher.discord.DiscordPresenceManager.getInstance(this).setMinecraftLaunching(this, selectedInstance, normalizedVersionId);
        com.craftstudio.cslauncher.progresskeeper.ProgressKeeper.markLaunching();
        com.craftstudio.cslauncher.tutorial.TutorialEvents.emit(com.craftstudio.cslauncher.tutorial.TutorialEvents.GAME_LAUNCHING);
        // "Join World" into a friend's world of another version: put the protocol translator in
        // place first (network, worker thread), then download/launch as usual.
        final String hostVersion = com.craftstudio.cslauncher.friends.JoinWorld.pendingHostVersion();
        if (hostVersion != null) {
            final Instance joinInstance = selectedInstance;
            CSLauncherApplication.sExecutorService.execute(() -> {
                com.craftstudio.cslauncher.friends.CrossVersion.Outcome o =
                        com.craftstudio.cslauncher.friends.CrossVersion.prepare(getApplicationContext(), joinInstance, hostVersion);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (o.message != null) Toast.makeText(this, o.message, Toast.LENGTH_LONG).show();
                    startJavaDownload(mcVersion, normalizedVersionId);
                });
            });
            return false;
        }
        startJavaDownload(mcVersion, normalizedVersionId);
        return false;
    };

    private void startJavaDownload(JVersionList.Version mcVersion, String normalizedVersionId) {
        new MoJsonDownloader().start(
                this.getAssets(),
                mcVersion,
                normalizedVersionId,
                new ContextAwareDoneListener(this, normalizedVersionId)
        );
    }

    /**
     * PLAY for a Horizon Engine profile. The shared engine must be installed and verified; otherwise the
     * setup popup (same one as profile creation) shows/continues the progress. Launch refreshes the
     * Microsoft session on a worker thread first, then hands the profile's own game folder, renderer,
     * resolution scale and CS control layout to the engine process.
     */
    private void launchHorizon(@NonNull Instance instance) {
        if (!com.craftstudio.cslauncher.engine.horizon.HorizonEngine.isSupported(this)) {
            // Say which it is: a build without the engine is not the phone's fault
            boolean bundled = com.craftstudio.cslauncher.engine.horizon.HorizonEngine.isBundled(this);
            Toast.makeText(this, bundled ? R.string.horizon_not_available : R.string.horizon_not_bundled, Toast.LENGTH_LONG).show();
            return;
        }
        if (!com.craftstudio.cslauncher.engine.horizon.HorizonProfile.isReady(this, instance)) {
            if (isFinishing()) return;
            com.kdt.mcgui.CreateHorizonDialog.resume(this, instance).show();
            return;
        }
        if (Accounts.getCurrent() == null) {
            Toast.makeText(this, R.string.no_saved_accounts, Toast.LENGTH_LONG).show();
            ExtraCore.setValue(ExtraConstants.SELECT_AUTH_METHOD, true);
            return;
        }
        if (mHorizonLaunching) return;
        mHorizonLaunching = true;
        com.craftstudio.cslauncher.progresskeeper.ProgressKeeper.markLaunching();
        com.craftstudio.cslauncher.tutorial.TutorialEvents.emit(com.craftstudio.cslauncher.tutorial.TutorialEvents.GAME_LAUNCHING);
        com.kdt.mcgui.ProgressLayout.setProgress(com.kdt.mcgui.ProgressLayout.AUTHENTICATE, 0, R.string.home_launching_sub);
        final Account account = Accounts.getCurrent();
        CSLauncherApplication.sExecutorService.execute(() -> {
            Account fresh = account;
            Throwable failure = null;
            try {
                if (account != null && account.isMicrosoft) {
                    fresh = com.craftstudio.cslauncher.skins.MinecraftSkinApi.ensureFreshSession(account);
                }
            } catch (Throwable t) {
                Log.w("Horizon", "Session refresh failed, launching with the stored token", t);
            }
            android.content.Intent intent = null;
            try {
                intent = com.craftstudio.cslauncher.engine.horizon.HorizonProfile.launchIntent(this, fresh, instance);
            } catch (Throwable t) {
                failure = t;
            }
            final android.content.Intent finalIntent = intent;
            final Throwable finalFailure = failure;
            Tools.runOnUiThread(() -> {
                com.kdt.mcgui.ProgressLayout.clearProgress(com.kdt.mcgui.ProgressLayout.AUTHENTICATE);
                mHorizonLaunching = false;
                if (finalFailure != null || finalIntent == null) {
                    Tools.showError(this, finalFailure == null ? new IllegalStateException("No launch intent") : finalFailure);
                    return;
                }
                com.craftstudio.cslauncher.discord.DiscordPresenceManager.getInstance(this)
                        .setMinecraftLaunching(this, instance, com.craftstudio.cslauncher.engine.horizon.HorizonEngine.MINECRAFT_VERSION);
                startActivity(finalIntent);
            });
        });
    }

    private boolean mHorizonLaunching;

    private final TaskCountListener mDoubleLaunchPreventionListener = taskCount -> {
        // Hide the notification that starts the game if there are tasks executing.
        // Prevents the user from trying to launch the game with tasks ongoing.
        if(taskCount > 0) {
            Tools.runOnUiThread(() ->
                    mNotificationManager.cancel(NotificationUtils.NOTIFICATION_ID_GAME_START)
            );
        }
        return false;
    };
    /** Settings button = settings (selected while they are open); the dock follows the main menu */
    private void updateSettingsButton() {
        if(mSettingsButton == null) return;
        Fragment current = getSupportFragmentManager().findFragmentById(R.id.container_fragment);
        boolean inSettings = current != null && SETTING_FRAGMENT_TAG.equals(current.getTag());
        mSettingsButton.setSelected(inSettings);
        mSettingsButton.setAlpha(1f);
        // Outside the main menu no dock destination is active
        if(!(current instanceof MainMenuFragment)) TopNavDock.setActive(this, View.NO_ID);
    }

    @Override
    protected boolean shouldIgnoreNotch() {
        return true;
    }

    @Override
    public boolean setFullscreen() {
        return true;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_cs_ui);
        MoJsonDownloader.prepareSubstitutionMap(getAssets());

        try {
            Os.setenv("TMPDIR", Tools.DIR_CACHE.getAbsolutePath(), true);
         }
        catch (Exception e) {
            throw new RuntimeException(e);
        }

        IconCacheJanitor.runJanitor();

        getWindow().setBackgroundDrawable(null);
        mGlobalBgImage = findViewById(R.id.cs_global_bg_image);
        mGlobalBgVideo = findViewById(R.id.cs_global_bg_video);
        mGlobalBgDim = findViewById(R.id.cs_global_bg_dim);
        mUiShell = findViewById(R.id.cs_ui_shell);
        mSideRail = findViewById(R.id.cs_side_rail);
        if (mGlobalBgVideo != null) {
            mGlobalBgVideo.setErrorListener(() -> {
                com.craftstudio.cslauncher.utils.LauncherBackground.remove(this);
                refreshGlobalBackground();
            });
        }
        refreshGlobalBackground();
        bindViews();
        mRequestPermissionLauncher = this.registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                isAllowed -> {
                    if(!isAllowed) Tools.runOnUiThread(() -> Toast.makeText(this, R.string.notification_permission_toast, Toast.LENGTH_LONG).show());
                }
        );
        checkNotificationPermission();
        if(LauncherPreferences.PREF_MIGRATION_NOTICE)
            CSLauncherApplication.sExecutorService.submit(this::checkPreviousInstalls);

        mNotificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        ProgressKeeper.addTaskCountListener(mDoubleLaunchPreventionListener);
        ProgressKeeper.addTaskCountListener((mProgressServiceKeeper = new ProgressServiceKeeper(this)));

        mSettingsButton.setOnClickListener(mSettingButtonListener);
        View helpButton = findViewById(R.id.help_button);
        if (helpButton != null) helpButton.setOnClickListener(v -> com.craftstudio.cslauncher.tutorial.ContextualHelp.onHelpPressed(this));
        View partnersButton = findViewById(R.id.partners_button);
        if (partnersButton != null) partnersButton.setOnClickListener(v -> com.craftstudio.cslauncher.partners.PartnersFragment.open(this));
        ProgressKeeper.addTaskCountListener(mProgressLayout);
        ExtraCore.addExtraListener(ExtraConstants.BACK_PREFERENCE, mBackPreferenceListener);
        ExtraCore.addExtraListener(ExtraConstants.SELECT_AUTH_METHOD, mSelectAuthMethod);

        ExtraCore.addExtraListener(ExtraConstants.LAUNCH_GAME, mLaunchGameListener);

        new AsyncVersionList().getVersionList(versions -> ExtraCore.setValue(ExtraConstants.RELEASE_TABLE, versions));

        mProgressLayout.observe(ProgressLayout.DOWNLOAD_GAME);
        mProgressLayout.observe(ProgressLayout.UNPACK_RUNTIME);
        mProgressLayout.observe(ProgressLayout.INSTALL_MODPACK);
        mProgressLayout.observe(ProgressLayout.AUTHENTICATE);
        mProgressLayout.observe(ProgressLayout.DOWNLOAD_VERSION_LIST);
        mProgressLayout.observe(ProgressLayout.INSTANCE_INSTALL);
        mProgressLayout.observe(ProgressLayout.DATA_MIGRATION);

        // CS Launcher Plus brand intro - only on a fresh start, never on recreation, and not
        // when a home-screen profile shortcut wants the game as fast as possible
        final String shortcutProfile = com.craftstudio.cslauncher.utils.ProfileShortcuts.profileFrom(getIntent());
        if (savedInstanceState == null && shortcutProfile == null) {
            ViewGroup content = findViewById(android.R.id.content);
            // The chime plays on every device whatever the animation switches say
            com.craftstudio.cslauncher.utils.StartupSound.playOnce(this);
            if (content != null) content.post(() -> AnimationManager.playBrandIntro(content));
        }
        // First launch: privacy policy & terms, then the storage setup (where game files live)
        mFolderPickerLauncher = registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), uri -> {
            if (uri == null) return;
            if (mStorageSetupDialog != null && mStorageSetupDialog.isShowing()) {
                mStorageSetupDialog.onFolderPicked(uri);
                return;
            }
            // The picker is portrait, so this activity may have been recreated meanwhile and the
            // dialog isn't up yet: remember the pick, the re-shown dialog restores it
            java.io.File dir = StorageRoot.treeUriToFile(uri);
            if (dir == null) {
                StorageRoot.setPendingError(this, R.string.ss_err_unsupported);
            } else if (!StorageRoot.isUsableRoot(dir)) {
                StorageRoot.setPendingError(this, R.string.ss_err_not_empty);
            } else {
                StorageRoot.persistTreeGrant(this, uri);
                StorageRoot.setPendingPick(this, dir.getAbsolutePath());
            }
            // Make sure the setup comes back up right away with the result
            View root = findViewById(android.R.id.content);
            if (root != null) root.post(this::showStorageSetup);
        });
        mLegacyStorageLauncher = registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (mStorageSetupDialog != null) mStorageSetupDialog.onHostResumed();
        });
        com.kdt.mcgui.DiscordInviteDialog.countLaunch(this);
        if (!com.craftstudio.cslauncher.about.WelcomePolicy.isAccepted()) {
            View root = findViewById(android.R.id.content);
            if (root != null) root.postDelayed(() -> {
                if (isFinishing() || isDestroyed()) return;
                com.craftstudio.cslauncher.about.WelcomePolicy.showIfNeeded(this, () -> {
                    StorageRoot.markSetupPending(this);
                    showStorageSetup();
                });
            }, savedInstanceState == null ? 900L : 0L);
        } else if (StorageRoot.isSetupPending(this)) {
            // Policy accepted but the setup never finished (app closed in between): resume it
            View root = findViewById(android.R.id.content);
            if (root != null) root.postDelayed(this::showStorageSetup, savedInstanceState == null ? 900L : 0L);
        } else if (!StorageRoot.isSetupDone(this)) {
            // Existing install from before the setup existed: keep its current folder silently
            StorageRoot.markSetupDone(this);
        } else if (getIntent() != null && getIntent().getBooleanExtra("open_controls_browser", false) && savedInstanceState == null) {
            getIntent().removeExtra("open_controls_browser");
            View root = findViewById(android.R.id.content);
            if (root != null) root.post(() -> Tools.swapFragmentFullScreen(this,
                    com.craftstudio.cslauncher.controls.ControlsBrowserFragment.class,
                    com.craftstudio.cslauncher.controls.ControlsBrowserFragment.TAG, null));
        } else if (shortcutProfile != null && savedInstanceState == null) {
            handleProfileShortcut(getIntent());
        } else if (com.craftstudio.cslauncher.tutorial.OnboardingWizard.isPending(this)
                || com.craftstudio.cslauncher.tutorial.FirstLaunchSetup.isPending(this)) {
            // First-time setup wizard (Java runtimes -> Login -> Profile)
            View root = findViewById(android.R.id.content);
            if (root != null) root.postDelayed(this::showFirstLaunchSetup, savedInstanceState == null ? 1400L : 0L);
        } else if (com.kdt.mcgui.DiscordInviteDialog.isDue(this)) {
            // Setup already done (e.g. we just restarted into the custom folder): scheduled community invite
            View root = findViewById(android.R.id.content);
            if (root != null) root.postDelayed(this::showDiscordInvite, savedInstanceState == null ? 1200L : 300L);
        }

        // Announcements + notifications published from the admin panel (quiet, best effort)
        if (com.craftstudio.cslauncher.about.WelcomePolicy.isAccepted()) {
            com.craftstudio.cslauncher.notify.NotificationSync.ensureChannels(this);
            com.craftstudio.cslauncher.notify.NotifyJobService.schedule(this);
            com.craftstudio.cslauncher.notify.NotificationSync.runAsync(this);
            com.craftstudio.cslauncher.notify.AnnouncementController.showWhenIdle(this, this::isOnboardingBusy);
            View root = findViewById(android.R.id.content);
            if (root != null) root.postDelayed(() -> {
                if (!isFinishing() && !isDestroyed())
                    com.craftstudio.cslauncher.notify.NotificationSync.handleIntent(this, getIntent());
            }, 800L);
        }
    }

    /** True while a first-launch dialog or the tutorial owns the screen (announcements wait) */
    private boolean isOnboardingBusy() {
        if (mStorageSetupDialog != null && mStorageSetupDialog.isShowing()) return true;
        if (!com.craftstudio.cslauncher.about.WelcomePolicy.isAccepted() || !StorageRoot.isSetupDone(this)) return true;
        if (com.craftstudio.cslauncher.tutorial.OnboardingWizard.isShowing()) return true;
        if (com.craftstudio.cslauncher.tutorial.OnboardingWizard.isPending(this)) return true;
        if (com.craftstudio.cslauncher.tutorial.FirstLaunchSetup.isPending(this)) return true;
        return com.craftstudio.cslauncher.tutorial.TutorialManager.getInstance().isRunning();
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra("open_controls_browser", false)) {
            intent.removeExtra("open_controls_browser");
            Tools.swapFragmentFullScreen(this,
                    com.craftstudio.cslauncher.controls.ControlsBrowserFragment.class,
                    com.craftstudio.cslauncher.controls.ControlsBrowserFragment.TAG, null);
            return;
        }
        if (openChatFromIntent(intent)) return;
        if (com.craftstudio.cslauncher.notify.NotificationSync.handleIntent(this, intent)) return;
        if (com.craftstudio.cslauncher.utils.ProfileShortcuts.profileFrom(intent) != null) {
            if (!com.craftstudio.cslauncher.about.WelcomePolicy.isAccepted() || !StorageRoot.isSetupDone(this)) return;
            handleProfileShortcut(intent);
        }
    }

    /** A CS Friends notification was tapped: open that friend's chat (or the Friends page). */
    private boolean openChatFromIntent(@Nullable android.content.Intent intent) {
        if (intent != null && intent.getData() != null) {
            android.net.Uri uri = intent.getData();
            String worldAddr = com.craftstudio.cslauncher.friends.FriendLinks.deepLinkWorldFromUri(uri);
            String friendQuery = com.craftstudio.cslauncher.friends.FriendLinks.deepLinkFriendFromUri(uri);
            if (worldAddr != null && !worldAddr.isEmpty()) {
                intent.setData(null);
                if (!com.craftstudio.cslauncher.about.WelcomePolicy.isAccepted() || !StorageRoot.isSetupDone(this)) return false;
                mFragmentView.post(() -> com.craftstudio.cslauncher.friends.JoinWorld.joinFriend(this, null, worldAddr, "java", null));
                return true;
            }
            if (friendQuery != null && !friendQuery.isEmpty()) {
                intent.setData(null);
                if (!com.craftstudio.cslauncher.about.WelcomePolicy.isAccepted() || !StorageRoot.isSetupDone(this)) return false;
                mFragmentView.post(() -> {
                    Tools.swapFragment(this, com.craftstudio.cslauncher.friends.ui.FriendsFragment.class, com.craftstudio.cslauncher.friends.ui.FriendsFragment.TAG, null);
                    com.craftstudio.cslauncher.friends.FriendsClient.get().addFriend(friendQuery, err -> {
                        String msg = err == null ? "Friend request sent to " + friendQuery + "!" : err;
                        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show();
                    });
                });
                return true;
            }
        }
        if (intent != null && intent.hasExtra(com.craftstudio.cslauncher.friends.FriendsNotifier.EXTRA_JOIN_ADDRESS)) {
            // "Join" on a notification: straight into the friend's world
            String address = intent.getStringExtra(com.craftstudio.cslauncher.friends.FriendsNotifier.EXTRA_JOIN_ADDRESS);
            String engine = intent.getStringExtra(com.craftstudio.cslauncher.friends.FriendsNotifier.EXTRA_JOIN_ENGINE);
            String version = intent.getStringExtra(com.craftstudio.cslauncher.friends.FriendsNotifier.EXTRA_JOIN_VERSION);
            String host = intent.getStringExtra(com.craftstudio.cslauncher.friends.FriendsNotifier.EXTRA_JOIN_HOST);
            intent.removeExtra(com.craftstudio.cslauncher.friends.FriendsNotifier.EXTRA_JOIN_ADDRESS);
            intent.removeExtra(com.craftstudio.cslauncher.friends.FriendsNotifier.EXTRA_CHAT);
            if (!com.craftstudio.cslauncher.about.WelcomePolicy.isAccepted() || !StorageRoot.isSetupDone(this) || address == null) return false;
            mFragmentView.post(() -> com.craftstudio.cslauncher.friends.JoinWorld.joinFriend(this, host, address, engine, version));
            return true;
        }
        if (intent == null || !intent.hasExtra(com.craftstudio.cslauncher.friends.FriendsNotifier.EXTRA_CHAT)) return false;
        String chat = intent.getStringExtra(com.craftstudio.cslauncher.friends.FriendsNotifier.EXTRA_CHAT);
        intent.removeExtra(com.craftstudio.cslauncher.friends.FriendsNotifier.EXTRA_CHAT);
        if (!com.craftstudio.cslauncher.about.WelcomePolicy.isAccepted() || !StorageRoot.isSetupDone(this)) return false;
        final String friendId = chat;
        mFragmentView.post(() -> {
            Bundle args = new Bundle();
            if (friendId != null) args.putString(com.craftstudio.cslauncher.friends.ui.FriendsFragment.ARG_CHAT, friendId);
            com.craftstudio.cslauncher.fragments.MainMenuFragment menu = (com.craftstudio.cslauncher.fragments.MainMenuFragment)
                    getSupportFragmentManager().findFragmentByTag(com.craftstudio.cslauncher.fragments.MainMenuFragment.TAG);
            if (menu != null && menu.isAdded()) menu.openPane(com.craftstudio.cslauncher.friends.ui.FriendsFragment.class, com.craftstudio.cslauncher.friends.ui.FriendsFragment.TAG, args);
            else Tools.swapFragment(this, com.craftstudio.cslauncher.friends.ui.FriendsFragment.class, com.craftstudio.cslauncher.friends.ui.FriendsFragment.TAG, args);
        });
        return true;
    }

    /**
     * Home-screen shortcut of a profile: select it and start the game without any tap. Waits
     * (briefly) for the version list so the launch pipeline has everything it normally has.
     */
    private void handleProfileShortcut(@NonNull android.content.Intent intent) {
        final String key = com.craftstudio.cslauncher.utils.ProfileShortcuts.profileFrom(intent);
        intent.removeExtra(com.craftstudio.cslauncher.utils.ProfileShortcuts.EXTRA_PROFILE);
        if (key == null) return;
        // Pop whatever screen is open so the home (with the PLAY state) is what the user sees
        try {
            androidx.fragment.app.FragmentManager fm = getSupportFragmentManager();
            if (fm.getBackStackEntryCount() > 0) fm.popBackStack(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE);
        } catch (Exception ignored) {
        }
        com.craftstudio.cslauncher.instances.Instance instance = Instances.loadInstance(key);
        if (instance == null) {
            Toast.makeText(this, R.string.shortcut_profile_missing, Toast.LENGTH_LONG).show();
            com.craftstudio.cslauncher.utils.ProfileShortcuts.disable(this, key);
            return;
        }
        Instances.setSelectedInstance(instance);
        Toast.makeText(this, getString(R.string.shortcut_launching_fmt, instance.name), Toast.LENGTH_SHORT).show();
        final long deadline = System.currentTimeMillis() + 6000L;
        final View root = findViewById(android.R.id.content);
        if (root == null) return;
        final Runnable[] waitForList = new Runnable[1];
        waitForList[0] = () -> {
            if (isFinishing() || isDestroyed()) return;
            boolean ready = ExtraCore.getValue(ExtraConstants.RELEASE_TABLE) != null;
            if (!ready && System.currentTimeMillis() < deadline) {
                root.postDelayed(waitForList[0], 200L);
                return;
            }
            if (mProgressLayout != null && mProgressLayout.hasProcesses()) return; // PLAY already busy
            ExtraCore.setValue(ExtraConstants.LAUNCH_GAME, true);
        };
        root.postDelayed(waitForList[0], 350L);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable android.content.Intent data) {
        if (com.craftstudio.cslauncher.update.UpdateManager.onActivityResult(this, requestCode, resultCode, data)) return;
        if (com.craftstudio.cslauncher.friends.ui.FriendsPanel.onActivityResult(requestCode, resultCode, data)) return;
        super.onActivityResult(requestCode, resultCode, data);
    }

    private void showFirstLaunchSetup() {
        if (isFinishing() || isDestroyed()) return;
        if (!com.craftstudio.cslauncher.about.WelcomePolicy.isAccepted() || !StorageRoot.isSetupDone(this)) return;
        if (mStorageSetupDialog != null && mStorageSetupDialog.isShowing()) return;
        if (com.craftstudio.cslauncher.tutorial.OnboardingWizard.isPending(this)) {
            com.craftstudio.cslauncher.tutorial.OnboardingWizard.showIfNeeded(this);
            return;
        }
        com.craftstudio.cslauncher.tutorial.FirstLaunchSetup.showIfNeeded(this);
    }

    private void showDiscordInvite() {
        if (isFinishing() || isDestroyed()) return;
        if (!com.craftstudio.cslauncher.about.WelcomePolicy.isAccepted() || !StorageRoot.isSetupDone(this)) return;
        if (mStorageSetupDialog != null && mStorageSetupDialog.isShowing()) return;
        com.kdt.mcgui.DiscordInviteDialog.showIfDue(this);
    }

    private androidx.activity.result.ActivityResultLauncher<Uri> mFolderPickerLauncher;
    private androidx.activity.result.ActivityResultLauncher<String> mLegacyStorageLauncher;
    @Nullable private com.kdt.mcgui.StorageSetupDialog mStorageSetupDialog;

    private void showStorageSetup() {
        if (isFinishing() || isDestroyed() || StorageRoot.isSetupDone(this)) return;
        showStorageSetup(false);
    }

    /** Settings → Storage mode: the same chooser as the first launch, but it can be closed. */
    public void reopenStorageSetup() { reopenStorageSetup(false); }

    /** @param preselectCustom open on the "Default storage" (own folder) choice */
    public void reopenStorageSetup(boolean preselectCustom) {
        if (isFinishing() || isDestroyed()) return;
        showStorageSetup(true, preselectCustom);
    }

    private void showStorageSetup(boolean reopened) { showStorageSetup(reopened, false); }

    private void showStorageSetup(boolean reopened, boolean preselectCustom) {
        if (mStorageSetupDialog != null && mStorageSetupDialog.isShowing()) return;
        mStorageSetupDialog = new com.kdt.mcgui.StorageSetupDialog(this, new com.kdt.mcgui.StorageSetupDialog.Host() {
            @Override
            public void requestAllFilesAccess() {
                if (Build.VERSION.SDK_INT >= 30) {
                    Intent intent = StorageRoot.allFilesAccessIntent(LauncherActivity.this);
                    if (intent != null) {
                        try { startActivity(intent); } catch (Exception e) { Log.w("StorageSetup", "No settings screen", e); }
                    }
                } else if (Build.VERSION.SDK_INT >= 23) {
                    mLegacyStorageLauncher.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE);
                } else if (mStorageSetupDialog != null) {
                    mStorageSetupDialog.onHostResumed();
                }
            }

            @Override
            public void pickFolder() {
                try {
                    mFolderPickerLauncher.launch(null);
                } catch (Exception e) {
                    Toast.makeText(LauncherActivity.this, R.string.ss_err_unsupported, Toast.LENGTH_LONG).show();
                }
            }
        });
        if (reopened) mStorageSetupDialog.allowCancel();
        if (preselectCustom) mStorageSetupDialog.preselectCustom();
        mStorageSetupDialog.setOnDismissListener(d -> {
            mStorageSetupDialog = null;
            if (reopened) return;
            if (StorageRoot.isSetupDone(this)) {
                View root = findViewById(android.R.id.content);
                if (root != null) root.postDelayed(com.craftstudio.cslauncher.tutorial.FirstLaunchSetup.isPending(this)
                        ? this::showFirstLaunchSetup : this::showDiscordInvite, 450L);
            }
        });
        mStorageSetupDialog.show();
    }

    private final com.craftstudio.cslauncher.friends.call.CallManager.Listener mIncomingCallListener = mgr -> {
        if (mgr.state() == com.craftstudio.cslauncher.friends.call.CallManager.State.INCOMING && !isFinishing() && !isDestroyed()) {
            try { com.craftstudio.cslauncher.friends.call.CallOverlayDialog.show(this); } catch (Throwable ignored) {}
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        if (com.craftstudio.cslauncher.friends.CsAccount.isSignedIn()) {
            com.craftstudio.cslauncher.friends.call.CallManager.get(this).addListener(mIncomingCallListener);
            com.craftstudio.cslauncher.friends.call.CallManager.get(this).ensureInboxListening();
        }
        if (StorageRoot.isSetupDone(this)) com.craftstudio.cslauncher.utils.ProfileShortcuts.refreshDynamic(this);
        com.craftstudio.cslauncher.tutorial.OnboardingWizard.resumeIfPending(this);
        refreshGlobalBackground();
        if (mGlobalBgVideo != null && mGlobalBgVideo.getVisibility() == View.VISIBLE) mGlobalBgVideo.resumePlayback();
        com.craftstudio.cslauncher.utils.LauncherBackground.startIfAnimated(mGlobalBgDrawable, true);
        ContextExecutor.setActivity(this);
        InstanceInstaller.postInstallCheck(this);
        if (mStorageSetupDialog != null) mStorageSetupDialog.onHostResumed();
        com.craftstudio.cslauncher.discord.DiscordPresenceManager.getInstance(this).setLauncherIdle(this);
        // Game-process deaths without a crash report (force close, memory pressure) are recorded for
        // the crash page but no longer shown as a popup: for the player it was just "I closed the game".
        // CS Rust Edition is different: the engine leaves a panic / error file when it stops on its own,
        // and the player saw only the launcher come back. Show the cause once, with the report.
        try { com.craftstudio.cslauncher.engine.horizon.HorizonCrashNotice.checkAndShow(this); } catch (Throwable ignored) {}
        // New announcements / notifications published while the launcher was in the background
        if (com.craftstudio.cslauncher.about.WelcomePolicy.isAccepted()) {
            try {
                com.craftstudio.cslauncher.notify.NotificationSync.runAsync(this);
                com.craftstudio.cslauncher.notify.AnnouncementController.showWhenIdle(this, this::isOnboardingBusy);
            } catch (Throwable ignored) {}
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mGlobalBgVideo != null) mGlobalBgVideo.pausePlayback();
        com.craftstudio.cslauncher.utils.LauncherBackground.startIfAnimated(mGlobalBgDrawable, false);
        com.craftstudio.cslauncher.friends.call.CallManager.get(this).removeListener(mIncomingCallListener);
        ContextExecutor.clearActivity(this);
    }

    @Override
    protected void onStop() {
        super.onStop();
        com.craftstudio.cslauncher.tutorial.TutorialManager.getInstance().detach(this);
        if (mFriendsBell != null) mFriendsBell.detach();
        // Not visible any more (game taking over, or another app): hand the Discord presence back
        com.craftstudio.cslauncher.discord.DiscordPresenceManager.getInstance(this).releaseFromLauncher();
    }

    @Override
    protected void onStart() {
        super.onStart();
        getSupportFragmentManager().registerFragmentLifecycleCallbacks(mFragmentCallbackListener, true);
        AnimationManager.installFragmentTransitions(this);
        com.craftstudio.cslauncher.tutorial.TutorialManager.getInstance().attach(this);
        if (mFriendsBell != null) mFriendsBell.attach();
    }

    @Override
    protected void onDestroy() {
        if (mGlobalBgVideo != null) mGlobalBgVideo.release();
        com.craftstudio.cslauncher.utils.LauncherBackground.startIfAnimated(mGlobalBgDrawable, false);
        mGlobalBgDrawable = null;
        super.onDestroy();
        mProgressLayout.cleanUpObservers();
        ProgressKeeper.removeTaskCountListener(mProgressLayout);
        ProgressKeeper.removeTaskCountListener(mProgressServiceKeeper);
        ExtraCore.removeExtraListenerFromValue(ExtraConstants.BACK_PREFERENCE, mBackPreferenceListener);
        ExtraCore.removeExtraListenerFromValue(ExtraConstants.SELECT_AUTH_METHOD, mSelectAuthMethod);
        ExtraCore.removeExtraListenerFromValue(ExtraConstants.LAUNCH_GAME, mLaunchGameListener);

        getSupportFragmentManager().unregisterFragmentLifecycleCallbacks(mFragmentCallbackListener);
    }

    /** Custom implementation to feel more natural when a backstack isn't present */
    @Override
    public void onBackPressed() {
        MicrosoftLoginFragment fragment = (MicrosoftLoginFragment) getVisibleFragment(MicrosoftLoginFragment.TAG);
        if(fragment != null){
            if(fragment.canGoBack()){
                fragment.goBack();
                return;
            }
        }

        super.onBackPressed();
    }

    @SuppressWarnings("SameParameterValue")
    private Fragment getVisibleFragment(String tag){
        Fragment fragment = findFragmentByTag(getSupportFragmentManager(), tag);
        if(fragment != null && fragment.isVisible()) {
            return fragment;
        }
        return null;
    }

    /** Looks in the fragments nested in others too, like the ones in the right pane of the main menu */
    private static Fragment findFragmentByTag(FragmentManager manager, String tag) {
        Fragment fragment = manager.findFragmentByTag(tag);
        if(fragment != null) return fragment;
        for(Fragment child : manager.getFragments()) {
            fragment = findFragmentByTag(child.getChildFragmentManager(), tag);
            if(fragment != null) return fragment;
        }
        return null;
    }

    @SuppressWarnings("unused")
    private Fragment getVisibleFragment(int id){
        Fragment fragment = getSupportFragmentManager().findFragmentById(id);
        if(fragment != null && fragment.isVisible()) {
            return fragment;
        }
        return null;
    }

    public void askForPermission(int minApi, final String permission) {
        if(Build.VERSION.SDK_INT < minApi) return;
        mRequestPermissionLauncher.launch(permission);
    }
    public boolean checkForPermission(int minApi, final String permission) {
        return Build.VERSION.SDK_INT < minApi ||
                ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_DENIED;
    }
    public boolean checkForPermissionRationale(int minApi, final String permission) {
        return checkForPermission(minApi, permission) || ActivityCompat.shouldShowRequestPermissionRationale(this, permission);
    }

    private void checkNotificationPermission() {
        if(LauncherPreferences.PREF_SKIP_NOTIFICATION_PERMISSION_CHECK ||
            this.checkForPermission(33, Manifest.permission.POST_NOTIFICATIONS)) {
            return;
        }
        showNotificationPermissionReasoning();
    }

    // Call async
    private void checkPreviousInstalls(){
        // Legacy-install detection disabled during the CS Launcher Plus rebrand.
        // Data import is still available from Miscellaneous settings.
        final String[] packages = {};
        for(String s : packages){
            Intent i = getPackageManager().getLaunchIntentForPackage(s);
            if(i == null) continue;
            Tools.runOnUiThread(() ->
                    new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.migration_progress_warning_title)
                        .setMessage(R.string.migration_notice)
                        .setPositiveButton(android.R.string.ok, (d, button) -> LauncherPreferences.DEFAULT_PREF.edit().putBoolean("migrationNotice", false).apply())
                        .setOnDismissListener(d -> LauncherPreferences.PREF_MIGRATION_NOTICE = false)
                        .show());
            break;
        }
    }

    private void showNotificationPermissionReasoning() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.notification_permission_dialog_title)
                .setMessage(R.string.notification_permission_dialog_text)
                .setPositiveButton(android.R.string.ok, (d, w) ->
                        askForPermission(33, Manifest.permission.POST_NOTIFICATIONS))
                .setNegativeButton(android.R.string.cancel, (d, w)-> handleNoNotificationPermission())
                .show();
    }

    private void handleNoNotificationPermission() {
        LauncherPreferences.PREF_SKIP_NOTIFICATION_PERMISSION_CHECK = true;
        LauncherPreferences.DEFAULT_PREF.edit()
                .putBoolean(LauncherPreferences.PREF_KEY_SKIP_NOTIFICATION_CHECK, true)
                .apply();
    }

    /** Stuff all the view boilerplate here */
    private void bindViews(){
        mFragmentView = findViewById(R.id.container_fragment);
        mSettingsButton = findViewById(R.id.setting_button);
        mProgressLayout = findViewById(R.id.progress_layout);
        View bell = findViewById(R.id.friends_bell);
        if (bell != null) mFriendsBell = new com.craftstudio.cslauncher.friends.ui.FriendsBell(this, bell, findViewById(R.id.friends_bell_badge));
        com.craftstudio.cslauncher.friends.FriendsNotifier.install(this);
        openChatFromIntent(getIntent());
        TopNavDock.bind(this, this::onDockItemClicked);
    }

    /**
     * The three-dots menu of the header: shortcuts to the flows that lost their dedicated buttons.
     * The header button itself has been removed, but other surfaces (and future docks) may still
     * route here, so the entry point stays available.
     */
    private void showOverflowMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.inflate(R.menu.home_overflow);
        menu.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.overflow_wiki) {
                Tools.openURL(this, Tools.URL_HOME);
            } else if (id == R.id.overflow_community) {
                Tools.openURL(this, getString(R.string.social_media_invite));
            } else if (id == R.id.overflow_install_jar) {
                MainMenuFragment menu0 = peekMainMenu();
                if (menu0 != null) menu0.openJarInstaller();
            } else if (id == R.id.overflow_directory) {
                MainMenuFragment menu0 = peekMainMenu();
                if (menu0 != null) menu0.openGameDirectory();
            } else if (id == R.id.overflow_share_logs) {
                Tools.shareLog(this);
            } else if (id == R.id.overflow_gamepad) {
                Tools.swapFragment(this, GamepadMapperFragment.class, GamepadMapperFragment.TAG, null);
            } else if (id == R.id.overflow_about) {
                Tools.swapFragment(this, com.craftstudio.cslauncher.fragments.AboutFragment.class,
                        com.craftstudio.cslauncher.fragments.AboutFragment.TAG, null);
            }
            return true;
        });
        menu.show();
    }

    @Nullable
    private MainMenuFragment peekMainMenu() {
        Fragment fragment = getSupportFragmentManager().findFragmentById(R.id.container_fragment);
        return fragment instanceof MainMenuFragment ? (MainMenuFragment) fragment : null;
    }
}
