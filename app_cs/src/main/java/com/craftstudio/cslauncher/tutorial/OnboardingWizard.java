package com.craftstudio.cslauncher.tutorial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.res.ResourcesCompat;
import androidx.fragment.app.Fragment;
import androidx.preference.PreferenceManager;

import com.craftstudio.cslauncher.CSLauncherApplication;
import com.craftstudio.cslauncher.LauncherActivity;
import com.craftstudio.cslauncher.NewJREUtil;
import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.Tools;
import com.craftstudio.cslauncher.authenticator.accounts.Account;
import com.craftstudio.cslauncher.authenticator.accounts.Accounts;
import com.craftstudio.cslauncher.fragments.ElyByLoginFragment;
import com.craftstudio.cslauncher.fragments.LocalLoginFragment;
import com.craftstudio.cslauncher.fragments.MicrosoftLoginFragment;
import com.craftstudio.cslauncher.multirt.MultiRTUtils;
import com.craftstudio.cslauncher.utils.CSAnimationEngine;
import com.craftstudio.cslauncher.utils.LauncherBackground;
import com.craftstudio.cslauncher.utils.motion.Motion;
import com.kdt.mcgui.CreateInstanceDialog;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * Full-screen first-launch 3-step onboarding wizard styled in CS Launcher Plus's neutral
 * obsidian/charcoal &amp; frosted-glass design language with real icons and staggered animations:
 * <ol>
 *   <li>Select &amp; download required Java runtimes (Java 8 status, Java 17 / 21 / 25 multi-select)</li>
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

    // CS Launcher Plus neutral obsidian / charcoal palette (matches colors_virtual_lan.xml)
    private static final int COL_BG_SOLID      = 0xFF0A0A0D;
    private static final int COL_SURFACE       = 0xEE111115;
    private static final int COL_SURFACE_ROW   = 0xFF1A1A20;
    private static final int COL_SURFACE_ICON  = 0xFF23232A;
    private static final int COL_STROKE        = 0xFF2E2E35;
    private static final int COL_STROKE_HI     = 0xFF52525C;
    private static final int COL_TEXT          = 0xFFF3F5F9;
    private static final int COL_TEXT_DIM      = 0xFF9CA3AF;
    private static final int COL_TEXT_FAINT    = 0xFF676D78;
    private static final int COL_PLATINUM      = 0xFFE6E8EE;
    private static final int COL_PLATINUM_TEXT = 0xFF0E0E11;
    private static final int COL_OK            = 0xFF34D399;
    private static final int COL_ERR           = 0xFFF87171;

    @Nullable private static WeakReference<FrameLayout> sOverlayRef;
    @Nullable private static WeakReference<ViewGroup> sParentRef;
    private static final Handler sMain = new Handler(Looper.getMainLooper());

    private OnboardingWizard() {}

    public static boolean isPending(@NonNull Context ctx) {
        return !PreferenceManager.getDefaultSharedPreferences(ctx).getBoolean(PREF_DONE, false);
    }

    public static boolean isShowing() {
        FrameLayout ov = sOverlayRef == null ? null : sOverlayRef.get();
        return ov != null && ov.getParent() != null;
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

    /** Called from LauncherActivity.onResume() to advance after a login fragment finishes. */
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

    private static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private static Typeface boldFont(Context ctx) {
        try {
            Typeface tf = ResourcesCompat.getFont(ctx, R.font.noto_sans_bold);
            if (tf != null) return tf;
        } catch (Throwable ignored) {}
        return Typeface.DEFAULT_BOLD;
    }

    private static GradientDrawable box(Context ctx, int fill, float radiusDp, int strokeColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (strokeColor != 0) gd.setStroke(Math.max(1, dp(ctx, 1)), strokeColor);
        return gd;
    }

    private static GradientDrawable glassOrSurface(Context ctx, int solidFill, float radiusDp, int strokeColor) {
        if (LauncherBackground.isGlassActive(ctx)) {
            return LauncherBackground.makeGlassDrawable(ctx, radiusDp, strokeColor != 0);
        }
        return box(ctx, solidFill, radiusDp, strokeColor);
    }

    private static void dismissCurrent() {
        final FrameLayout ov = sOverlayRef == null ? null : sOverlayRef.get();
        final ViewGroup parent = sParentRef == null ? null : sParentRef.get();
        sOverlayRef = null;
        sParentRef = null;
        if (ov == null) return;
        if (parent != null) {
            ov.animate().cancel();
            ov.animate().alpha(0f).setDuration(180L).setListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    try { parent.removeView(ov); } catch (Throwable ignored) {}
                }
            }).start();
        }
    }

    private static void dismissImmediate() {
        FrameLayout ov = sOverlayRef == null ? null : sOverlayRef.get();
        ViewGroup parent = sParentRef == null ? null : sParentRef.get();
        sOverlayRef = null;
        sParentRef = null;
        if (ov != null && parent != null) {
            ov.animate().cancel();
            try { parent.removeView(ov); } catch (Throwable ignored) {}
        }
    }

    public static void showStep(@NonNull LauncherActivity activity, int step) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        ViewGroup contentRoot = activity.findViewById(android.R.id.content);
        if (contentRoot == null) return;

        final boolean switching = isShowing();
        FrameLayout overlay = switching && sOverlayRef != null ? sOverlayRef.get() : null;
        setStep(activity, step);

        if (overlay == null) {
            dismissImmediate();
            overlay = new FrameLayout(activity);
            overlay.setClickable(true);
            overlay.setFocusable(true);
            if (LauncherBackground.isGlassActive(activity)) {
                overlay.setBackgroundColor(0xB809090C);
            } else {
                overlay.setBackgroundResource(R.drawable.bg_home_backdrop);
            }
            contentRoot.addView(overlay, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            overlay.setAlpha(0f);
            overlay.animate().alpha(1f).setDuration(240L).start();
            sOverlayRef = new WeakReference<>(overlay);
            sParentRef = new WeakReference<>(contentRoot);
        } else {
            overlay.removeAllViews();
        }

        // Subtle atmospheric neutral radial sheen for depth
        GradientDrawable glow = new GradientDrawable();
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glow.setGradientRadius(dp(activity, 520));
        glow.setColors(new int[]{0x18FFFFFF, 0x00000000});
        View sheen = new View(activity);
        sheen.setBackground(glow);
        overlay.addView(sheen, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Full-screen structured wrapper (clean top bar + centered scrollable body + bottom action bar)
        LinearLayout page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        int hPad = dp(activity, 28);
        int vPad = dp(activity, 18);
        page.setPadding(hPad, vPad, hPad, vPad);
        overlay.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ── Top Bar: Brand Logo + Step Progress Pills ────────────────────
        LinearLayout topBar = new LinearLayout(activity);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        ImageView logo = new ImageView(activity);
        logo.setImageResource(R.drawable.ic_cs_full);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(activity, 34), dp(activity, 34));
        logoLp.setMarginEnd(dp(activity, 10));
        topBar.addView(logo, logoLp);

        LinearLayout brandCol = new LinearLayout(activity);
        brandCol.setOrientation(LinearLayout.VERTICAL);
        TextView brand = new TextView(activity);
        brand.setText("CS LAUNCHER PLUS");
        brand.setTextColor(COL_TEXT);
        brand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        brand.setLetterSpacing(0.08f);
        brand.setTypeface(boldFont(activity));
        TextView brandSub = new TextView(activity);
        brandSub.setText("FIRST-TIME SETUP");
        brandSub.setTextColor(COL_TEXT_FAINT);
        brandSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        brandSub.setLetterSpacing(0.14f);
        brandCol.addView(brand);
        brandCol.addView(brandSub);
        topBar.addView(brandCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Step indicator dots + label
        LinearLayout stepWrap = new LinearLayout(activity);
        stepWrap.setOrientation(LinearLayout.HORIZONTAL);
        stepWrap.setGravity(Gravity.CENTER_VERTICAL);
        stepWrap.setBackground(glassOrSurface(activity, 0xFF141419, 99, COL_STROKE));
        stepWrap.setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 12), dp(activity, 6));
        for (int i = 0; i < 3; i++) {
            View dot = new View(activity);
            boolean active = i == step;
            boolean done = i < step;
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    dp(activity, active ? 22 : 7), dp(activity, 6));
            dlp.setMarginEnd(dp(activity, 5));
            dot.setBackground(box(activity, active ? COL_PLATINUM : (done ? COL_OK : 0x38FFFFFF), 99, 0));
            stepWrap.addView(dot, dlp);
            if (active) {
                dot.setScaleX(0.4f);
                dot.animate().scaleX(1f).setDuration(300L).setInterpolator(Motion.ENTER).start();
            }
        }
        TextView stepTxt = new TextView(activity);
        stepTxt.setText("STEP " + (step + 1) + " / 3");
        stepTxt.setTextColor(COL_TEXT_DIM);
        stepTxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        stepTxt.setLetterSpacing(0.08f);
        stepTxt.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stlp.setMarginStart(dp(activity, 4));
        stepWrap.addView(stepTxt, stlp);
        topBar.addView(stepWrap);
        page.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ── Centered Main Stage (fits phone landscape & portrait cleanly) ─
        FrameLayout stageHost = new FrameLayout(activity);
        LinearLayout.LayoutParams stageLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        stageLp.topMargin = dp(activity, 14);
        stageLp.bottomMargin = dp(activity, 12);
        page.addView(stageHost, stageLp);

        LinearLayout centerCard = new LinearLayout(activity);
        centerCard.setOrientation(LinearLayout.VERTICAL);
        centerCard.setBackground(glassOrSurface(activity, COL_SURFACE, 22, COL_STROKE));
        int cardPadH = dp(activity, 24);
        int cardPadV = dp(activity, 20);
        centerCard.setPadding(cardPadH, cardPadV, cardPadH, cardPadV);

        int maxW = Math.min(dp(activity, 760),
                Math.round(activity.getResources().getDisplayMetrics().widthPixels * 0.94f));
        FrameLayout.LayoutParams cclp = new FrameLayout.LayoutParams(
                maxW, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER);
        stageHost.addView(centerCard, cclp);

        // Header row inside card (icon badge + title + subtitle)
        LinearLayout headRow = new LinearLayout(activity);
        headRow.setOrientation(LinearLayout.HORIZONTAL);
        headRow.setGravity(Gravity.CENTER_VERTICAL);

        ImageView headIcon = new ImageView(activity);
        int headIconRes = step == STEP_RUNTIMES ? R.drawable.ic_pe_java
                : step == STEP_LOGIN ? R.drawable.ic_pe_person
                : R.drawable.ic_pe_cube;
        headIcon.setImageResource(headIconRes);
        headIcon.setColorFilter(COL_TEXT);
        headIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        headIcon.setPadding(dp(activity, 10), dp(activity, 10), dp(activity, 10), dp(activity, 10));
        headIcon.setBackground(box(activity, COL_SURFACE_ICON, 14, COL_STROKE));
        LinearLayout.LayoutParams hilp = new LinearLayout.LayoutParams(dp(activity, 46), dp(activity, 46));
        hilp.setMarginEnd(dp(activity, 14));
        headRow.addView(headIcon, hilp);

        LinearLayout headText = new LinearLayout(activity);
        headText.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(activity);
        title.setTextColor(COL_TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        title.setTypeface(boldFont(activity));
        TextView subtitle = new TextView(activity);
        subtitle.setTextColor(COL_TEXT_DIM);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        subtitle.setPadding(0, dp(activity, 2), 0, 0);
        headText.addView(title);
        headText.addView(subtitle);
        headRow.addView(headText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        centerCard.addView(headRow);

        View divider = new View(activity);
        divider.setBackgroundColor(0x22FFFFFF);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(activity, 1)));
        dlp.topMargin = dp(activity, 14);
        dlp.bottomMargin = dp(activity, 12);
        centerCard.addView(divider, dlp);

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        centerCard.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // ── Bottom Action Bar ────────────────────────────────────────────
        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams footLp = new LinearLayout.LayoutParams(
                maxW, ViewGroup.LayoutParams.WRAP_CONTENT);
        footLp.gravity = Gravity.CENTER_HORIZONTAL;

        TextView backBtn = makePillButton(activity, "Back", false);
        backBtn.setVisibility(step > STEP_RUNTIMES ? View.VISIBLE : View.INVISIBLE);
        backBtn.setOnClickListener(v -> showStep(activity, Math.max(STEP_RUNTIMES, step - 1)));
        footer.addView(backBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 44)));

        View footSpacer = new View(activity);
        footer.addView(footSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView skipBtn = makePillButton(activity, "Skip", false);
        TextView nextBtn = makePillButton(activity, "Continue", true);
        LinearLayout.LayoutParams nextLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 44));
        nextLp.setMarginStart(dp(activity, 10));
        footer.addView(skipBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 44)));
        footer.addView(nextBtn, nextLp);
        page.addView(footer, footLp);

        if (step == STEP_RUNTIMES) {
            title.setText(R.string.onboard_rt_title);
            subtitle.setText(R.string.onboard_rt_subtitle);
            buildRuntimeStep(activity, body, skipBtn, nextBtn, backBtn);
        } else if (step == STEP_LOGIN) {
            title.setText(R.string.onboard_login_title);
            subtitle.setText(R.string.onboard_login_subtitle);
            buildLoginStep(activity, body, skipBtn, nextBtn);
        } else {
            title.setText(R.string.onboard_profile_title);
            subtitle.setText(R.string.onboard_profile_subtitle);
            buildProfileStep(activity, body, skipBtn, nextBtn);
        }

        // Rich entrance animations
        Motion.popIn(logo, 0L, 0.72f);
        Motion.popIn(headIcon, 40L, 0.78f);
        if (switching) {
            centerCard.setAlpha(0f);
            centerCard.setTranslationX(dp(activity, 36));
            centerCard.animate().alpha(1f).translationX(0f)
                    .setDuration(280L).setInterpolator(Motion.ENTER).start();
        } else {
            Motion.riseIn(centerCard, 40L, 22f, 340L);
        }
        Motion.cascadeChildren(body, 90L, 55L, 16f);
        Motion.riseIn(footer, 140L, 14f, 280L);
    }

    private static TextView makePillButton(Context ctx, String label, boolean primary) {
        TextView b = new TextView(ctx);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        b.setTypeface(boldFont(ctx));
        b.setTextColor(primary ? COL_PLATINUM_TEXT : COL_TEXT);
        b.setPadding(dp(ctx, 22), 0, dp(ctx, 22), 0);
        b.setBackground(primary
                ? box(ctx, COL_PLATINUM, 13, 0xFFFFFFFF)
                : glassOrSurface(ctx, COL_SURFACE_ROW, 13, COL_STROKE));
        CSAnimationEngine.attachPressFeedback(b);
        return b;
    }

    private static void buildRuntimeStep(@NonNull LauncherActivity activity,
                                         @NonNull LinearLayout body,
                                         @NonNull TextView skipBtn,
                                         @NonNull TextView nextBtn,
                                         @NonNull TextView backBtn) {
        // Java 8 bundled row
        boolean j8 = MultiRTUtils.getExactJreName(8) != null;
        body.addView(makeRuntimeInfoRow(activity, "Java 8  ·  Legacy 1.8 – 1.16",
                j8 ? "Installed (Bundled)" : "Downloads automatically on launch", j8));

        final NewJREUtil.ExternalRuntime[] choices = new NewJREUtil.ExternalRuntime[]{
                NewJREUtil.ExternalRuntime.JRE_17,
                NewJREUtil.ExternalRuntime.JRE_21,
                NewJREUtil.ExternalRuntime.JRE_25
        };
        final String[] descs = new String[]{
                "Minecraft 1.17 – 1.20.4  ·  Classic modded & Fabric",
                "Recommended  ·  Minecraft 1.20.5 – 1.21.11",
                "Newest  ·  Minecraft 26.x+"
        };
        final List<CheckBox> boxes = new ArrayList<>();
        final List<TextView> statuses = new ArrayList<>();
        final List<LinearLayout> rows = new ArrayList<>();

        for (int i = 0; i < choices.length; i++) {
            final NewJREUtil.ExternalRuntime rt = choices[i];
            final boolean installed = MultiRTUtils.getExactJreName(rt.majorVersion) != null;
            final boolean preselect = !installed && rt == NewJREUtil.ExternalRuntime.JRE_21;

            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 16), dp(activity, 12));
            row.setBackground(glassOrSurface(activity, preselect ? 0xFF23232B : COL_SURFACE_ROW, 14,
                    preselect ? COL_PLATINUM : COL_STROKE));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(activity, 10);

            ImageView icon = new ImageView(activity);
            icon.setImageResource(R.drawable.ic_pe_java);
            icon.setColorFilter(installed ? COL_OK : COL_TEXT);
            icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            icon.setPadding(dp(activity, 8), dp(activity, 8), dp(activity, 8), dp(activity, 8));
            icon.setBackground(box(activity, COL_SURFACE_ICON, 11, COL_STROKE));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(activity, 40), dp(activity, 40));
            ilp.setMarginEnd(dp(activity, 12));
            row.addView(icon, ilp);

            LinearLayout txt = new LinearLayout(activity);
            txt.setOrientation(LinearLayout.VERTICAL);
            LinearLayout titleRow = new LinearLayout(activity);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = new TextView(activity);
            name.setText("Java " + rt.majorVersion);
            name.setTextColor(COL_TEXT);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            name.setTypeface(boldFont(activity));
            titleRow.addView(name);
            if (rt == NewJREUtil.ExternalRuntime.JRE_21) {
                TextView rec = new TextView(activity);
                rec.setText("RECOMMENDED");
                rec.setTextColor(COL_PLATINUM_TEXT);
                rec.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
                rec.setTypeface(boldFont(activity));
                rec.setLetterSpacing(0.06f);
                rec.setBackground(box(activity, COL_PLATINUM, 6, 0));
                rec.setPadding(dp(activity, 6), dp(activity, 2), dp(activity, 6), dp(activity, 2));
                LinearLayout.LayoutParams reclp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                reclp.setMarginStart(dp(activity, 8));
                titleRow.addView(rec, reclp);
            }
            TextView desc = new TextView(activity);
            desc.setText(descs[i]);
            desc.setTextColor(COL_TEXT_DIM);
            desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            txt.addView(titleRow);
            txt.addView(desc);
            row.addView(txt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView st = new TextView(activity);
            st.setText(installed ? "Installed" : "Select");
            st.setTextColor(installed ? COL_OK : COL_TEXT_FAINT);
            st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            st.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            stlp.setMarginEnd(dp(activity, 8));
            row.addView(st, stlp);

            CheckBox cb = new CheckBox(activity);
            cb.setButtonTintList(ColorStateList.valueOf(installed ? COL_OK : COL_PLATINUM));
            cb.setChecked(installed || preselect);
            cb.setEnabled(!installed);
            cb.setOnCheckedChangeListener((btn, checked) -> {
                if (installed) return;
                row.setBackground(glassOrSurface(activity,
                        checked ? 0xFF23232B : COL_SURFACE_ROW, 14,
                        checked ? COL_PLATINUM : COL_STROKE));
                st.setText(checked ? "Selected" : "Select");
                st.setTextColor(checked ? COL_PLATINUM : COL_TEXT_FAINT);
            });
            row.addView(cb);

            if (!installed && preselect) {
                st.setText("Selected");
                st.setTextColor(COL_PLATINUM);
            }

            CSAnimationEngine.attachPressFeedback(row);
            row.setOnClickListener(v -> {
                if (cb.isEnabled()) {
                    Motion.bounce(v);
                    cb.setChecked(!cb.isChecked());
                }
            });

            body.addView(row, rlp);
            boxes.add(cb);
            statuses.add(st);
            rows.add(row);
        }

        ProgressBar progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(COL_PLATINUM));
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 6));
        plp.topMargin = dp(activity, 14);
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
            backBtn.setEnabled(false);
            nextBtn.setAlpha(0.6f);
            nextBtn.setText("Downloading…");
            progress.setVisibility(View.VISIBLE);
            for (CheckBox b : boxes) b.setEnabled(false);

            CSLauncherApplication.sExecutorService.execute(() -> {
                for (int idx : selected) {
                    NewJREUtil.ExternalRuntime rt = choices[idx];
                    sMain.post(() -> {
                        statuses.get(idx).setText("Downloading…");
                        statuses.get(idx).setTextColor(COL_PLATINUM);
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
                        statuses.get(idx).setTextColor(success ? COL_OK : COL_ERR);
                        rows.get(idx).setBackground(glassOrSurface(activity,
                                COL_SURFACE_ROW, 14, success ? COL_OK : COL_ERR));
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

    private static View makeRuntimeInfoRow(Context ctx, String name, String status, boolean ok) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(glassOrSurface(ctx, 0xFF15151B, 13, COL_STROKE));
        row.setPadding(dp(ctx, 14), dp(ctx, 11), dp(ctx, 14), dp(ctx, 11));

        ImageView ic = new ImageView(ctx);
        ic.setImageResource(ok ? R.drawable.ic_pe_check : R.drawable.ic_pe_java);
        ic.setColorFilter(ok ? COL_OK : COL_TEXT_DIM);
        LinearLayout.LayoutParams iclp = new LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18));
        iclp.setMarginEnd(dp(ctx, 10));
        row.addView(ic, iclp);

        TextView t = new TextView(ctx);
        t.setText(name);
        t.setTextColor(COL_TEXT);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView s = new TextView(ctx);
        s.setText(status);
        s.setTextColor(ok ? COL_OK : COL_TEXT_DIM);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        row.addView(s);
        return row;
    }

    private static void buildLoginStep(@NonNull LauncherActivity activity,
                                       @NonNull LinearLayout body,
                                       @NonNull TextView skipBtn,
                                       @NonNull TextView nextBtn) {
        Account curAcc = Accounts.getCurrent();
        if (curAcc != null) {
            LinearLayout banner = new LinearLayout(activity);
            banner.setOrientation(LinearLayout.HORIZONTAL);
            banner.setGravity(Gravity.CENTER_VERTICAL);
            banner.setBackground(box(activity, 0x1F34D399, 13, 0x5534D399));
            banner.setPadding(dp(activity, 14), dp(activity, 11), dp(activity, 14), dp(activity, 11));
            ImageView chk = new ImageView(activity);
            chk.setImageResource(R.drawable.ic_pe_check);
            chk.setColorFilter(COL_OK);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(activity, 18), dp(activity, 18));
            clp.setMarginEnd(dp(activity, 10));
            banner.addView(chk, clp);
            TextView cur = new TextView(activity);
            cur.setText("Signed in as " + curAcc.username);
            cur.setTextColor(COL_OK);
            cur.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            cur.setTypeface(boldFont(activity));
            banner.addView(cur);
            body.addView(banner);
        }

        // Real authentic icons — keep Microsoft & Ely.by un-tinted!
        body.addView(makeIconActionCard(activity,
                R.drawable.ic_auth_ms, false,
                "Microsoft Account",
                "Play official online servers, Realms & cloud skins",
                "ONLINE",
                () -> {
                    dismissImmediate();
                    openFragment(activity, MicrosoftLoginFragment.class, MicrosoftLoginFragment.TAG);
                }));

        body.addView(makeIconActionCard(activity,
                R.drawable.ic_pe_person, true,
                "Local / Offline Account",
                "Instant username sign-in with CS Launcher skins & capes",
                "INSTANT",
                () -> {
                    dismissImmediate();
                    openFragment(activity, LocalLoginFragment.class, LocalLoginFragment.TAG);
                }));

        body.addView(makeIconActionCard(activity,
                R.drawable.ic_auth_elyby, false,
                "Ely.by Account",
                "Free community account with skins & authlib support",
                "FREE",
                () -> {
                    dismissImmediate();
                    openFragment(activity, ElyByLoginFragment.class, ElyByLoginFragment.TAG);
                }));

        skipBtn.setOnClickListener(v -> showStep(activity, STEP_PROFILE));
        nextBtn.setText("Continue");
        nextBtn.setOnClickListener(v -> showStep(activity, STEP_PROFILE));
    }

    private static void buildProfileStep(@NonNull LauncherActivity activity,
                                         @NonNull LinearLayout body,
                                         @NonNull TextView skipBtn,
                                         @NonNull TextView nextBtn) {
        body.addView(makeIconActionCard(activity,
                R.drawable.ic_pe_cube, true,
                "Create Minecraft Profile",
                "Pick any version (1.8.9 – 26.x), loader (Vanilla, Fabric, Forge, NeoForge, Quilt) & icon",
                "RECOMMENDED",
                () -> {
                    markDone(activity);
                    dismissCurrent();
                    try {
                        new CreateInstanceDialog(activity, null).show();
                    } catch (Throwable t) {
                        Toast.makeText(activity, "Open the profile picker on Home to create a profile", Toast.LENGTH_SHORT).show();
                    }
                }));

        LinearLayout tip = new LinearLayout(activity);
        tip.setOrientation(LinearLayout.VERTICAL);
        tip.setBackground(glassOrSurface(activity, 0xFF15151B, 13, COL_STROKE));
        tip.setPadding(dp(activity, 16), dp(activity, 13), dp(activity, 16), dp(activity, 13));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(activity, 12);
        TextView th = new TextView(activity);
        th.setText("Ready to play!");
        th.setTextColor(COL_TEXT);
        th.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        th.setTypeface(boldFont(activity));
        TextView tb = new TextView(activity);
        tb.setText("You can always manage Java runtimes, accounts, controls, and themes anytime from Settings.");
        tb.setTextColor(COL_TEXT_DIM);
        tb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tb.setPadding(0, dp(activity, 3), 0, 0);
        tip.addView(th);
        tip.addView(tb);
        body.addView(tip, tlp);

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

    private static View makeIconActionCard(Context ctx, int iconRes, boolean tintWhite,
                                           String title, String desc, String pillTag,
                                           Runnable onClick) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(glassOrSurface(ctx, COL_SURFACE_ROW, 16, COL_STROKE));
        row.setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 10);
        row.setLayoutParams(lp);

        ImageView ic = new ImageView(ctx);
        ic.setImageResource(iconRes);
        if (tintWhite) ic.setColorFilter(COL_TEXT);
        ic.setScaleType(ImageView.ScaleType.FIT_CENTER);
        ic.setPadding(dp(ctx, 10), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10));
        ic.setBackground(box(ctx, COL_SURFACE_ICON, 13, COL_STROKE_HI));
        LinearLayout.LayoutParams iclp = new LinearLayout.LayoutParams(dp(ctx, 48), dp(ctx, 48));
        iclp.setMarginEnd(dp(ctx, 14));
        row.addView(ic, iclp);

        LinearLayout txt = new LinearLayout(ctx);
        txt.setOrientation(LinearLayout.VERTICAL);
        LinearLayout titleRow = new LinearLayout(ctx);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextColor(COL_TEXT);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        t.setTypeface(boldFont(ctx));
        titleRow.addView(t);
        if (pillTag != null && !pillTag.isEmpty()) {
            TextView tag = new TextView(ctx);
            tag.setText(pillTag);
            tag.setTextColor(COL_TEXT_DIM);
            tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f);
            tag.setTypeface(boldFont(ctx));
            tag.setLetterSpacing(0.06f);
            tag.setBackground(box(ctx, 0xFF26262F, 6, COL_STROKE));
            tag.setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2));
            LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tagLp.setMarginStart(dp(ctx, 8));
            titleRow.addView(tag, tagLp);
        }
        TextView d = new TextView(ctx);
        d.setText(desc);
        d.setTextColor(COL_TEXT_DIM);
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        d.setPadding(0, dp(ctx, 2), 0, 0);
        txt.addView(titleRow);
        txt.addView(d);
        row.addView(txt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView arrow = new TextView(ctx);
        arrow.setText("›");
        arrow.setTextColor(COL_TEXT_DIM);
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f);
        arrow.setPadding(dp(ctx, 10), 0, dp(ctx, 2), 0);
        row.addView(arrow);

        CSAnimationEngine.attachPressFeedback(row);
        row.setOnClickListener(v -> {
            Motion.bounce(v);
            onClick.run();
        });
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
