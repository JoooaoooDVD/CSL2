package com.craftstudio.cslauncher.friends.call;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.friends.AvatarLoader;
import com.craftstudio.cslauncher.friends.FriendLinks;
import com.craftstudio.cslauncher.utils.CSAnimationEngine;
import com.craftstudio.cslauncher.utils.motion.Motion;

import java.util.Locale;

/**
 * Sleek dark obsidian glass Voice Call modal matching the redesigned CS Friends Hub.
 * Supports incoming (Accept/Decline), outgoing, connecting, and active (Mute/Speaker/End + timer).
 */
public final class CallOverlayDialog implements CallManager.Listener {
    @Nullable private static CallOverlayDialog sCurrent;

    private final Activity mActivity;
    private final CallManager mMgr;
    private final float mDp;
    @Nullable private AlertDialog mDialog;
    private TextView mStatusView, mMuteBtn, mSpeakerBtn, mAcceptBtn, mEndBtn;
    private LinearLayout mActiveRow, mIncomingRow;

    private CallOverlayDialog(@NonNull Activity activity) {
        mActivity = activity;
        mMgr = CallManager.get(activity);
        mDp = activity.getResources().getDisplayMetrics().density;
    }

    public static void show(@NonNull Activity activity) {
        if (sCurrent != null && sCurrent.mDialog != null && sCurrent.mDialog.isShowing()) {
            sCurrent.updateUi();
            return;
        }
        CallOverlayDialog d = new CallOverlayDialog(activity);
        sCurrent = d;
        d.build();
    }

    private void build() {
        LinearLayout root = new LinearLayout(mActivity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#161D2C"), Color.parseColor("#0E121B")}
        );
        bg.setCornerRadius(22 * mDp);
        bg.setStroke(Math.max(1, dp(1)), Color.parseColor("#2E3B56"));
        root.setBackground(bg);
        root.setPadding(dp(24), dp(24), dp(24), dp(22));

        // Crisp rounded player head with glowing ring
        ImageView head = new ImageView(mActivity);
        head.setBackground(box("#1F283A", "#38BDF8", 22));
        head.setPadding(dp(2), dp(2), dp(2), dp(2));
        AvatarLoader.applyRounding(head, dp(20));
        AvatarLoader.into(head, mMgr.peerName(), mMgr.peerName(), false);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(76), dp(76));
        hlp.bottomMargin = dp(12);
        root.addView(head, hlp);

        TextView name = new TextView(mActivity);
        name.setText(mMgr.peerName());
        name.setTextColor(Color.parseColor("#F8FAFC"));
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        name.setTypeface(null, Typeface.BOLD);
        root.addView(name);

        String numId = FriendLinks.numericId(mMgr.peerCode());
        if (!numId.isEmpty()) {
            TextView idTv = new TextView(mActivity);
            idTv.setText("ID  " + numId);
            idTv.setTextColor(Color.parseColor("#64748B"));
            idTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            idTv.setTypeface(Typeface.MONOSPACE);
            root.addView(idTv);
        }

        mStatusView = new TextView(mActivity);
        mStatusView.setTextColor(Color.parseColor("#7DD3FC"));
        mStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        mStatusView.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(8);
        slp.bottomMargin = dp(18);
        root.addView(mStatusView, slp);

        // Incoming actions
        mIncomingRow = new LinearLayout(mActivity);
        mIncomingRow.setOrientation(LinearLayout.HORIZONTAL);
        mIncomingRow.setGravity(Gravity.CENTER);
        mAcceptBtn = pill("Accept", "#065F46", "#34D399", "#ECFDF5", v -> {
            if (ContextCompat.checkSelfPermission(mActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(mActivity, new String[]{Manifest.permission.RECORD_AUDIO}, 0x5C71);
                return;
            }
            Motion.bounce(v);
            mMgr.acceptCall();
        });
        TextView declineBtn = pill("Decline", "#7F1D1D", "#F87171", "#FEF2F2", v -> mMgr.declineCall());
        mAcceptBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(120), dp(44)));
        declineBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(120), dp(44)));
        mIncomingRow.addView(mAcceptBtn);
        mIncomingRow.addView(gap(12));
        mIncomingRow.addView(declineBtn);
        root.addView(mIncomingRow);

        // Outgoing / Active actions
        mActiveRow = new LinearLayout(mActivity);
        mActiveRow.setOrientation(LinearLayout.HORIZONTAL);
        mActiveRow.setGravity(Gravity.CENTER);
        mMuteBtn = pill("Mute", "#1E2638", "#3B4A68", "#E2E8F0", v -> { Motion.bounce(v); mMgr.toggleMute(); });
        mSpeakerBtn = pill("Speaker", "#1E2638", "#3B4A68", "#E2E8F0", v -> { Motion.bounce(v); mMgr.toggleSpeaker(); });
        mEndBtn = pill("End", "#7F1D1D", "#F87171", "#FEF2F2", v -> mMgr.endCall());
        mMuteBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(86), dp(42)));
        mSpeakerBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(92), dp(42)));
        mEndBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(86), dp(42)));
        mActiveRow.addView(mMuteBtn);
        mActiveRow.addView(gap(8));
        mActiveRow.addView(mSpeakerBtn);
        mActiveRow.addView(gap(8));
        mActiveRow.addView(mEndBtn);
        root.addView(mActiveRow);

        mDialog = new AlertDialog.Builder(mActivity).setView(root).setCancelable(true).create();
        mDialog.setOnDismissListener(d -> {
            mMgr.removeListener(this);
            if (sCurrent == this) sCurrent = null;
        });
        mMgr.addListener(this);
        updateUi();
        mDialog.show();
        Window w = mDialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setWindowAnimations(R.style.Animation_CS_Dialog);
            w.setLayout(dp(330), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        CSAnimationEngine.animateDialogContentView(root);
    }

    @Override
    public void onCallStateChanged(@NonNull CallManager mgr) {
        if (mgr.state() == CallManager.State.IDLE || mgr.state() == CallManager.State.ENDED) {
            if (mDialog != null && mDialog.isShowing()) mDialog.dismiss();
            return;
        }
        updateUi();
    }

    private void updateUi() {
        CallManager.State st = mMgr.state();
        if (st == CallManager.State.INCOMING) {
            mIncomingRow.setVisibility(View.VISIBLE);
            mActiveRow.setVisibility(View.GONE);
            mStatusView.setText("Incoming voice call…");
            mStatusView.setTextColor(Color.parseColor("#34D399"));
        } else {
            mIncomingRow.setVisibility(View.GONE);
            mActiveRow.setVisibility(View.VISIBLE);
            if (st == CallManager.State.ACTIVE) {
                long secs = Math.max(0L, (System.currentTimeMillis() - mMgr.activeSinceMs()) / 1000L);
                mStatusView.setText(String.format(Locale.US, "Connected  ·  %02d:%02d", secs / 60, secs % 60));
                mStatusView.setTextColor(Color.parseColor("#34D399"));
            } else {
                mStatusView.setText(mMgr.statusText() == null ? "Calling…" : mMgr.statusText());
                mStatusView.setTextColor(Color.parseColor("#7DD3FC"));
            }
            mMuteBtn.setText(mMgr.isMuted() ? "Unmute" : "Mute");
            mMuteBtn.setBackground(mMgr.isMuted() ? box("#422006", "#F59E0B", 12) : box("#1E2638", "#3B4A68", 12));
            mSpeakerBtn.setText(mMgr.isSpeaker() ? "Speaker ON" : "Speaker");
            mSpeakerBtn.setBackground(mMgr.isSpeaker() ? box("#0C4A6E", "#38BDF8", 12) : box("#1E2638", "#3B4A68", 12));
        }
    }

    private TextView pill(String text, String bg, String stroke, String fg, View.OnClickListener l) {
        TextView t = new TextView(mActivity);
        t.setText(text);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(Color.parseColor(fg));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        t.setTypeface(null, Typeface.BOLD);
        t.setBackground(box(bg, stroke, 12));
        CSAnimationEngine.attachPressFeedback(t);
        t.setOnClickListener(l);
        return t;
    }

    private GradientDrawable box(String fill, String stroke, float rDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fill));
        gd.setCornerRadius(rDp * mDp);
        gd.setStroke(Math.max(1, dp(1)), Color.parseColor(stroke));
        return gd;
    }

    private View gap(int d) {
        View v = new View(mActivity);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(d), 1));
        return v;
    }

    private int dp(int v) { return Math.round(v * mDp); }
}
