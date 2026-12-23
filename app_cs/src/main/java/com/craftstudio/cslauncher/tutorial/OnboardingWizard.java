package com.craftstudio.cslauncher.tutorial;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.preference.PreferenceManager;

import com.craftstudio.cslauncher.CSLauncherApplication;
import com.craftstudio.cslauncher.LauncherActivity;
import com.craftstudio.cslauncher.NewJREUtil;
import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.Tools;
import com.craftstudio.cslauncher.authenticator.accounts.Accounts;
import com.craftstudio.cslauncher.fragments.ElyByLoginFragment;
import com.craftstudio.cslauncher.fragments.LocalLoginFragment;
import com.craftstudio.cslauncher.fragments.MicrosoftLoginFragment;
import com.craftstudio.cslauncher.multirt.MultiRTUtils;
import com.craftstudio.cslauncher.utils.CSAnimationEngine;
import com.craftstudio.cslauncher.utils.motion.Motion;
import com.kdt.mcgui.CreateInstanceDialog;

import java.util.ArrayList;
import java.util.List;

/**
 * First-launch 3-step animated onboarding wizard:
 * <ol>
 *   <li>Select & download required Java runtimes (Java 8 status, Java 17 / 21 / 25 multi-select)</li>
 *   <li>Sign in (Microsoft, Local / Offline, or Ely.by — or Skip)</li>
 *   <li>Create first Minecraft profile (opens {@link CreateInstanceDialog} — or Skip/Finish)</li>
 * </ol>
 */
public final class OnboardingWizard {
    private static final String PREF_DONE = "cs_onboarding_wizard_done";
    private static final String PREF_STEP = "cs_onboarding_wizard_step";

    public static final int STEP_RUNTIMES = 0;
    public static final int STEP_LOGIN = 1;
    public static final int STEP_PROFILE = 2;

    @Nullable private static Dialog sDialog;
    private static final Handler sMain = new Handler(Looper.getMainLooper());

    private OnboardingWizard() {}

    public static boolean isPending(@NonNull Context ctx) {
        return !PreferenceManager.getDefaultSharedPreferences(ctx).getBoolean(PREF_DONE, false);
    }

    public static boolean isShowing() {
        return sDialog != null && sDialog.isShowing();
    }

    public static void markDone(@NonNull Context ctx) {
        PreferenceManager.getDefaultSharedPreferences(ctx).edit()
                .putBoolean(PREF_DONE, true)
                .remove(PREF_STEP)
                .apply();
    }

    public static void showIfNeeded(@NonNull LauncherActivity activity) {
        if (!isPending(activity) || activity.isFinishing() || activity.isDestroyed()) return;
        if (isShowing()) return;
        int step = PreferenceManager.getDefaultSharedPreferences(activity).getInt(PREF_STEP, STEP_RUNTIMES);
        showStep(activity, Math.max(STEP_RUNTIMES, Math.min(STEP_PROFILE, step)));
    }

    /** Called from LauncherActivity.onResume() to resume after Microsoft/Local/Ely.by login fragment closes. */
    public static void resumeIfPending(@NonNull LauncherActivity activity) {
        if (!isPending(activity) || activity.isFinishing() || activity.isDestroyed()) return;
        if (isShowing()) return;
        int step = PreferenceManager.getDefaultSharedPreferences(activity).getInt(PREF_STEP, -1);
        if (step == STEP_LOGIN && Accounts.getCurrent() != null) {
            setStep(activity, STEP_PROFILE);
            showStep(activity, STEP_PROFILE);
        }
    }

    private static void setStep(Context ctx, int step) {
        PreferenceManager.getDefaultSharedPreferences(ctx).edit().putInt(PREF_STEP, step).apply();
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private static GradientDrawable rounded(Context ctx, int color, float radiusDp, int strokeColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(dp(ctx, Math.round(radiusDp)));
        if (strokeColor != 0) gd.setStroke(Math.max(1, dp(ctx, 1)), strokeColor);
        return gd;
    }

    private static void dismissCurrent() {
        if (sDialog != null) {
            try { if (sDialog.isShowing()) sDialog.dismiss(); } catch (Throwable ignored) {}
            sDialog = null;
        }
    }

    public static void showStep(@NonNull LauncherActivity activity, int step) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        dismissCurrent();
        setStep(activity, step);

        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(false);

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(activity, 0xF2121622, 22, 0x2BFFFFFF));
        int pad = dp(activity, 20);
        card.setPadding(pad, pad, pad, dp(activity, 16));

        // Step indicator dots
        LinearLayout dots = new LinearLayout(activity);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < 3; i++) {
            View dot = new View(activity);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    dp(activity, i == step ? 24 : 8), dp(activity, 6));
            dlp.setMarginEnd(dp(activity, 6));
            dot.setLayoutParams(dlp);
            dot.setBackground(rounded(activity, i == step ? 0xFF4C8DFF : 0x44FFFFFF, 4, 0));
            dots.addView(dot);
        }
        TextView stepLabel = new TextView(activity);
        stepLabel.setText("STEP " + (step + 1) + " OF 3");
        stepLabel.setTextColor(0xFF9AA7C0);
        stepLabel.setTextSize(10.5f);
        stepLabel.setLetterSpacing(0.12f);
        LinearLayout.LayoutParams sllp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sllp.setMarginStart(dp(activity, 8));
        dots.addView(stepLabel, sllp);
        card.addView(dots);

        TextView title = new TextView(activity);
        title.setTextColor(Color.WHITE);
        title.setTextSize(20f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(activity, 10);
        card.addView(title, tlp);

        TextView subtitle = new TextView(activity);
        subtitle.setTextColor(0xFFB4BED4);
        subtitle.setTextSize(12.5f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(activity, 4);
        slp.bottomMargin = dp(activity, 14);
        card.addView(subtitle, slp);

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        card.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = dp(activity, 14);
        card.addView(footer, flp);

        Button skipBtn = makeBtn(activity, "Skip", false);
        Button nextBtn = makeBtn(activity, "Continue", true);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 40));
        nlp.setMarginStart(dp(activity, 10));
        footer.addView(skipBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 40)));
        footer.addView(nextBtn, nlp);

        if (step == STEP_RUNTIMES) {
            title.setText(R.string.onboard_rt_title);
            subtitle.setText(R.string.onboard_rt_subtitle);
            buildRuntimeStep(activity, body, skipBtn, nextBtn);
        } else if (step == STEP_LOGIN) {
            title.setText(R.string.onboard_login_title);
            subtitle.setText(R.string.onboard_login_subtitle);
            buildLoginStep(activity, dialog, body, skipBtn, nextBtn);
        } else {
            title.setText(R.string.onboard_profile_title);
            subtitle.setText(R.string.onboard_profile_subtitle);
            buildProfileStep(activity, dialog, body, skipBtn, nextBtn);
        }

        dialog.setContentView(card);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int maxW = Math.min(dp(activity, 540), (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.9f));
            int maxH = Math.min(dp(activity, 420), (int) (activity.getResources().getDisplayMetrics().heightPixels * 0.9f));
            w.setLayout(maxW, maxH);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.68f);
        }
        sDialog = dialog;
        dialog.show();
        Motion.riseIn(card, 0L, 18f, 320L);
    }

    private static Button makeBtn(Context ctx, String label, boolean primary) {
        Button b = new Button(ctx);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextSize(13f);
        b.setTextColor(primary ? Color.WHITE : 0xFFC5CEE0);
        b.setPadding(dp(ctx, 18), 0, dp(ctx, 18), 0);
        b.setBackground(rounded(ctx, primary ? 0xFF3E7BFA : 0x1AFFFFFF, 12, primary ? 0 : 0x26FFFFFF));
        CSAnimationEngine.attachPressFeedback(b);
        return b;
    }

    private static void buildRuntimeStep(@NonNull LauncherActivity activity,
                                         @NonNull LinearLayout body,
                                         @NonNull Button skipBtn,
                                         @NonNull Button nextBtn) {
        // Show Java 8 bundled row
        boolean j8 = MultiRTUtils.getExactJreName(8) != null;
        body.addView(makeRuntimeInfoRow(activity, "Java 8 (Legacy 1.8 – 1.16)",
                j8 ? "Installed (Bundled)" : "Downloads automatically on launch"));

        final NewJREUtil.ExternalRuntime[] choices = new NewJREUtil.ExternalRuntime[]{
                NewJREUtil.ExternalRuntime.JRE_17,
                NewJREUtil.ExternalRuntime.JRE_21,
                NewJREUtil.ExternalRuntime.JRE_25
        };
        final String[] descs = new String[]{
                "Minecraft 1.17 – 1.20.4",
                "Recommended • Minecraft 1.20.5 – 1.21.11",
                "Newest • Minecraft 26.x+"
        };
        final List<CheckBox> boxes = new ArrayList<>();
        final List<TextView> statuses = new ArrayList<>();

        for (int i = 0; i < choices.length; i++) {
            NewJREUtil.ExternalRuntime rt = choices[i];
            boolean installed = MultiRTUtils.getExactJreName(rt.majorVersion) != null;
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(rounded(activity, 0x18FFFFFF, 12, 0x20FFFFFF));
            row.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 14), dp(activity, 10));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(activity, 8);

            CheckBox cb = new CheckBox(activity);
            cb.setButtonTintList(android.content.res.ColorStateList.valueOf(0xFF4C8DFF));
            cb.setChecked(!installed && rt == NewJREUtil.ExternalRuntime.JRE_21);
            cb.setEnabled(!installed);
            row.addView(cb);

            LinearLayout txt = new LinearLayout(activity);
            txt.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(activity);
            name.setText("Java " + rt.majorVersion);
            name.setTextColor(Color.WHITE);
            name.setTextSize(14f);
            name.setTypeface(null, android.graphics.Typeface.BOLD);
            TextView desc = new TextView(activity);
            desc.setText(descs[i]);
            desc.setTextColor(0xFF9AA7C0);
            desc.setTextSize(11.5f);
            txt.addView(name);
            txt.addView(desc);
            row.addView(txt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView st = new TextView(activity);
            st.setText(installed ? "Installed" : "Not installed");
            st.setTextColor(installed ? 0xFF5CE08A : 0xFF9AA7C0);
            st.setTextSize(11f);
            row.addView(st);

            row.setOnClickListener(v -> { if (cb.isEnabled()) cb.setChecked(!cb.isChecked()); });
            body.addView(row, rlp);
            boxes.add(cb);
            statuses.add(st);
        }

        ProgressBar progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 6));
        plp.topMargin = dp(activity, 12);
        body.addView(progress, plp);

        nextBtn.setText("Download & Continue");
        skipBtn.setOnClickListener(v -> showStep(activity, STEP_LOGIN));
        nextBtn.setOnClickListener(v -> {
            List<Integer> selected = new ArrayList<>();
            for (int i = 0; i < choices.length; i++) {
                if (boxes.get(i).isEnabled() && boxes.get(i).isChecked()) selected.add(i);
            }
            if (selected.isEmpty()) {
                showStep(activity, STEP_LOGIN);
                return;
            }
            nextBtn.setEnabled(false);
            skipBtn.setEnabled(false);
            nextBtn.setText("Downloading…");
            progress.setVisibility(View.VISIBLE);
            for (CheckBox b : boxes) b.setEnabled(false);

            CSLauncherApplication.sExecutorService.execute(() -> {
                for (int idx : selected) {
                    NewJREUtil.ExternalRuntime rt = choices[idx];
                    sMain.post(() -> {
                        statuses.get(idx).setText("Downloading…");
                        statuses.get(idx).setTextColor(0xFF69A8FF);
                    });
                    boolean ok;
                    try {
                        rt.downloadRuntime(activity.getAssets());
                        ok = true;
                    } catch (Throwable t) {
                        ok = false;
                    }
                    final boolean success = ok;
                    sMain.post(() -> {
                        statuses.get(idx).setText(success ? "Installed" : "Failed");
                        statuses.get(idx).setTextColor(success ? 0xFF5CE08A : 0xFFFF6B6B);
                    });
                }
                sMain.post(() -> {
                    progress.setVisibility(View.GONE);
                    if (!activity.isFinishing() && !activity.isDestroyed() && isShowing()) {
                        showStep(activity, STEP_LOGIN);
                    }
                });
            });
        });
    }

    private static View makeRuntimeInfoRow(Context ctx, String name, String status) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(rounded(ctx, 0x12FFFFFF, 12, 0x18FFFFFF));
        row.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));
        TextView t = new TextView(ctx);
        t.setText(name);
        t.setTextColor(0xFFD5DDF0);
        t.setTextSize(13f);
        row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView s = new TextView(ctx);
        s.setText(status);
        s.setTextColor(0xFF5CE08A);
        s.setTextSize(11f);
        row.addView(s);
        return row;
    }

    private static void buildLoginStep(@NonNull LauncherActivity activity,
                                       @NonNull Dialog dialog,
                                       @NonNull LinearLayout body,
                                       @NonNull Button skipBtn,
                                       @NonNull Button nextBtn) {
        boolean signedIn = Accounts.getCurrent() != null;
        if (signedIn) {
            TextView cur = new TextView(activity);
            cur.setText("Signed in as " + Accounts.getCurrent().username);
            cur.setTextColor(0xFF5CE08A);
            cur.setTextSize(13f);
            cur.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));
            cur.setBackground(rounded(activity, 0x1F5CE08A, 12, 0x445CE08A));
            body.addView(cur);
        }
        body.addView(makeActionCard(activity, "Microsoft Account",
                "Play online servers, Realms & official skins", 0xFF3E7BFA, () -> {
                    dismissCurrent();
                    openFragment(activity, MicrosoftLoginFragment.class, MicrosoftLoginFragment.TAG);
                }));
        body.addView(makeActionCard(activity, "Local / Offline Account",
                "Quick username sign-in with launcher skins & capes", 0xFF2CC295, () -> {
                    dismissCurrent();
                    openFragment(activity, LocalLoginFragment.class, LocalLoginFragment.TAG);
                }));
        body.addView(makeActionCard(activity, "Ely.by Account",
                "Sign in using your Ely.by account", 0xFF8B6BFF, () -> {
                    dismissCurrent();
                    openFragment(activity, ElyByLoginFragment.class, ElyByLoginFragment.TAG);
                }));

        skipBtn.setOnClickListener(v -> showStep(activity, STEP_PROFILE));
        nextBtn.setText("Continue");
        nextBtn.setOnClickListener(v -> showStep(activity, STEP_PROFILE));
    }

    private static void buildProfileStep(@NonNull LauncherActivity activity,
                                         @NonNull Dialog dialog,
                                         @NonNull LinearLayout body,
                                         @NonNull Button skipBtn,
                                         @NonNull Button nextBtn) {
        body.addView(makeActionCard(activity, "Create Minecraft Profile",
                "Pick any version (1.8.9 – 26.x), loader (Fabric, Forge, Vanilla) & name", 0xFF3E7BFA, () -> {
                    markDone(activity);
                    dismissCurrent();
                    try {
                        new CreateInstanceDialog(activity, null).show();
                    } catch (Throwable t) {
                        Toast.makeText(activity, "Open the profile picker on Home to create a profile", Toast.LENGTH_SHORT).show();
                    }
                }));

        skipBtn.setText("Skip");
        skipBtn.setOnClickListener(v -> {
            markDone(activity);
            dismissCurrent();
        });
        nextBtn.setText("Finish");
        nextBtn.setOnClickListener(v -> {
            markDone(activity);
            dismissCurrent();
        });
    }

    private static View makeActionCard(Context ctx, String title, String desc, int accent, Runnable onClick) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackground(rounded(ctx, 0x1AFFFFFF, 14, 0x26FFFFFF));
        row.setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 9);
        row.setLayoutParams(lp);

        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextColor(accent);
        t.setTextSize(14.5f);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        TextView d = new TextView(ctx);
        d.setText(desc);
        d.setTextColor(0xFFB4BED4);
        d.setTextSize(12f);
        row.addView(t);
        row.addView(d);
        CSAnimationEngine.attachPressFeedback(row);
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    private static void openFragment(LauncherActivity activity, Class<? extends Fragment> cls, String tag) {
        try {
            Tools.swapFragment(activity, cls, tag, null);
        } catch (Throwable t) {
            Toast.makeText(activity, "Could not open sign-in screen", Toast.LENGTH_SHORT).show();
        }
    }
}
