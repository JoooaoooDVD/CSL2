package com.craftstudio.cslauncher.utils;

import android.animation.AnimatorInflater;
import android.animation.StateListAnimator;
import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Looper;
import android.transition.Fade;
import android.transition.Transition;
import android.transition.TransitionSet;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;
import android.view.animation.LayoutAnimationController;
import android.widget.PopupWindow;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.utils.motion.Motion;

/**
 * CSAnimationEngine - the single, lightweight animation engine of CS Launcher Plus.
 *
 * <p>Every non-trivial motion entry point in the launcher routes through this class so
 * timings, interpolators, cancellation behaviour and cleanup live in exactly one place.
 * The engine only ever animates alpha / translation / scale (GPU-composited properties,
 * no layout passes), keeps durations short (90-260ms) and always respects the user's
 * animation-type preferences ({@link AnimationManager}) plus the system
 * "remove animations" accessibility setting.
 *
 * <p>Design rules baked into every method:
 * <ul>
 *   <li>the action itself is never delayed - animations are visual polish only;</li>
 *   <li>a new animation request on the same view always cancels the previous one first,
 *       so repeated calls replace each other predictably;</li>
 *   <li>no listeners or callbacks are retained past the animation, so destroyed views
 *       cannot be updated and nothing leaks;</li>
 *   <li>when animations are disabled, every method degrades to the instant state change
 *       (feedback is preserved, motion is not);</li>
 *   <li>layout animations are configured through {@link #applyListEntrance(ViewGroup)}
 *       only - see that method for the strict rules that keep ViewGroup.dispatchDraw()
 *       out of the framework's unguarded LayoutAnimationController.isDone() read.</li>
 * </ul>
 */
public final class CSAnimationEngine {

    /** Restore timing of the shared press animator (res/animator/cs_press_scale.xml) */
    public static final long DURATION_PRESS = 220L;
    /** Shortest transition: value refresh, quick fades */
    public static final long DURATION_FAST = 140L;
    /** Standard transition: list/screen entrances, dialog content */
    public static final long DURATION_NORMAL = 260L;
    /** Quick-settings value pulse - deliberately snappier than a transition */
    public static final long DURATION_VALUE_PULSE = 160L;

    /** Material 3 emphasized decelerate - entrances */
    private static final Interpolator ENTER = Motion.ENTER;
    /** Material 3 emphasized accelerate - exits */
    private static final Interpolator EXIT = Motion.EXIT;
    /** Material 3 standard easing - in-place changes */
    private static final Interpolator STANDARD = Motion.STANDARD;

    /** Screen transitions move a short fixed distance instead of a full screen width:
     *  less pixel travel per frame = smoother on low-end phones, and it reads as "depth". */
    private static final float SCREEN_SHIFT_DP = 24f;
    private static final float POPUP_RISE_DP = 14f;
    private static final float SMALL_RISE_DP = 6f;

    private CSAnimationEngine() {}

    // ─── Gating (single source of truth: the user's animation preferences) ─────

    /** @return whether animations of this type should play right now */
    public static boolean enabled(@NonNull Context context, @NonNull String type) {
        return AnimationManager.isEnabled(context, type);
    }

    // ─── Button / card press feedback ──────────────────────────────────────────

    /**
     * Attaches the shared CS spring press animator to a view that does not have one yet.
     * Idempotent (a tag/state check keeps repeated binds from stacking animators) and
     * gated by the TYPE_BUTTONS preference. XML-declared views that already carry
     * {@code ?attr/csPressAnimator} are left untouched, so nested clickables never get
     * conflicting scale animations.
     */
    public static void attachPressFeedback(@Nullable View view) {
        if (view == null) return;
        if (view.getStateListAnimator() != null) return;
        Context context = view.getContext();
        if (context == null || !enabled(context, AnimationManager.TYPE_BUTTONS)) return;
        try {
            StateListAnimator animator =
                    AnimatorInflater.loadStateListAnimator(context, R.animator.cs_press_scale);
            view.setStateListAnimator(animator);
        } catch (Exception ignored) {
            // A missing animator must never break binding a row - press ripple still works
        }
    }

    // ─── Popup / dropdown transitions ──────────────────────────────────────────

    /**
     * Installs the shared entrance/dismissal transition on a popup (profile dropdown,
     * other drop-downs). Returns the transition in use so callers that must temporarily
     * suppress it (instant dismiss) can restore the exact same instance, or null when
     * popup animations are disabled or unsupported.
     */
    @Nullable
    public static Transition applyPopupTransition(@NonNull Context context, @NonNull PopupWindow popup) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null;
        if (!enabled(context, AnimationManager.TYPE_DIALOGS)) {
            popup.setEnterTransition(null);
            popup.setExitTransition(null);
            return null;
        }
        float rise = POPUP_RISE_DP * context.getResources().getDisplayMetrics().density;
        TransitionSet enter = new TransitionSet();
        enter.setOrdering(TransitionSet.ORDERING_TOGETHER);
        ShortSlide slideIn = new ShortSlide(0f, rise);
        slideIn.setDuration(DURATION_NORMAL);
        slideIn.setInterpolator(ENTER);
        Fade fadeIn = new Fade(Fade.IN);
        fadeIn.setDuration(DURATION_FAST);
        fadeIn.setInterpolator(STANDARD);
        enter.addTransition(slideIn);
        enter.addTransition(fadeIn);
        TransitionSet exit = new TransitionSet();
        exit.setOrdering(TransitionSet.ORDERING_TOGETHER);
        ShortSlide slideOut = new ShortSlide(0f, rise * 0.6f);
        slideOut.setDuration(DURATION_FAST);
        slideOut.setInterpolator(EXIT);
        Fade fadeOut = new Fade(Fade.OUT);
        fadeOut.setDuration(DURATION_FAST);
        fadeOut.setInterpolator(EXIT);
        exit.addTransition(slideOut);
        exit.addTransition(fadeOut);
        popup.setEnterTransition(enter);
        popup.setExitTransition(exit);
        return enter;
    }

    // ─── Dialog entrance (content-level, runs with the themed window animation) ─

    /**
     * Plays the shared content entrance on a dialog's content view: a short fade with a
     * tiny rise. Runs together with the themed window scale/fade (Animation.CS.Dialog),
     * giving every dialog - confirmation, delete, version picker, theme color, quick
     * settings - one consistent entrance language. Safe to call repeatedly.
     */
    public static void animateDialogContentView(@Nullable View content) {
        if (content == null) return;
        Context context = content.getContext();
        if (context == null || !enabled(context, AnimationManager.TYPE_DIALOGS)) return;
        content.animate().cancel();
        float rise = SMALL_RISE_DP * context.getResources().getDisplayMetrics().density;
        content.setAlpha(0.35f);
        content.setTranslationY(rise);
        content.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(DURATION_NORMAL)
                .setInterpolator(ENTER)
                .setListener(null)
                .start();
    }

    // ─── Navigation transitions (fragment screens) ─────────────────────────────

    /** Forward: the new screen comes in from the end edge over a short distance with a fade */
    @NonNull
    public static androidx.transition.Transition makeFragmentForwardEnter() {
        return new SafeSlideFade(true, SCREEN_SHIFT_DP, DURATION_NORMAL + 20L, ENTER);
    }

    /** Forward: the old screen drifts gently left and fades out smoothly (no overlay copy) */
    @NonNull
    public static androidx.transition.Transition makeFragmentForwardExit() {
        return new SafeSlideFade(false, -SCREEN_SHIFT_DP * 0.45f, 170L, EXIT);
    }

    /** Back: the screen underneath glides back from depth and fades in (no overlay copy) */
    @NonNull
    public static androidx.transition.Transition makeFragmentBackEnter() {
        return new SafeSlideFade(true, -SCREEN_SHIFT_DP * 0.45f, 220L, ENTER);
    }

    /** Back: the top screen slips back toward the end edge and fades (no overlay copy) */
    @NonNull
    public static androidx.transition.Transition makeFragmentBackExit() {
        return new SafeSlideFade(false, SCREEN_SHIFT_DP * 0.7f, 170L, EXIT);
    }

    /**
     * Crash-safe GPU-composited fragment slide + fade transition.
     *
     * <p>Extends {@link androidx.transition.Transition} directly (NOT {@code Visibility}), so
     * AndroidX never calls {@code TransitionUtils.copyViewImage()} → {@code ViewGroupOverlay.add()}
     * → {@code AdapterView.removeView()}, which crashes with {@code UnsupportedOperationException}
     * on fragments containing {@code Spinner} / {@code ListView} / {@code GridView}.</p>
     */
    private static final class SafeSlideFade extends androidx.transition.Transition {
        private static final String PROP_VISIBLE = "cs:safe:visible";
        private final boolean mEntering;
        private final float mShiftDp;

        SafeSlideFade(boolean entering, float shiftDp, long durationMs, @NonNull Interpolator interpolator) {
            mEntering = entering;
            mShiftDp = shiftDp;
            setDuration(durationMs);
            setInterpolator(interpolator);
        }

        private float shift(@NonNull View view) {
            float px = mShiftDp * view.getResources().getDisplayMetrics().density;
            boolean rtl = androidx.core.view.ViewCompat.getLayoutDirection(view) == androidx.core.view.ViewCompat.LAYOUT_DIRECTION_RTL;
            return rtl ? -px : px;
        }

        private static boolean isUnsafeTarget(@NonNull ViewGroup sceneRoot, @Nullable View view) {
            if (view == null) return true;
            if (view instanceof android.widget.AdapterView
                    || view.getParent() instanceof android.widget.AdapterView) return true;
            // Animate ONLY the fragment's root view (direct child of sceneRoot) so nested
            // children never double-translate or stack alpha, and AdapterViews are never touched.
            return view.getParent() != sceneRoot;
        }

        @Override
        public void captureStartValues(@NonNull androidx.transition.TransitionValues transitionValues) {
            transitionValues.values.put(PROP_VISIBLE, transitionValues.view.getVisibility() == View.VISIBLE);
        }

        @Override
        public void captureEndValues(@NonNull androidx.transition.TransitionValues transitionValues) {
            transitionValues.values.put(PROP_VISIBLE, transitionValues.view.getVisibility() == View.VISIBLE);
        }

        @Override
        @Nullable
        public android.animation.Animator createAnimator(
                @NonNull ViewGroup sceneRoot,
                @Nullable androidx.transition.TransitionValues startValues,
                @Nullable androidx.transition.TransitionValues endValues
        ) {
            if (mEntering) {
                if (endValues == null || isUnsafeTarget(sceneRoot, endValues.view)) return null;
                boolean wasVis = startValues != null && Boolean.TRUE.equals(startValues.values.get(PROP_VISIBLE));
                boolean isVis = Boolean.TRUE.equals(endValues.values.get(PROP_VISIBLE));
                if (!isVis || (startValues != null && wasVis)) return null;
                final View view = endValues.view;
                final float fromX = shift(view);
                view.setTranslationX(fromX);
                view.setAlpha(0f);
                android.animation.ObjectAnimator tx = android.animation.ObjectAnimator.ofFloat(view, View.TRANSLATION_X, fromX, 0f);
                android.animation.ObjectAnimator al = android.animation.ObjectAnimator.ofFloat(view, View.ALPHA, 0f, 1f);
                android.animation.AnimatorSet set = new android.animation.AnimatorSet();
                set.playTogether(tx, al);
                set.addListener(new android.animation.AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(android.animation.Animator animation) {
                        view.setTranslationX(0f);
                        view.setAlpha(1f);
                    }
                    @Override public void onAnimationCancel(android.animation.Animator animation) {
                        view.setTranslationX(0f);
                        view.setAlpha(1f);
                    }
                });
                return set;
            } else {
                if (startValues == null || isUnsafeTarget(sceneRoot, startValues.view)) return null;
                boolean wasVis = Boolean.TRUE.equals(startValues.values.get(PROP_VISIBLE));
                boolean isVis = endValues != null && Boolean.TRUE.equals(endValues.values.get(PROP_VISIBLE));
                if (!wasVis || isVis) return null;
                final View view = startValues.view;
                final float toX = shift(view);
                android.animation.ObjectAnimator tx = android.animation.ObjectAnimator.ofFloat(view, View.TRANSLATION_X, 0f, toX);
                android.animation.ObjectAnimator al = android.animation.ObjectAnimator.ofFloat(view, View.ALPHA, 1f, 0f);
                android.animation.AnimatorSet set = new android.animation.AnimatorSet();
                set.playTogether(tx, al);
                set.addListener(new android.animation.AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(android.animation.Animator animation) {
                        view.setTranslationX(0f);
                        view.setAlpha(1f);
                    }
                    @Override public void onAnimationCancel(android.animation.Animator animation) {
                        view.setTranslationX(0f);
                        view.setAlpha(1f);
                    }
                });
                return set;
            }
        }
    }

    /** Framework-transition twin of {@link ShortSlideX} for popup windows (fixed pixel offsets). */
    private static final class ShortSlide extends android.transition.Visibility {
        private final float mDx, mDy;

        ShortSlide(float dx, float dy) { mDx = dx; mDy = dy; }

        @Override
        public android.animation.Animator onAppear(ViewGroup sceneRoot, View view,
                android.transition.TransitionValues startValues, android.transition.TransitionValues endValues) {
            if (view == null) return null;
            view.setTranslationX(mDx);
            view.setTranslationY(mDy);
            android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofPropertyValuesHolder(view,
                    android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_X, mDx, 0f),
                    android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, mDy, 0f));
            a.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator animation) {
                    view.setTranslationX(0f); view.setTranslationY(0f);
                }
            });
            return a;
        }

        @Override
        public android.animation.Animator onDisappear(ViewGroup sceneRoot, View view,
                android.transition.TransitionValues startValues, android.transition.TransitionValues endValues) {
            if (view == null) return null;
            android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofPropertyValuesHolder(view,
                    android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_X, 0f, mDx),
                    android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, 0f, mDy));
            a.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator animation) {
                    view.setTranslationX(0f); view.setTranslationY(0f);
                }
            });
            return a;
        }
    }

    // ─── Theme / window transitions ────────────────────────────────────────────

    /**
     * Applies the activity window transition for the current preference state.
     * Called for every activity before its content view exists, so screen changes
     * (including theme re-application on the next launch) share one visual language.
     */
    public static void applyWindowAnimations(@NonNull Activity activity) {
        activity.getWindow().setWindowAnimations(
                enabled(activity, AnimationManager.TYPE_SCREENS)
                        ? R.style.Animation_CS_Activity
                        : R.style.Animation_CS_ActivityNone);
    }

    // ─── Lightweight list-item appearance (CRASH-SAFE layout entrance) ─────────

    /**
     * Lets the items of a list enter one after the other, exactly once.
     *
     * <p><b>Why this method is the ONLY sanctioned way to touch a view's layout
     * animation.</b> ViewGroup.dispatchDraw() ends with an <i>unguarded</i>
     * {@code mLayoutAnimationController.isDone()} read whenever FLAG_ANIMATION_DONE and
     * FLAG_NOTIFY_ANIMATION_LISTENER are both clear, and the RUN_ANIMATION block reads
     * the controller unguarded as well. {@code setLayoutAnimation(null)} clears the
     * field but leaves those flags dirty, so an external null write - immediate,
     * deferred with post(), listener-driven or from another thread - lands the next
     * draw pass inside the framework and throws the reported
     * {@code NullPointerException: LayoutAnimationController.isDone()} (seen on both
     * ListView/AbsListView and RecyclerView draw paths).
     *
     * <p>Therefore:
     * <ul>
     *   <li>mutations are always serialized onto the UI thread (a draw can only happen
     *       there, so no write can land between the framework's field reads);</li>
     *   <li>the controller is <b>never</b> cleared - only a non-null controller is ever
     *       written. When content animations are off, nothing is applied: a stale
     *       controller from an earlier enabled state is inert because the framework
     *       only (re)starts a stagger from setLayoutAnimation(non-null);</li>
     *   <li>the framework itself completes the animation and settles its flags, so a
     *       single apply gives one self-cleaning enter pass - recycling, data changes
     *       and fragment navigation can never re-trigger it.</li>
     * </ul>
     */
    public static void applyListEntrance(@Nullable ViewGroup list) {
        if (list == null) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            // Cross-thread writes are the other way to race dispatchDraw: hop to UI
            list.post(() -> applyListEntrance(list));
            return;
        }
        Context context = list.getContext();
        if (context == null) return;
        if (!enabled(context, AnimationManager.TYPE_CONTENT)) {
            // Deliberately NOT setLayoutAnimation(null) - see the method doc
            return;
        }
        LayoutAnimationController controller =
                AnimationUtils.loadLayoutAnimation(context, R.anim.cs_layout_list);
        if (controller == null) return;
        list.setLayoutAnimation(controller);
    }

    // ─── Staggered container entrance (sidebar, card rows) ─────────────────────

    /**
     * Makes the direct children of a layout slide in from the start (left) one after
     * another. Horizontal motion matches the landscape sidebar; the stagger is capped
     * so a full screen of buttons still animates smoothly on low-end devices.
     * Cancels each child's previous animation first, so repeated calls replace cleanly.
     */
    public static void staggerChildren(@Nullable ViewGroup parent) {
        if (parent == null) return;
        Context context = parent.getContext();
        if (context == null || !enabled(context, AnimationManager.TYPE_CONTENT)) return;
        float offset = 10f * parent.getResources().getDisplayMetrics().density;
        int shown = 0;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) continue;
            child.animate().cancel();
            child.setAlpha(0f);
            child.setTranslationX(-offset);
            child.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setStartDelay(Math.min(shown, 12) * 20L)
                    .setDuration(DURATION_NORMAL)
                    .setInterpolator(ENTER)
                    .start();
            shown++;
        }
    }

    // ─── Quick-settings value refresh ──────────────────────────────────────────

    /**
     * Updates a live value (RAM, Java runtime, renderer, control layout ...) and gives
     * it a brief fade pulse when - and only when - the text actually changed. The text
     * is always set first, so the information never depends on the animation.
     */
    public static void animateValueRefresh(@NonNull TextView target, @NonNull CharSequence value) {
        CharSequence current = target.getText();
        boolean changed = current == null || !value.toString().contentEquals(current);
        target.setText(value);
        if (!changed) return;
        Context context = target.getContext();
        if (context == null || !enabled(context, AnimationManager.TYPE_CONTENT)) return;
        target.animate().cancel();
        target.setAlpha(0.35f);
        target.animate()
                .alpha(1f)
                .setDuration(DURATION_VALUE_PULSE)
                .setInterpolator(STANDARD)
                .setListener(null)
                .start();
    }

    // ─── Loading / progress state transitions ──────────────────────────────────

    /** Shows a loading view with a quick fade. Degrades to a plain show when disabled. */
    public static void showLoading(@Nullable View view) {
        if (view == null) return;
        view.animate().cancel();
        Context context = view.getContext();
        if (context == null || !enabled(context, AnimationManager.TYPE_CONTENT)) {
            view.setAlpha(1f);
            view.setVisibility(View.VISIBLE);
            return;
        }
        view.setAlpha(0f);
        view.setVisibility(View.VISIBLE);
        view.animate()
                .alpha(1f)
                .setDuration(DURATION_FAST)
                .setInterpolator(STANDARD)
                .setListener(null)
                .start();
    }

    /**
     * Lightweight in-place fade for content swaps: profile icon/background previews and
     * home banner artwork changes. Alpha only - no layout pass, no decoding - and like
     * every engine method it cancels any previous animation on the same view first.
     */
    public static void animateImageSwap(@Nullable ImageView target) {
        if (target == null) return;
        Context context = target.getContext();
        if (context == null || !enabled(context, AnimationManager.TYPE_CONTENT)) return;
        target.animate().cancel();
        target.setAlpha(0.3f);
        target.animate()
                .alpha(1f)
                .setDuration(DURATION_FAST)
                .setInterpolator(STANDARD)
                .setListener(null)
                .start();
    }

    /**
     * Hides a loading view with a quick fade, then marks it GONE in the end action.
     * If the animation is cancelled (screen closing, replaced by {@link #showLoading}),
     * the next request on the same view starts from a known state - no stale callbacks
     * can touch a destroyed screen because no listener is retained.
     */
    public static void hideLoading(@Nullable View view) {
        if (view == null) return;
        if (view.getVisibility() == View.GONE) return;
        view.animate().cancel();
        Context context = view.getContext();
        if (context == null || !enabled(context, AnimationManager.TYPE_CONTENT)) {
            view.setAlpha(1f);
            view.setVisibility(View.GONE);
            return;
        }
        view.animate()
                .alpha(0f)
                .setDuration(DURATION_FAST)
                .setInterpolator(EXIT)
                .withEndAction(() -> {
                    view.setVisibility(View.GONE);
                    view.setAlpha(1f);
                })
                .start();
    }
}
