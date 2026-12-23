package com.craftstudio.cslauncher.friends.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.authenticator.accounts.Account;
import com.craftstudio.cslauncher.authenticator.accounts.Accounts;
import com.craftstudio.cslauncher.e4mc.CsRelayNative;
import com.craftstudio.cslauncher.e4mc.E4mcPublisher;
import com.craftstudio.cslauncher.e4mc.HostSettings;
import com.craftstudio.cslauncher.friends.AvatarLoader;
import com.craftstudio.cslauncher.friends.call.CallManager;
import com.craftstudio.cslauncher.friends.call.CallOverlayDialog;
import com.craftstudio.cslauncher.friends.CsAccount;
import com.craftstudio.cslauncher.friends.FriendLinks;
import com.craftstudio.cslauncher.friends.FriendsClient;
import com.craftstudio.cslauncher.friends.GlobalChatApi;
import com.craftstudio.cslauncher.friends.JoinWorld;
import com.craftstudio.cslauncher.friends.RemoteSkins;
import com.craftstudio.cslauncher.utils.CSAnimationEngine;
import com.craftstudio.cslauncher.utils.LauncherBackground;
import com.craftstudio.cslauncher.utils.motion.Motion;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Redesigned CS Friends Hub for CS Launcher Plus 1.7.
 *
 * <p>Dark obsidian glass aesthetic with smooth mobile-friendly animations, segmented pill tabs
 * (Friends · Global Chat · Requests · Host), real rounded Minecraft player heads everywhere
 * (via {@link AvatarLoader}), integrated Global Chat with free {@code PLUS} badge, numeric
 * 8-digit Friend IDs, {@code go.craftstudios.site} short links, and live world hosting controls.</p>
 */
public final class FriendsPanel implements FriendsClient.Listener, E4mcPublisher.Listener, RemoteSkins.HeadListener {

    public interface Host {
        @NonNull Activity activity();
        boolean inGame();
        void onCloseRequested();
    }

    private static final int TAB_FRIENDS = 0;
    private static final int TAB_GLOBAL = 1;
    private static final int TAB_REQUESTS = 2;
    private static final int TAB_HOST = 3;
    private static final long GLOBAL_REFRESH_MS = 4000L;

    /** Photo picker result code (activities forward their onActivityResult here). */
    public static final int REQ_PHOTO = 0x5C50;
    @Nullable private static java.lang.ref.WeakReference<FriendsPanel> sActive;

    private final View mRoot;
    private final Host mHost;
    private final Context mCtx;
    private final float mDp;

    private final LinearLayout mContent;
    private final ScrollView mScroll;
    private final View mTabScroll;
    private final LinearLayout mTabBar;
    private final View mBack, mClose, mComposer;
    private final TextView mTitle, mSubtitle, mSend;
    private final EditText mInput;
    private final View mReplyBar, mAttach;
    @Nullable private final TextView mGif;
    private final TextView mReplyTitle, mReplyBody;

    private final FriendsClient mClient = FriendsClient.get();
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ExecutorService mGlobalIo = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cs-fp-global");
        t.setDaemon(true);
        return t;
    });

    private int mTab = TAB_FRIENDS;
    @Nullable private String mChatWith, mChatName;
    private boolean mShown, mBusy, mSendingPhoto, mGlobalSending, mGlobalLoading;
    private int mLastChatCount = -1;
    private long mLastGlobalMsgId = -1L;
    private boolean mAnimateNextRender = true;
    @Nullable private String mGlobalError;
    @NonNull private List<GlobalChatApi.Message> mGlobalMessages = Collections.emptyList();
    @Nullable private FriendsClient.Message mReplyTo;
    @Nullable private GlobalChatApi.Message mGlobalReplyTo;

    private final Runnable mGlobalPoll = new Runnable() {
        @Override
        public void run() {
            if (!mShown || mTab != TAB_GLOBAL || mChatWith != null) return;
            fetchGlobalMessages(false);
            mMain.postDelayed(this, GLOBAL_REFRESH_MS);
        }
    };

    private final CallManager.Listener mCallListener = this::onCallStateChanged;

    private void onCallStateChanged(@NonNull CallManager mgr) {
        if (mShown) {
            if (mgr.state() == CallManager.State.INCOMING) {
                try { CallOverlayDialog.show(mHost.activity()); } catch (Throwable ignored) {}
            }
            if (mChatWith == null && mTab != TAB_GLOBAL) render();
        }
    }

    public FriendsPanel(@NonNull View root, @NonNull Host host) {
        mRoot = root;
        mHost = host;
        mCtx = root.getContext();
        mDp = mCtx.getResources().getDisplayMetrics().density;

        mContent = root.findViewById(R.id.fp_content);
        mScroll = root.findViewById(R.id.fp_scroll);
        mTabScroll = root.findViewById(R.id.fp_tab_scroll);
        mTabBar = root.findViewById(R.id.fp_tab_bar);
        mBack = root.findViewById(R.id.fp_back);
        mClose = root.findViewById(R.id.fp_close);
        mComposer = root.findViewById(R.id.fp_composer);
        mTitle = root.findViewById(R.id.fp_title);
        mSubtitle = root.findViewById(R.id.fp_subtitle);
        mSend = root.findViewById(R.id.fp_send);
        mInput = root.findViewById(R.id.fp_input);
        mReplyBar = root.findViewById(R.id.fp_reply_bar);
        mReplyTitle = root.findViewById(R.id.fp_reply_title);
        mReplyBody = root.findViewById(R.id.fp_reply_body);
        mAttach = root.findViewById(R.id.fp_attach);
        mGif = root.findViewById(R.id.fp_gif);

        // Style shared chrome for CS Launcher Plus neutral obsidian/glass hub
        if (mTabBar != null) {
            mTabBar.setBackground(glassBox("#111115", "#2E2E35", 14));
        }
        styleComposerChrome();

        mBack.setOnClickListener(v -> closeChat());
        mClose.setOnClickListener(v -> host.onCloseRequested());
        View refreshBtn = root.findViewById(R.id.fp_refresh);
        if (refreshBtn != null) {
            CSAnimationEngine.attachPressFeedback(refreshBtn);
            refreshBtn.setOnClickListener(v -> {
                v.animate().rotationBy(360f).setDuration(480).setInterpolator(Motion.STANDARD).start();
                if (mTab == TAB_GLOBAL && mChatWith == null) {
                    fetchGlobalMessages(true);
                } else {
                    mClient.refreshNow();
                    render();
                }
            });
        }
        CSAnimationEngine.attachPressFeedback(mBack);
        CSAnimationEngine.attachPressFeedback(mClose);
        CSAnimationEngine.attachPressFeedback(mAttach);
        if (mGif != null) {
            CSAnimationEngine.attachPressFeedback(mGif);
            mGif.setOnClickListener(v -> openGlobalGifPicker());
        }
        CSAnimationEngine.attachPressFeedback(mSend);

        root.findViewById(R.id.fp_reply_close).setOnClickListener(v -> {
            if (mTab == TAB_GLOBAL && mChatWith == null) setGlobalReply(null);
            else setReply(null);
        });
        mAttach.setOnClickListener(v -> showAttachMenu());
        mSend.setOnClickListener(v -> onSendClicked());
        mInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                onSendClicked();
                return true;
            }
            return false;
        });
    }

    private void styleComposerChrome() {
        mInput.setBackground(glassBox("#16161C", "#2E2E35", 14));
        if (mGif != null) {
            mGif.setBackground(glassBox("#1C1C22", "#34343D", 14));
            mGif.setTextColor(Color.parseColor("#F3F5F9"));
        }
        mSend.setBackground(solidBox("#E6E8EE", "#FFFFFF", 14));
        mSend.setTextColor(Color.parseColor("#0E0E11"));
        mReplyBar.setBackground(glassBox("#1C1C23", "#3B3B44", 12));
    }

    public void showCloseButton() { mClose.setVisibility(View.VISIBLE); }

    public void openChat(@NonNull String friendId) {
        FriendsClient.Friend f = mClient.snapshot().friend(friendId);
        openChat(friendId, f == null ? mCtx.getString(R.string.friends_chat) : f.name);
    }

    public void onShow() {
        if (mShown) return;
        mShown = true;
        mClient.addListener(this);
        E4mcPublisher.get().addListener(this);
        RemoteSkins.addHeadListener(this);
        CallManager.get(mCtx).addListener(mCallListener);
        CallManager.get(mCtx).ensureInboxListening();
        if (mChatWith != null) mClient.setFast(true);
        com.craftstudio.cslauncher.friends.FriendsNotifier.setOpenChat(mChatWith);
        mAnimateNextRender = true;
        render();
        syncGlobalPolling();
    }

    public void onHide() {
        if (!mShown) return;
        mShown = false;
        mMain.removeCallbacks(mGlobalPoll);
        mClient.setFast(false);
        mClient.removeListener(this);
        E4mcPublisher.get().removeListener(this);
        com.craftstudio.cslauncher.friends.FriendsNotifier.setOpenChat(null);
        RemoteSkins.removeHeadListener(this);
        CallManager.get(mCtx).removeListener(mCallListener);
    }

    public boolean onBackPressed() {
        if (mChatWith != null) { closeChat(); return true; }
        if (mTab != TAB_FRIENDS) { switchTab(TAB_FRIENDS); return true; }
        return false;
    }

    @Override public void onFriendsChanged(@NonNull FriendsClient.Snapshot snapshot) {
        if (mTab == TAB_GLOBAL && mChatWith == null) {
            renderTabs();
            return;
        }
        render();
    }
    @Override public void onFriendsError(@NonNull String message) {
        if (mTab != TAB_GLOBAL) mSubtitle.setText(message);
    }
    @Override public void onE4mcChanged() {
        if (mChatWith == null) {
            if (mTab == TAB_HOST) render();
            else renderTabs();
        }
    }
    @Override public void onHeadsChanged() {
        if (mChatWith == null && mTab != TAB_HOST) render();
    }

    // ------------------------------------------------------------------ tabs

    private void switchTab(int target) {
        if (mTab == target && mChatWith == null) return;
        boolean forward = target >= mTab;
        mTab = target;
        if (mChatWith != null) {
            mChatWith = null;
            com.craftstudio.cslauncher.friends.FriendsNotifier.setOpenChat(null);
            mClient.setFast(false);
        }
        setReply(null);
        setGlobalReply(null);
        hideKeyboard(mInput);
        mAnimateNextRender = true;
        render();
        if (Motion.content(mRoot)) {
            mContent.animate().cancel();
            mContent.setAlpha(0f);
            mContent.setTranslationX(dp(forward ? 20 : -20));
            mContent.animate().alpha(1f).translationX(0f)
                    .setDuration(Motion.MEDIUM).setInterpolator(Motion.ENTER).start();
        }
        syncGlobalPolling();
    }

    private void syncGlobalPolling() {
        mMain.removeCallbacks(mGlobalPoll);
        if (mShown && mTab == TAB_GLOBAL && mChatWith == null) {
            mMain.post(mGlobalPoll);
        }
    }

    private void renderTabs() {
        if (mTabBar == null || mTabScroll == null) return;
        if (mChatWith != null || !CsAccount.isSignedIn()) {
            mTabScroll.setVisibility(View.GONE);
            return;
        }
        mTabScroll.setVisibility(View.VISIBLE);
        mTabBar.removeAllViews();

        FriendsClient.Snapshot s = mClient.snapshot();
        int pendingCount = mClient.openInvites().size();
        for (FriendsClient.Request r : s.requests) if (r.incoming) pendingCount++;
        boolean hostLive = E4mcPublisher.get().isPublished();

        mTabBar.addView(tabPill(TAB_FRIENDS, "Friends", s.friends.size(), false, "#34D399"));
        mTabBar.addView(tabGap());
        mTabBar.addView(tabPill(TAB_GLOBAL, "Global", 0, false, "#E6E8EE"));
        mTabBar.addView(tabGap());
        mTabBar.addView(tabPill(TAB_REQUESTS, "Requests", pendingCount, pendingCount > 0, "#F59E0B"));
        mTabBar.addView(tabGap());
        mTabBar.addView(tabPill(TAB_HOST, "Host", 0, hostLive, "#34D399"));
    }

    private View tabGap() {
        View v = new View(mCtx);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(4), 1));
        return v;
    }

    private View tabPill(int index, String label, int badgeCount, boolean highlightDot, String dotColor) {
        boolean active = mTab == index;
        LinearLayout pill = new LinearLayout(mCtx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(12), dp(8), dp(12), dp(8));
        pill.setBackground(active
                ? glassBox("#26262E", "#52525C", 11)
                : transparentBox());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        pill.setLayoutParams(lp);
        CSAnimationEngine.attachPressFeedback(pill);

        if (highlightDot && badgeCount == 0) {
            View dot = new View(mCtx);
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor(Color.parseColor(dotColor));
            dot.setBackground(dg);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(7), dp(7));
            dlp.rightMargin = dp(6);
            pill.addView(dot, dlp);
        }

        TextView tv = new TextView(mCtx);
        tv.setText(label);
        tv.setSingleLine(true);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tv.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        tv.setTextColor(Color.parseColor(active ? "#F3F5F9" : "#9CA3AF"));
        pill.addView(tv);

        if (index == TAB_GLOBAL && active) {
            pill.addView(miniBadge("PLUS", "#1A1A20", "#4A4A55", "#F3F5F9"));
        } else if (badgeCount > 0) {
            pill.addView(miniBadge(String.valueOf(badgeCount),
                    highlightDot ? "#78350F" : "#22222A",
                    highlightDot ? "#F59E0B" : "#3B3B44",
                    highlightDot ? "#FEF3C7" : "#D4D4DC"));
        }

        pill.setOnClickListener(v -> {
            Motion.bounce(v);
            switchTab(index);
        });
        return pill;
    }

    // ------------------------------------------------------------------ rendering router

    private void render() {
        if (mChatWith != null) {
            renderTabs();
            renderChat();
            return;
        }
        renderTabs();
        mBack.setVisibility(View.GONE);

        if (!CsAccount.isSignedIn()) {
            mTitle.setText(R.string.friends_title);
            mSubtitle.setText(mCtx.getString(R.string.friends_subtitle));
            mComposer.setVisibility(View.GONE);
            mReplyBar.setVisibility(View.GONE);
            mContent.removeAllViews();
            renderSignedOutHero();
            if (mAnimateNextRender) {
                mAnimateNextRender = false;
                Motion.cascadeChildren(mContent, 20, 40, 12);
            }
            return;
        }

        if (mTab == TAB_GLOBAL) {
            renderGlobalChatTab();
            return;
        }

        mComposer.setVisibility(View.GONE);
        mReplyBar.setVisibility(View.GONE);
        mTitle.setText(mTab == TAB_FRIENDS ? "CS Friends"
                : mTab == TAB_REQUESTS ? "Requests & Invites"
                : "World Host");
        mSubtitle.setText(mClient.lastError() == null
                ? (mTab == TAB_FRIENDS ? onlineSummary()
                    : mTab == TAB_REQUESTS ? "Add friends by ID, @username, or invite link"
                    : "Share your Minecraft world over CS Relay or e4mc")
                : mCtx.getString(R.string.friends_offline_hint));

        int scrollY = mScroll.getScrollY();
        mContent.removeAllViews();

        if (mTab == TAB_FRIENDS) {
            renderActiveCallBanner();
            renderAccountHero();
            renderAddFriendCard(true);
            renderFriendsList(mClient.snapshot());
        } else if (mTab == TAB_REQUESTS) {
            renderAddFriendCard(false);
            renderInvites();
            renderRequests(mClient.snapshot());
        } else if (mTab == TAB_HOST) {
            renderSharing();
        }

        if (mAnimateNextRender) {
            mAnimateNextRender = false;
            Motion.cascadeChildren(mContent, 0, 42, 14);
        } else {
            mScroll.post(() -> mScroll.scrollTo(0, scrollY));
        }
    }

    private String onlineSummary() {
        List<FriendsClient.Friend> list = mClient.snapshot().friends;
        int online = 0, hosting = 0;
        for (FriendsClient.Friend f : list) {
            if (f.hosting()) hosting++;
            else if (f.online()) online++;
        }
        if (list.isEmpty()) return "CS Launcher Plus 1.7  ·  Shared Friends Network";
        if (hosting > 0) return (online + hosting) + " online  ·  " + hosting + " hosting world";
        return online + " of " + list.size() + " online";
    }

    // ------------------------------------------------------------------ signed out hero

    private void renderSignedOutHero() {
        LinearLayout card = glassCard("#141418", "#2E2E35");
        LinearLayout top = hrow();
        top.setPadding(0, 0, 0, dp(4));
        ImageView steve = roundedAvatar(null, null, 48, false, "#3B3B44");
        top.addView(steve);
        LinearLayout info = vcol();
        LinearLayout titleRow = new LinearLayout(mCtx);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(heading("CS Friends & Global Chat"));
        titleRow.addView(miniBadge("PLUS", "#26262D", "#4A4A55", "#F3F5F9"));
        info.addView(titleRow);
        info.addView(dim("Play with friends, chat globally & share worlds"));
        top.addView(info);
        card.addView(top);

        card.addView(body(mCtx.getString(mHost.inGame() ? R.string.friends_sign_in_game : R.string.friends_account_hint)));
        if (!mHost.inGame()) {
            LinearLayout row = hrow();
            TextView signIn = button(mCtx.getString(R.string.friends_sign_in), R.drawable.bg_vl_btn_primary,
                    v -> AccountDialog.show(mHost.activity(), false, this::render));
            TextView create = button(mCtx.getString(R.string.friends_create_account), R.drawable.bg_vl_btn_ghost,
                    v -> AccountDialog.show(mHost.activity(), true, this::render));
            for (TextView b : new TextView[]{signIn, create}) {
                b.setLayoutParams(new LinearLayout.LayoutParams(0, dp(42), 1f));
                b.setPadding(dp(8), 0, dp(8), 0);
                b.setMaxLines(1);
                b.setEllipsize(TextUtils.TruncateAt.END);
            }
            row.addView(signIn);
            row.addView(gap());
            row.addView(create);
            card.addView(row);
        }
        mContent.addView(card);
    }

    // ------------------------------------------------------------------ account hero

    private void startVoiceCall(@NonNull FriendsClient.Friend friend) {
        if (ContextCompat.checkSelfPermission(mCtx, android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            androidx.core.app.ActivityCompat.requestPermissions(
                    mHost.activity(), new String[]{android.Manifest.permission.RECORD_AUDIO}, 0x5C71);
            toast("Allow microphone permission, then tap Call again");
            return;
        }
        CallManager.get(mCtx).startCall(friend);
        CallOverlayDialog.show(mHost.activity());
    }

    private void renderActiveCallBanner() {
        CallManager mgr = CallManager.get(mCtx);
        if (mgr.state() == CallManager.State.IDLE || mgr.state() == CallManager.State.ENDED) return;
        LinearLayout card = glassCard("#0B2A22", "#34D399");
        LinearLayout row = new LinearLayout(mCtx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(avatarWithStatusDot(mgr.peerName(), mgr.peerName(), null, 34, "#34D399", false));
        LinearLayout text = vcol();
        text.addView(strong(mgr.peerName()));
        String st = mgr.state() == CallManager.State.INCOMING ? "Incoming voice call…"
                : mgr.state() == CallManager.State.ACTIVE ? "Voice call connected — tap to open"
                : "Calling…";
        text.addView(dim(st));
        row.addView(text);
        TextView openBtn = pillAction(mgr.state() == CallManager.State.INCOMING ? "Answer" : "Open",
                "#065F46", "#34D399", "#ECFDF5", v -> CallOverlayDialog.show(mHost.activity()));
        openBtn.setPadding(dp(14), 0, dp(14), 0);
        openBtn.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        row.addView(openBtn);
        card.addView(row);
        card.setOnClickListener(v -> CallOverlayDialog.show(mHost.activity()));
        mContent.addView(card);
    }

    private void renderAccountHero() {
        LinearLayout card = gradientCard("#19191F", "#121216", "#2E2E35");

        LinearLayout top = new LinearLayout(mCtx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        Account me = Accounts.getCurrent();
        String display = CsAccount.displayName().isEmpty() ? CsAccount.username() : CsAccount.displayName();
        View avatarBox = avatarWithStatusDot(display, CsAccount.username(), me == null ? null : me.getSkinFace(),
                48, "#34D399", true);
        top.addView(avatarBox);

        LinearLayout names = vcol();
        LinearLayout nameRow = new LinearLayout(mCtx);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView nameTv = heading(display);
        nameTv.setMaxLines(1);
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        nameRow.addView(nameTv);
        nameRow.addView(miniBadge("PLUS", "#26262D", "#4A4A55", "#F3F5F9"));
        names.addView(nameRow);
        names.addView(dim("@" + CsAccount.username() + "  ·  Online"));
        top.addView(names);

        // Numeric 8-digit Friend ID chip
        final String numId = FriendLinks.numericId(CsAccount.code());
        TextView idChip = new TextView(mCtx);
        idChip.setText("ID  " + numId);
        idChip.setTextColor(Color.parseColor("#F3F5F9"));
        idChip.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        idChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        idChip.setBackground(glassBox("#202026", "#3E3E48", 10));
        idChip.setPadding(dp(11), dp(7), dp(11), dp(7));
        CSAnimationEngine.attachPressFeedback(idChip);
        idChip.setOnClickListener(v -> {
            Motion.bounce(v);
            copy(numId, R.string.friends_id_copied);
        });
        top.addView(idChip);
        card.addView(top);

        // Sleek quick action pills (matching CS Launcher Plus neutral chrome)
        LinearLayout actionRow = hrow();
        TextView globalBtn = pillAction("Global Chat", "#222229", "#3B3B44", "#F3F5F9", v -> switchTab(TAB_GLOBAL));
        TextView shareBtn = pillAction(mCtx.getString(R.string.friends_share_link), "#E6E8EE", "#FFFFFF", "#0E0E11", v -> {
            String msg = FriendLinks.friendShareText(CsAccount.code(), CsAccount.displayName());
            try { FriendLinks.shareText(mCtx, "Share CS Friend Link", msg); }
            catch (Throwable t) { copy(msg, R.string.friends_id_copied); }
        });
        globalBtn.setLayoutParams(new LinearLayout.LayoutParams(0, dp(38), 1f));
        shareBtn.setLayoutParams(new LinearLayout.LayoutParams(0, dp(38), 1f));
        actionRow.addView(globalBtn);
        actionRow.addView(gap());
        actionRow.addView(shareBtn);
        card.addView(actionRow);

        if (!mHost.inGame()) {
            LinearLayout subRow = hrow();
            TextView pwBtn = pillAction(mCtx.getString(R.string.friends_change_password), "#1B1B21", "#2E2E35", "#D4D4DC",
                    v -> AccountDialog.showChangePassword(mHost.activity()));
            TextView outBtn = pillAction(mCtx.getString(R.string.friends_sign_out), "#27181C", "#5B2933", "#FCA5A5", v -> {
                mClient.signOut();
                render();
            });
            pwBtn.setLayoutParams(new LinearLayout.LayoutParams(0, dp(34), 1f));
            outBtn.setLayoutParams(new LinearLayout.LayoutParams(0, dp(34), 1f));
            subRow.addView(pwBtn);
            subRow.addView(gap());
            subRow.addView(outBtn);
            card.addView(subRow);
        }
        mContent.addView(card);
    }

    // ------------------------------------------------------------------ add friend card

    private void renderAddFriendCard(boolean compact) {
        LinearLayout card = glassCard("#141418", "#2E2E35");
        if (!compact) {
            card.addView(heading("Add a Friend"));
            card.addView(dim("Enter an 8-digit Friend ID, @username, invite link or CS- code"));
        }
        LinearLayout row = compact ? new LinearLayout(mCtx) : hrow();
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (compact) row.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        EditText field = new EditText(mCtx);
        field.setHint(R.string.friends_add_hint_v2);
        field.setSingleLine(true);
        field.setBackground(glassBox("#0E0E11", "#2E2E35", 12));
        field.setTextColor(color(R.color.vl_text));
        field.setHintTextColor(Color.parseColor("#676D78"));
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        field.setPadding(dp(14), 0, dp(14), 0);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        field.setLayoutParams(new LinearLayout.LayoutParams(0, dp(42), 1f));
        row.addView(field);
        row.addView(gap());

        TextView add = pillAction(mCtx.getString(R.string.friends_add), "#E6E8EE", "#FFFFFF", "#0E0E11", v -> {
            String code = field.getText().toString().trim();
            if (code.isEmpty()) { Motion.shake(field); return; }
            hideKeyboard(field);
            Motion.bounce(v);
            act(() -> mClient.addFriend(code, e -> { done(e); if (e == null) field.setText(""); }));
        });
        add.setPadding(dp(16), 0, dp(16), 0);
        add.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
        row.addView(add);
        card.addView(row);

        if (!compact) {
            LinearLayout shareRow = hrow();
            TextView shareBtn = pillAction("Share My Friend Link  (go.craftstudios.site)", "#1F1F26", "#3B3B44", "#F3F5F9", v -> {
                String msg = FriendLinks.friendShareText(CsAccount.code(), CsAccount.displayName());
                try { FriendLinks.shareText(mCtx, "Share CS Friend Link", msg); }
                catch (Throwable t) { copy(msg, R.string.friends_id_copied); }
            });
            shareBtn.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)));
            shareRow.addView(shareBtn);
            card.addView(shareRow);
        }
        mContent.addView(card);
    }

    // ------------------------------------------------------------------ friends list

    private void renderFriendsList(FriendsClient.Snapshot s) {
        LinearLayout card = glassCard("#141418", "#2E2E35");

        LinearLayout headerRow = new LinearLayout(mCtx);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView hdr = heading(mCtx.getString(R.string.friends_list));
        headerRow.addView(hdr);
        if (!s.friends.isEmpty()) {
            headerRow.addView(miniBadge(String.valueOf(s.friends.size()), "#222229", "#3B3B44", "#D4D4DC"));
        }
        card.addView(headerRow);

        if (s.friends.isEmpty()) {
            card.addView(body(mCtx.getString(R.string.friends_empty)));
            LinearLayout ctaRow = hrow();
            TextView openGlobal = pillAction("Say Hi in Global Chat", "#E6E8EE", "#FFFFFF", "#0E0E11", v -> switchTab(TAB_GLOBAL));
            openGlobal.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
            openGlobal.setPadding(dp(16), 0, dp(16), 0);
            ctaRow.addView(openGlobal);
            card.addView(ctaRow);
            mContent.addView(card);
            return;
        }

        // Sort: hosting first, then online, then offline
        List<FriendsClient.Friend> sorted = new ArrayList<>(s.friends);
        Collections.sort(sorted, (a, b) -> {
            int ra = a.hosting() ? 0 : a.online() ? 1 : 2;
            int rb = b.hosting() ? 0 : b.online() ? 1 : 2;
            if (ra != rb) return Integer.compare(ra, rb);
            return a.name.compareToIgnoreCase(b.name);
        });

        E4mcPublisher p = E4mcPublisher.get();
        boolean hosting = mHost.inGame() && p.isPublished();

        for (FriendsClient.Friend f : sorted) {
            LinearLayout row = new LinearLayout(mCtx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(glassBox(f.hosting() ? "#1F2422" : "#1B1B21",
                                       f.hosting() ? "#34D399" : "#2E2E35", 13));
            row.setPadding(dp(10), dp(9), dp(10), dp(9));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(8);
            row.setLayoutParams(rlp);
            CSAnimationEngine.attachPressFeedback(row);

            String dotHex = f.hosting() ? "#34D399" : f.online() ? "#34D399" : "#52525B";
            row.addView(avatarWithStatusDot(f.name, f.name, null, 42, dotHex, false));

            LinearLayout text = vcol();
            text.addView(strong(f.name));
            String status;
            if (f.hosting()) {
                status = "Hosting" + (f.world == null || f.world.isEmpty() ? "" : " · " + f.world)
                        + (isHorizon(f.engine) ? " · CS Engine" : " · Java");
            } else if ("ingame".equals(f.status) || "playing".equals(f.status)) {
                status = mCtx.getString(R.string.friends_in_game);
            } else {
                status = mCtx.getString(f.online() ? R.string.friends_online : R.string.friends_offline);
            }
            TextView st = dim(status);
            if (f.hosting() || f.online()) st.setTextColor(Color.parseColor("#6EE7B7"));
            text.addView(st);
            row.addView(text);

            if (f.hosting() && !mHost.inGame()) {
                TextView join = pillAction(mCtx.getString(R.string.friends_join), "#065F46", "#34D399", "#ECFDF5",
                        b -> JoinWorld.joinFriend(mHost.activity(), f.id, f.address, f.engine, f.version));
                join.setPadding(dp(12), 0, dp(12), 0);
                join.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
                row.addView(join);
                row.addView(gapSmall());
            }
            if (hosting) {
                TextView inv = pillAction(mCtx.getString(R.string.friends_invite), "#E6E8EE", "#FFFFFF", "#0E0E11",
                        b -> act(() -> mClient.invite(f.id, p.address(), null, "java", e -> {
                            done(e);
                            if (e == null) { HostSettings.noteInvited(f.name); toast(R.string.friends_invite_sent); }
                        })));
                inv.setPadding(dp(12), 0, dp(12), 0);
                inv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
                row.addView(inv);
                row.addView(gapSmall());
            }
            int unread = mClient.unreadMessagesFrom(f.id);
            String chatLabel = unread > 0 ? "Chat · " + unread : "Chat";
            TextView chat = pillAction(chatLabel,
                    unread > 0 ? "#064E3B" : "#23232A",
                    unread > 0 ? "#34D399" : "#3B3B44",
                    unread > 0 ? "#D1FAE5" : "#F3F5F9",
                    b -> openChat(f.id, f.name));
            chat.setPadding(dp(10), 0, dp(10), 0);
            chat.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
            row.addView(chat);
            row.addView(gapSmall());
            TextView callBtn = pillAction("Call", "#064E3B", "#34D399", "#D1FAE5", b -> startVoiceCall(f));
            callBtn.setPadding(dp(10), 0, dp(10), 0);
            callBtn.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
            row.addView(callBtn);
            row.addView(gapSmall());
            row.addView(pinButton(f.id));

            row.setOnClickListener(v -> openChat(f.id, f.name));
            row.setOnLongClickListener(v -> {
                new AlertDialog.Builder(mHost.activity())
                        .setTitle(R.string.friends_remove)
                        .setMessage(mCtx.getString(R.string.friends_remove_confirm, f.name))
                        .setPositiveButton(R.string.friends_remove, (d, w) -> act(() -> mClient.removeFriend(f.id, this::done)))
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
                return true;
            });
            card.addView(row);
        }
        mContent.addView(card);
    }

    // ------------------------------------------------------------------ Global Chat tab (WITH REAL PLAYER HEADS)

    private void renderGlobalChatTab() {
        mTitle.setText("Global Chat");
        mSubtitle.setText(mGlobalError == null
                ? "Shared across CS Launcher  ·  Free PLUS tag active"
                : "Global Chat offline: " + mGlobalError);
        mAttach.setVisibility(View.GONE);
        if (mGif != null) mGif.setVisibility(View.VISIBLE);
        mComposer.setVisibility(View.VISIBLE);
        mInput.setHint("Message Global Chat…");

        mContent.removeAllViews();

        // Compact info strip (neutral obsidian/glass)
        LinearLayout banner = new LinearLayout(mCtx);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setBackground(glassBox("#16161C", "#2E2E35", 12));
        banner.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = dp(10);
        banner.setLayoutParams(blp);
        TextView info = new TextView(mCtx);
        info.setText("Tap any player to Reply, Add Friend or Copy ID  ·  GIFs supported");
        info.setTextColor(Color.parseColor("#D4D4DC"));
        info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        banner.addView(info);
        banner.addView(miniBadge("PLUS", "#26262D", "#4A4A55", "#F3F5F9"));
        mContent.addView(banner);

        if (mGlobalMessages.isEmpty()) {
            LinearLayout empty = glassCard("#141418", "#2E2E35");
            empty.addView(heading(mGlobalLoading ? "Loading messages…" : "No messages yet"));
            empty.addView(body(mGlobalError != null
                    ? "Could not reach Global Chat: " + mGlobalError
                    : "Be the first to say hello with your CS Launcher Plus tag!"));
            mContent.addView(empty);
            if (!mGlobalLoading && mGlobalError == null) fetchGlobalMessages(true);
            return;
        }

        long newestId = mGlobalMessages.get(mGlobalMessages.size() - 1).id;
        boolean animateNew = mLastGlobalMsgId >= 0 && newestId > mLastGlobalMsgId;
        long prevMaxId = mLastGlobalMsgId;
        mLastGlobalMsgId = newestId;

        for (int i = 0; i < mGlobalMessages.size(); i++) {
            final GlobalChatApi.Message m = mGlobalMessages.get(i);
            View bubble = GlobalChatDialog.buildMessageView(mCtx, m, mDp, () ->
                    GlobalChatDialog.showPlayerActions(mHost.activity(), m, () -> setGlobalReply(m)));
            mContent.addView(bubble);
            if (animateNew && m.id > prevMaxId) {
                Motion.riseIn(bubble, 0, 10, Motion.SHORT);
            }
        }
        if (mAnimateNextRender) {
            mAnimateNextRender = false;
            mScroll.post(() -> mScroll.fullScroll(View.FOCUS_DOWN));
        } else if (animateNew) {
            mScroll.post(() -> mScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void fetchGlobalMessages(boolean showLoading) {
        if (mGlobalLoading) return;
        mGlobalLoading = true;
        if (showLoading && mTab == TAB_GLOBAL && mChatWith == null && mGlobalMessages.isEmpty()) {
            renderGlobalChatTab();
        }
        final String token = CsAccount.token();
        mGlobalIo.execute(() -> {
            List<GlobalChatApi.Message> got = null;
            String err = null;
            try {
                got = GlobalChatApi.list(50, token);
            } catch (Exception e) {
                err = e.getMessage() == null ? "network error" : e.getMessage();
            }
            final List<GlobalChatApi.Message> fGot = got;
            final String fErr = err;
            mMain.post(() -> {
                mGlobalLoading = false;
                if (fGot != null) {
                    mGlobalError = null;
                    mGlobalMessages = fGot;
                } else {
                    mGlobalError = fErr;
                }
                if (mShown && mTab == TAB_GLOBAL && mChatWith == null) {
                    renderGlobalChatTab();
                }
            });
        });
    }

    private void setGlobalReply(@Nullable GlobalChatApi.Message m) {
        mGlobalReplyTo = m;
        if (m == null) {
            Motion.hide(mReplyBar, true);
            return;
        }
        mReplyTitle.setText("Replying to " + m.senderName);
        mReplyBody.setText(GlobalChatDialog.clip(m.body, 60));
        Motion.reveal(mReplyBar);
        mInput.requestFocus();
    }

    private void sendGlobalChat() {
        if (mGlobalSending) return;
        String token = CsAccount.token();
        if (token == null) { toast("Sign in to CS Friends first"); return; }
        String text = mInput.getText().toString().trim();
        if (text.isEmpty()) { Motion.shake(mInput); return; }
        Motion.bounce(mSend);
        mGlobalSending = true;
        mSend.setAlpha(0.55f);
        Long replyId = mGlobalReplyTo == null ? null : mGlobalReplyTo.id;
        mGlobalIo.execute(() -> {
            String err = null;
            try {
                GlobalChatApi.send(token, text, null, null, replyId);
            } catch (Exception e) {
                err = e.getMessage() == null ? "Failed to send" : e.getMessage();
            }
            final String fErr = err;
            mMain.post(() -> {
                mGlobalSending = false;
                mSend.setAlpha(1f);
                if (fErr != null) {
                    toast(fErr);
                } else {
                    mInput.setText("");
                    setGlobalReply(null);
                    fetchGlobalMessages(false);
                }
            });
        });
    }

    private void openGlobalGifPicker() {
        if (mTab != TAB_GLOBAL || mChatWith != null) return;
        String token = CsAccount.token();
        if (token == null) { toast("Sign in to CS Friends first"); return; }
        GifPickerDialog.show(mHost.activity(), gif -> sendGlobalGif(gif.gifUrl));
    }

    private void sendGlobalGif(@NonNull String gifUrl) {
        if (mGlobalSending) return;
        String token = CsAccount.token();
        if (token == null) { toast("Sign in to CS Friends first"); return; }
        mGlobalSending = true;
        if (mGif != null) mGif.setAlpha(0.5f);
        final Long replyId = mGlobalReplyTo == null ? null : mGlobalReplyTo.id;
        mGlobalIo.execute(() -> {
            String err = null;
            try {
                GlobalChatApi.send(token, "", gifUrl, "gif", replyId);
            } catch (Exception e) {
                err = e.getMessage() == null ? "Failed to send GIF" : e.getMessage();
            }
            final String fErr = err;
            mMain.post(() -> {
                mGlobalSending = false;
                if (mGif != null) mGif.setAlpha(1f);
                if (fErr != null) {
                    toast(fErr);
                } else {
                    setGlobalReply(null);
                    fetchGlobalMessages(false);
                }
            });
        });
    }

    private void onSendClicked() {
        if (mTab == TAB_GLOBAL && mChatWith == null) sendGlobalChat();
        else sendChat();
    }

    // ------------------------------------------------------------------ invites & requests

    private void renderInvites() {
        List<FriendsClient.Invite> invites = mClient.openInvites();
        if (invites.isEmpty()) return;
        LinearLayout card = glassCard("#18181E", "#3B3B44");
        card.addView(heading(mCtx.getString(R.string.friends_invites) + "  ·  " + invites.size()));
        for (FriendsClient.Invite v : invites) {
            LinearLayout row = glassRow("#1E1E25", "#34343D");
            row.addView(avatarWithStatusDot(v.from, v.from, null, 38, "#34D399", false));
            LinearLayout text = vcol();
            text.addView(strong(v.from));
            String world = v.world == null || v.world.isEmpty() ? v.address : v.world + " · " + v.address;
            text.addView(dim(world + (isHorizon(v.engine) ? " · CS Engine" : " · Java")));
            row.addView(text);
            if (mHost.inGame()) {
                row.addView(smallButton(mCtx.getString(R.string.friends_decline), R.drawable.bg_vl_btn_danger, b -> mClient.declineInvite(v)));
                text.addView(dim(mCtx.getString(R.string.friends_join_in_launcher)));
            } else {
                TextView join = pillAction(mCtx.getString(R.string.friends_join), "#065F46", "#34D399", "#ECFDF5", b -> {
                    mClient.declineInvite(v);
                    JoinWorld.joinFriend(mHost.activity(), v.fromId, v.address, v.engine, v.version);
                });
                join.setPadding(dp(12), 0, dp(12), 0);
                join.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
                row.addView(join);
                row.addView(gapSmall());
                row.addView(smallButton(mCtx.getString(R.string.friends_decline), R.drawable.bg_vl_btn_danger, b -> mClient.declineInvite(v)));
            }
            card.addView(row);
        }
        mContent.addView(card);
    }

    private void renderRequests(FriendsClient.Snapshot s) {
        LinearLayout card = glassCard("#141418", "#2E2E35");
        card.addView(heading(mCtx.getString(R.string.friends_requests) + (s.requests.isEmpty() ? "" : "  ·  " + s.requests.size())));
        if (s.requests.isEmpty() && mClient.openInvites().isEmpty()) {
            card.addView(body("No pending friend requests or world invites right now."));
            mContent.addView(card);
            return;
        }
        if (s.requests.isEmpty()) return;
        for (FriendsClient.Request q : s.requests) {
            LinearLayout row = glassRow("#1B1B21", "#2E2E35");
            row.addView(avatarWithStatusDot(q.name, q.name, null, 38, q.incoming ? "#F59E0B" : "#676D78", false));
            LinearLayout text = vcol();
            text.addView(strong(q.name));
            text.addView(dim("ID " + FriendLinks.numericId(q.code) + (q.incoming ? "  ·  Incoming" : "  ·  Sent")));
            row.addView(text);
            if (q.incoming) {
                TextView accept = pillAction(mCtx.getString(R.string.friends_accept), "#065F46", "#34D399", "#ECFDF5",
                        b -> act(() -> mClient.respond(q.id, true, this::done)));
                accept.setPadding(dp(12), 0, dp(12), 0);
                accept.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
                row.addView(accept);
                row.addView(gapSmall());
                row.addView(smallButton(mCtx.getString(R.string.friends_decline), R.drawable.bg_vl_btn_danger,
                        b -> act(() -> mClient.respond(q.id, false, this::done))));
            } else {
                row.addView(miniBadge("PENDING", "#222229", "#3B3B44", "#9CA3AF"));
            }
            card.addView(row);
        }
        mContent.addView(card);
    }

    // ------------------------------------------------------------------ world sharing & host settings

    private void renderSharing() {
        LinearLayout card = gradientCard("#19191F", "#121216", "#2E2E35");
        card.addView(heading(mCtx.getString(R.string.friends_sharing_title)));
        if (!mHost.inGame()) {
            card.addView(body(mCtx.getString(R.string.friends_sharing_launcher)));
            mContent.addView(card);
            renderHostSettings();
            return;
        }
        E4mcPublisher p = E4mcPublisher.get();
        LinearLayout head = hrow();
        Switch sw = new Switch(mCtx);
        sw.setText(R.string.friends_sharing_switch);
        sw.setTextColor(color(R.color.vl_text));
        sw.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        sw.setChecked(p.isEnabled());
        sw.setOnCheckedChangeListener((b, on) -> p.setEnabled(on));
        sw.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(sw);
        head.addView(statusBadge(p));
        card.addView(head);

        String tunnelName = HostSettings.tunnelLabel(p.isActive() ? p.activeTunnel() : HostSettings.tunnel());
        switch (p.phase()) {
            case STARTING:
                card.addView(statusLine(mCtx.getString(R.string.host_connecting_via, tunnelName), R.color.vl_warn));
                if (p.isFallback() && p.fallbackNote() != null) card.addView(dim(mCtx.getString(R.string.host_fallback_note, p.fallbackNote())));
                break;
            case PUBLISHED: {
                TextView addr = new TextView(mCtx);
                addr.setText(p.address());
                addr.setTextColor(Color.WHITE);
                addr.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                addr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
                addr.setGravity(Gravity.CENTER);
                addr.setBackground(glassBox("#141418", "#3B3B44", 12));
                addr.setPadding(dp(14), dp(12), dp(14), dp(12));
                CSAnimationEngine.attachPressFeedback(addr);
                addr.setOnClickListener(v -> copy(p.address(), R.string.friends_address_copied));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(10);
                card.addView(addr, lp);
                card.addView(dim(p.isFallback() ? mCtx.getString(R.string.host_via_fallback, tunnelName) : mCtx.getString(R.string.host_via, tunnelName)));

                LinearLayout copyRow = hrow();
                TextView copyBtn = button(mCtx.getString(R.string.host_copy_ip), R.drawable.bg_vl_btn_primary,
                        v -> copy(p.address(), R.string.friends_address_copied));
                copyBtn.setLayoutParams(new LinearLayout.LayoutParams(0, dp(40), 1f));
                copyRow.addView(copyBtn);
                copyRow.addView(gap());
                TextView shareLinkBtn = pillAction(mCtx.getString(R.string.friends_share_link), "#222229", "#3B3B44", "#F3F5F9", v -> {
                    String msg = FriendLinks.worldShareText(p.address() == null ? "" : p.address(), null);
                    try { FriendLinks.shareText(mCtx, "Share World Link", msg); }
                    catch (Throwable t) { copy(msg, R.string.friends_address_copied); }
                });
                shareLinkBtn.setLayoutParams(new LinearLayout.LayoutParams(0, dp(40), 1f));
                copyRow.addView(shareLinkBtn);
                copyRow.addView(gap());
                TextView inviteBtn = button(mCtx.getString(R.string.friends_invite_all), R.drawable.bg_friends_btn_join, v -> inviteAll());
                inviteBtn.setLayoutParams(new LinearLayout.LayoutParams(0, dp(40), 1f));
                copyRow.addView(inviteBtn);
                card.addView(copyRow);

                int limit = HostSettings.maxPlayers();
                String count = limit == HostSettings.NO_LIMIT
                        ? mCtx.getString(R.string.host_players_online, p.guests())
                        : mCtx.getString(R.string.host_players_online_of, p.guests(), Math.max(0, limit - 1));
                card.addView(eyebrow(count));
                if (p.guestNames().isEmpty()) card.addView(dim(mCtx.getString(R.string.host_players_none)));
                for (String name : p.guestNames()) {
                    LinearLayout grow = glassRow("#1B1B21", "#2E2E35");
                    grow.addView(avatarWithStatusDot(name, name, null, 34, "#34D399", false));
                    LinearLayout gtext = vcol();
                    gtext.addView(strong(name));
                    gtext.addView(dim(mCtx.getString(R.string.host_guest_in_world)));
                    grow.addView(gtext);
                    grow.addView(gap());
                    grow.addView(smallButton(mCtx.getString(R.string.host_kick), R.drawable.bg_vl_btn_danger, v -> {
                        HostSettings.kick(name);
                        toast(mCtx.getString(R.string.host_kicked, name));
                        render();
                    }));
                    card.addView(grow);
                }
                for (String line : p.recentRefusals()) card.addView(statusLine(mCtx.getString(R.string.host_refused, line), R.color.vl_warn));
                LinearLayout row = hrow();
                int other = p.activeTunnel() == HostSettings.TUNNEL_CS_RELAY ? HostSettings.TUNNEL_E4MC : HostSettings.TUNNEL_CS_RELAY;
                row.addView(smallButton(mCtx.getString(R.string.host_switch_to, HostSettings.tunnelLabel(other)), R.drawable.bg_vl_btn_ghost, v -> {
                    p.switchTunnel(other);
                    toast(R.string.host_switching);
                    render();
                }));
                row.addView(gap());
                row.addView(smallButton(mCtx.getString(R.string.friends_sharing_stop), R.drawable.bg_vl_btn_danger, v -> p.stop()));
                card.addView(row);
                break;
            }
            case FAILED: {
                card.addView(statusLine(mCtx.getString(R.string.host_disconnected, p.problem() == null ? tunnelName : p.problem()), R.color.vl_bad));
                if (p.port() > 0) {
                    LinearLayout row = hrow();
                    row.addView(button(mCtx.getString(R.string.friends_sharing_retry), R.drawable.bg_vl_btn_primary, v -> p.start(p.port())));
                    int other = HostSettings.tunnel() == HostSettings.TUNNEL_CS_RELAY ? HostSettings.TUNNEL_E4MC : HostSettings.TUNNEL_CS_RELAY;
                    row.addView(gap());
                    row.addView(button(mCtx.getString(R.string.host_try_other, HostSettings.tunnelLabel(other)), R.drawable.bg_vl_btn_ghost, v -> {
                        p.switchTunnel(other);
                        render();
                    }));
                    card.addView(row);
                }
                break;
            }
            default:
                card.addView(body(mCtx.getString(R.string.friends_sharing_idle)));
        }
        mContent.addView(card);
        renderHostSettings();
    }

    private void renderHostSettings() {
        LinearLayout card = glassCard("#141418", "#2E2E35");
        card.addView(heading(mCtx.getString(R.string.host_settings_title)));
        card.addView(eyebrow(mCtx.getString(R.string.host_section_access)));
        int access = HostSettings.access();
        String accessHint;
        if (access == HostSettings.ACCESS_INVITED) {
            int n = HostSettings.invitedCount();
            int known = HostSettings.knownPlayers().size();
            accessHint = (n == 0 ? mCtx.getString(R.string.host_invited_none) : mCtx.getString(R.string.host_invited_count, n))
                    + (known == 0 ? "" : " " + mCtx.getString(R.string.host_known_auto, known));
        } else if (access == HostSettings.ACCESS_FRIENDS) {
            accessHint = mCtx.getString(R.string.host_friends_hint);
        } else {
            accessHint = mCtx.getString(R.string.host_anyone_hint);
        }
        card.addView(settingRow(R.drawable.ic_vl_shield, mCtx.getString(R.string.host_access), HostSettings.accessLabel(access), accessHint,
                smallButton(mCtx.getString(R.string.host_change), R.drawable.bg_vl_btn_ghost, v -> {
                    HostSettings.setAccess((HostSettings.access() + 1) % 3);
                    render();
                })));

        LinearLayout stepper = new LinearLayout(mCtx);
        stepper.setOrientation(LinearLayout.HORIZONTAL);
        stepper.setGravity(Gravity.CENTER_VERTICAL);
        stepper.addView(smallButton("−", R.drawable.bg_vl_btn_ghost, v -> { HostSettings.setMaxPlayers(HostSettings.stepMaxPlayers(-1)); render(); }));
        stepper.addView(gapSmall());
        stepper.addView(smallButton("+", R.drawable.bg_vl_btn_ghost, v -> {
            int next = HostSettings.stepMaxPlayers(1);
            if (!HostSettings.isPro() && next <= HostSettings.maxPlayers()) { openProUpgrade(); return; }
            HostSettings.setMaxPlayers(next); render();
        }));
        card.addView(settingRow(R.drawable.ic_vl_player, mCtx.getString(R.string.host_players_title), HostSettings.maxPlayersLabel(),
                mCtx.getString(HostSettings.isPro() ? R.string.host_players_java_cap : R.string.host_players_pro_hint), stepper));

        LinearLayout presets = hrow();
        int[] quick = {2, 4, 8, 10, 16, HostSettings.NO_LIMIT};
        int current = HostSettings.maxPlayers();
        for (int q : quick) {
            String label = q == HostSettings.NO_LIMIT ? mCtx.getString(R.string.host_players_unlimited) : String.valueOf(q);
            TextView chip = smallButton(label, q == current ? R.drawable.bg_vl_btn_primary : R.drawable.bg_vl_btn_ghost, v -> {
                if (!HostSettings.isPro() && (q == HostSettings.NO_LIMIT || q > HostSettings.PRO_MAX_PLAYERS)) { openProUpgrade(); return; }
                HostSettings.setMaxPlayers(q); render();
            });
            chip.setLayoutParams(new LinearLayout.LayoutParams(0, dp(34), 1f));
            presets.addView(chip);
            if (q != HostSettings.NO_LIMIT) presets.addView(gapSmall());
        }
        card.addView(presets);

        card.addView(eyebrow(mCtx.getString(R.string.host_section_world)));
        card.addView(settingRow(R.drawable.ic_vl_world, mCtx.getString(R.string.host_icon), HostSettings.iconLabel(HostSettings.icon()),
                HostSettings.icon() == HostSettings.ICON_CUSTOM ? mCtx.getString(R.string.host_icon_custom_hint) : null,
                smallButton(mCtx.getString(R.string.host_change), R.drawable.bg_vl_btn_ghost, v -> {
                    HostSettings.setIcon((HostSettings.icon() + 1) % 3);
                    render();
                })));

        String motdNow = HostSettings.motd();
        card.addView(settingRow(R.drawable.ic_vl_lan, mCtx.getString(R.string.host_motd),
                motdNow.isEmpty() ? mCtx.getString(R.string.host_motd_default) : motdNow, mCtx.getString(R.string.host_motd_hint), null));
        LinearLayout motdRow = hrow();
        EditText motd = new EditText(mCtx);
        motd.setHint(R.string.host_motd_placeholder);
        motd.setSingleLine(true);
        motd.setText(motdNow);
        motd.setBackground(glassBox("#0E0E11", "#2E2E35", 12));
        motd.setTextColor(color(R.color.vl_text));
        motd.setHintTextColor(Color.parseColor("#676D78"));
        motd.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        motd.setPadding(dp(14), 0, dp(14), 0);
        motd.setImeOptions(EditorInfo.IME_ACTION_DONE);
        motd.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(HostSettings.MOTD_MAX)});
        motd.setLayoutParams(new LinearLayout.LayoutParams(0, dp(42), 1f));
        boolean motdPro = HostSettings.isPro();
        motd.setEnabled(motdPro);
        motd.setAlpha(motdPro ? 1f : 0.5f);
        motdRow.addView(motd);
        motdRow.addView(gap());
        TextView motdButton;
        if (motdPro) {
            motdButton = button(mCtx.getString(R.string.host_save), R.drawable.bg_vl_btn_primary, v -> {
                hideKeyboard(motd);
                HostSettings.setMotd(motd.getText().toString());
                toast(R.string.host_saved);
                render();
            });
        } else {
            motdButton = button(mCtx.getString(R.string.host_upgrade_pro), R.drawable.bg_vl_btn_ghost, v -> openProUpgrade());
            motdButton.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_vl_pro, 0, 0, 0);
            motdButton.setCompoundDrawablePadding(dp(6));
        }
        motdRow.addView(motdButton);
        card.addView(motdRow);

        card.addView(settingRow(R.drawable.ic_vl_settings, mCtx.getString(R.string.host_cheats), mCtx.getString(R.string.host_cheats_value),
                mCtx.getString(R.string.host_cheats_java), null));

        java.util.Set<String> known = HostSettings.knownPlayers();
        card.addView(eyebrow(mCtx.getString(R.string.host_section_known)));
        if (known.isEmpty()) {
            card.addView(dim(mCtx.getString(R.string.host_known_none)));
        } else {
            card.addView(dim(mCtx.getString(R.string.host_known_hint)));
            for (String name : known) {
                LinearLayout row = glassRow("#1B1B21", "#2E2E35");
                row.addView(avatarWithStatusDot(name, name, null, 32, "#676D78", false));
                LinearLayout text = vcol();
                text.addView(strong(name));
                row.addView(text);
                row.addView(gap());
                row.addView(smallButton(mCtx.getString(R.string.host_forget), R.drawable.bg_vl_btn_ghost,
                        v -> { HostSettings.forgetPlayer(name); render(); }));
                card.addView(row);
            }
            LinearLayout clearRow = hrow();
            clearRow.addView(smallButton(mCtx.getString(R.string.host_known_clear), R.drawable.bg_vl_btn_danger,
                    v -> { HostSettings.clearKnownPlayers(); render(); }));
            card.addView(clearRow);
        }

        card.addView(eyebrow(mCtx.getString(R.string.host_section_relay)));
        boolean csRelay = HostSettings.tunnel() == HostSettings.TUNNEL_CS_RELAY;
        LinearLayout seg = hrow();
        TextView segCs = button(mCtx.getString(R.string.host_tunnel_cs_short), csRelay ? R.drawable.bg_vl_btn_primary : R.drawable.bg_vl_btn_ghost,
                v -> chooseTunnel(HostSettings.TUNNEL_CS_RELAY));
        segCs.setLayoutParams(new LinearLayout.LayoutParams(0, dp(40), 1f));
        seg.addView(segCs);
        seg.addView(gap());
        TextView segE4 = button(mCtx.getString(R.string.host_tunnel_e4mc_short), csRelay ? R.drawable.bg_vl_btn_ghost : R.drawable.bg_vl_btn_primary,
                v -> chooseTunnel(HostSettings.TUNNEL_E4MC));
        segE4.setLayoutParams(new LinearLayout.LayoutParams(0, dp(40), 1f));
        seg.addView(segE4);
        card.addView(seg);
        card.addView(dim(mCtx.getString(csRelay ? R.string.host_tunnel_cs_hint : R.string.host_tunnel_e4mc_hint)));

        Switch fb = new Switch(mCtx);
        fb.setText(R.string.host_fallback);
        fb.setTextColor(color(R.color.vl_text));
        fb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        fb.setChecked(HostSettings.fallback());
        fb.setOnCheckedChangeListener((b, on) -> HostSettings.setFallback(on));
        LinearLayout.LayoutParams fblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fblp.topMargin = dp(8);
        card.addView(fb, fblp);
        card.addView(dim(mCtx.getString(R.string.host_fallback_hint)));
        if (csRelay) {
            card.addView(dim(mCtx.getString(R.string.host_tunnel_cs_note, CsRelayNative.relayAddress())));
        } else {
            card.addView(settingRow(R.drawable.ic_vl_signal, mCtx.getString(R.string.host_relay),
                    HostSettings.relay().isEmpty() ? mCtx.getString(R.string.host_relay_auto) : HostSettings.relay(), null, null));
            LinearLayout relayRow = hrow();
            EditText relay = new EditText(mCtx);
            relay.setHint(R.string.host_relay_hint);
            relay.setSingleLine(true);
            relay.setText(HostSettings.relay());
            relay.setBackground(glassBox("#0E0E11", "#2E2E35", 12));
            relay.setTextColor(color(R.color.vl_text));
            relay.setHintTextColor(Color.parseColor("#676D78"));
            relay.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            relay.setPadding(dp(14), 0, dp(14), 0);
            relay.setImeOptions(EditorInfo.IME_ACTION_DONE);
            relay.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
            relay.setLayoutParams(new LinearLayout.LayoutParams(0, dp(42), 1f));
            relayRow.addView(relay);
            relayRow.addView(gap());
            relayRow.addView(button(mCtx.getString(R.string.host_save), R.drawable.bg_vl_btn_primary, v -> {
                String text = relay.getText().toString().trim();
                hideKeyboard(relay);
                if (!text.isEmpty() && !isHostPort(text)) { toast(R.string.host_relay_bad); return; }
                HostSettings.setRelay(text);
                toast(mHost.inGame() && E4mcPublisher.get().isActive() ? R.string.host_relay_saved_next : R.string.host_saved);
                render();
            }));
            card.addView(relayRow);
            card.addView(dim(mCtx.getString(R.string.host_relay_note)));
        }
        mContent.addView(card);
    }

    private void chooseTunnel(int tunnel) {
        if (HostSettings.tunnel() == tunnel) return;
        E4mcPublisher p = E4mcPublisher.get();
        if (mHost.inGame() && p.isActive()) {
            p.switchTunnel(tunnel);
            toast(R.string.host_switching);
        } else {
            HostSettings.setTunnel(tunnel);
        }
        render();
    }

    // ------------------------------------------------------------------ Direct DM Chat

    private void openChat(String id, String name) {
        mChatWith = id;
        mChatName = name;
        mMain.removeCallbacks(mGlobalPoll);
        com.craftstudio.cslauncher.friends.FriendsNotifier.setOpenChat(id);
        mLastChatCount = -1;
        setReply(null);
        setGlobalReply(null);
        mClient.markConversationRead(id);
        mClient.setFast(true);
        renderTabs();
        renderChat();
        if (Motion.content(mRoot)) {
            mContent.setAlpha(0f);
            mContent.setTranslationX(dp(24));
            mContent.animate().alpha(1f).translationX(0f).setDuration(Motion.MEDIUM).setInterpolator(Motion.ENTER).start();
        }
    }

    private void closeChat() {
        if (mChatWith == null) return;
        mChatWith = null;
        com.craftstudio.cslauncher.friends.FriendsNotifier.setOpenChat(null);
        setReply(null);
        mClient.setFast(false);
        hideKeyboard(mInput);
        mAnimateNextRender = true;
        render();
        if (Motion.content(mRoot)) {
            mContent.setAlpha(0f);
            mContent.setTranslationX(-dp(24));
            mContent.animate().alpha(1f).translationX(0f).setDuration(Motion.MEDIUM).setInterpolator(Motion.ENTER).start();
        }
        syncGlobalPolling();
    }

    private void renderChat() {
        FriendsClient.Friend f = mClient.snapshot().friend(mChatWith);
        mTitle.setText(mChatName);
        mSubtitle.setText(f == null ? "" : f.hosting()
                ? mCtx.getString(R.string.friends_hosting)
                : mCtx.getString(f.online() ? R.string.friends_online : R.string.friends_offline));
        mBack.setVisibility(View.VISIBLE);
        mAttach.setVisibility(View.VISIBLE);
        if (mGif != null) mGif.setVisibility(View.GONE);
        mComposer.setVisibility(View.VISIBLE);
        mInput.setHint(R.string.friends_chat_hint);

        List<FriendsClient.Message> msgs = mClient.conversation(mChatWith);
        if (msgs.size() == mLastChatCount) return;
        boolean animateNew = mLastChatCount >= 0 && msgs.size() > mLastChatCount;
        int prev = mLastChatCount;
        mLastChatCount = msgs.size();
        mClient.markConversationRead(mChatWith);
        mContent.removeAllViews();
        int maxWidth = (int) (mRoot.getWidth() * 0.76f) > 0 ? (int) (mRoot.getWidth() * 0.76f) : dp(260);
        for (int i = 0; i < msgs.size(); i++) {
            FriendsClient.Message m = msgs.get(i);
            View b = bubbleRow(m, maxWidth);
            mContent.addView(b);
            if (animateNew && i >= prev) Motion.riseIn(b, 0, 10, Motion.SHORT);
        }
        if (msgs.isEmpty()) mContent.addView(body(mCtx.getString(R.string.friends_chat_hint)));
        mScroll.post(() -> mScroll.fullScroll(View.FOCUS_DOWN));
    }

    private View bubbleRow(FriendsClient.Message m, int maxWidth) {
        LinearLayout row = new LinearLayout(mCtx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(m.mine ? (Gravity.END | Gravity.BOTTOM) : (Gravity.START | Gravity.BOTTOM));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(5);
        row.setLayoutParams(rlp);

        ImageView av = roundedAvatar(m.mine ? CsAccount.displayName() : mChatName,
                m.mine ? CsAccount.username() : mChatName, 28, m.mine, m.mine ? "#E6E8EE" : "#3B3B44");
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(28), dp(28));
        if (m.mine) alp.leftMargin = dp(7);
        else alp.rightMargin = dp(7);
        av.setLayoutParams(alp);

        View box = bubble(m, maxWidth);
        if (m.mine) {
            row.addView(box);
            row.addView(av);
        } else {
            row.addView(av);
            row.addView(box);
        }
        return row;
    }

    private View bubble(FriendsClient.Message m, int maxWidth) {
        LinearLayout box = new LinearLayout(mCtx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(m.mine
                ? glassBox("#26262E", "#4A4A55", 14)
                : glassBox("#19191F", "#2E2E35", 14));
        box.setPadding(dp(11), dp(7), dp(11), dp(8));
        int textColor = Color.parseColor(m.mine ? "#F3F5F9" : "#E5E7EB");

        if (m.replyTo != null) {
            LinearLayout quote = new LinearLayout(mCtx);
            quote.setOrientation(LinearLayout.VERTICAL);
            quote.setBackground(glassBox("#121216", "#35353E", 9));
            quote.setPadding(dp(9), dp(5), dp(9), dp(5));
            TextView who = new TextView(mCtx);
            who.setText(replyAuthor(m.replyFrom));
            who.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            who.setTypeface(null, Typeface.BOLD);
            who.setTextColor(Color.parseColor("#E6E8EE"));
            TextView what = new TextView(mCtx);
            what.setText(m.replyBody == null || m.replyBody.isEmpty() ? mCtx.getString(R.string.chat_photo) : m.replyBody);
            what.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            what.setMaxLines(2);
            what.setEllipsize(TextUtils.TruncateAt.END);
            what.setTextColor(Color.parseColor("#9CA3AF"));
            quote.addView(who);
            quote.addView(what);
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            qlp.bottomMargin = dp(6);
            box.addView(quote, qlp);
            quote.setOnClickListener(v -> scrollToMessage(m.replyTo));
        }
        if (m.image != null) {
            ImageView iv = new ImageView(mCtx);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackground(glassBox("#0E0E11", "#2E2E35", 10));
            iv.setAdjustViewBounds(true);
            AvatarLoader.applyRounding(iv, dp(10));
            int w = Math.min(maxWidth - dp(20), dp(230));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(w, (int) (w * 0.62f));
            ilp.bottomMargin = m.hasText() ? dp(6) : 0;
            box.addView(iv, ilp);
            com.craftstudio.cslauncher.friends.ChatMedia.into(m.image, iv);
            iv.setOnClickListener(v -> showPhoto(m.image));
            iv.setOnLongClickListener(v -> { showMessageMenu(m, v); return true; });
        }
        if (m.isInvite()) {
            TextView title = new TextView(mCtx);
            String world = m.inviteWorld == null || m.inviteWorld.isEmpty() ? mCtx.getString(R.string.friends_a_world) : m.inviteWorld;
            title.setText(m.mine ? mCtx.getString(R.string.chat_invite_sent, world) : mCtx.getString(R.string.chat_invite_received, world));
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            title.setTypeface(null, Typeface.BOLD);
            title.setTextColor(textColor);
            title.setMaxWidth(maxWidth - dp(20));
            box.addView(title);
            TextView sub = new TextView(mCtx);
            String engine = isHorizon(m.inviteEngine) ? "CS Engine" : (m.inviteVersion == null || m.inviteVersion.isEmpty() ? "Java" : "Java " + m.inviteVersion);
            FriendsClient.Friend inviter = m.mine ? null : FriendsClient.get().snapshot().friend(m.from);
            boolean live = m.inviteLive(System.currentTimeMillis())
                    || (inviter != null && inviter.hosting() && m.inviteAddress != null && m.inviteAddress.equals(inviter.address));
            sub.setText(live ? engine : mCtx.getString(R.string.chat_invite_expired, engine));
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            sub.setTextColor(Color.parseColor("#9CA3AF"));
            box.addView(sub);
            if (!m.mine && live) {
                TextView join = pillAction(mCtx.getString(R.string.friends_join), "#065F46", "#34D399", "#ECFDF5",
                        v -> JoinWorld.joinFriend(mHost.activity(), m.from, m.inviteAddress, m.inviteEngine == null ? "java" : m.inviteEngine, m.inviteVersion));
                LinearLayout.LayoutParams jlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
                jlp.topMargin = dp(8);
                join.setPadding(dp(14), 0, dp(14), 0);
                box.addView(join, jlp);
            }
        } else if (m.hasText()) {
            TextView t = new TextView(mCtx);
            t.setText(m.body);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            t.setLineSpacing(0, 1.15f);
            t.setTextColor(textColor);
            t.setMaxWidth(maxWidth - dp(20));
            box.addView(t);
        }
        box.setOnLongClickListener(v -> { showMessageMenu(m, v); return true; });
        box.setMinimumWidth(dp(48));
        return box;
    }

    private TextView pinButton(String friendId) {
        boolean pinned = com.craftstudio.cslauncher.friends.FriendsNotifier.isPinned(friendId);
        TextView pin = pillAction(pinned ? "★" : "☆",
                pinned ? "#422006" : "#222229",
                pinned ? "#F59E0B" : "#3B3B44",
                pinned ? "#FDE68A" : "#9CA3AF",
                null);
        pin.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        pin.setPadding(dp(9), 0, dp(9), 0);
        pin.setLayoutParams(new LinearLayout.LayoutParams(dp(32), dp(32)));
        pin.setContentDescription(mCtx.getString(pinned ? R.string.friends_unpin : R.string.friends_pin));
        pin.setOnClickListener(v -> {
            boolean now = !com.craftstudio.cslauncher.friends.FriendsNotifier.isPinned(friendId);
            com.craftstudio.cslauncher.friends.FriendsNotifier.setPinned(friendId, now);
            if (now) com.craftstudio.cslauncher.friends.FriendsNotifier.ensurePermission(mHost.activity());
            toast(now ? R.string.friends_pinned : R.string.friends_unpinned);
            Motion.bounce(v);
            render();
        });
        return pin;
    }

    private String replyAuthor(@Nullable String id) {
        if (id == null) return "";
        if (id.equals(CsAccount.id())) return mCtx.getString(R.string.friends_you);
        FriendsClient.Friend f = mClient.snapshot().friend(id);
        return f != null ? f.name : (mChatName == null ? "" : mChatName);
    }

    private void scrollToMessage(String id) {
        List<FriendsClient.Message> msgs = mClient.conversation(mChatWith);
        for (int i = 0; i < msgs.size() && i < mContent.getChildCount(); i++) {
            if (id.equals(msgs.get(i).id)) {
                View v = mContent.getChildAt(i);
                mScroll.smoothScrollTo(0, Math.max(0, v.getTop() - dp(24)));
                if (Motion.content(mRoot)) v.animate().alpha(0.4f).setDuration(110).withEndAction(() -> v.animate().alpha(1f).setDuration(220).start()).start();
                return;
            }
        }
    }

    private void showMessageMenu(FriendsClient.Message m, View anchor) {
        android.widget.PopupMenu menu = new android.widget.PopupMenu(mCtx, anchor, Gravity.END);
        final int COPY = 1, REPLY = 2, SAVE = 3;
        if (m.hasText()) menu.getMenu().add(0, COPY, 0, R.string.chat_copy);
        menu.getMenu().add(0, REPLY, 1, R.string.chat_reply);
        if (m.image != null) menu.getMenu().add(0, SAVE, 2, R.string.chat_save_photo);
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case COPY: copy(m.body, R.string.chat_copied); return true;
                case REPLY: setReply(m); return true;
                case SAVE:
                    if (m.image != null) com.craftstudio.cslauncher.friends.ChatMedia.save(mCtx, m.image, (url, err) ->
                            toast(err == null ? R.string.chat_photo_saved : R.string.chat_photo_failed));
                    return true;
                default: return false;
            }
        });
        menu.show();
    }

    private void setReply(@Nullable FriendsClient.Message m) {
        mReplyTo = m;
        if (m == null) { mReplyBar.setVisibility(View.GONE); return; }
        mReplyTitle.setText(mCtx.getString(R.string.chat_replying_to, m.mine ? mCtx.getString(R.string.friends_you) : (mChatName == null ? "" : mChatName)));
        mReplyBody.setText(m.hasText() ? m.body : mCtx.getString(R.string.chat_photo));
        Motion.reveal(mReplyBar);
        mInput.requestFocus();
    }

    private void showPhoto(String url) {
        ImageView iv = new ImageView(mCtx);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setAdjustViewBounds(true);
        iv.setBackgroundColor(0xFF0B0E14);
        int pad = dp(8);
        iv.setPadding(pad, pad, pad, pad);
        com.craftstudio.cslauncher.friends.ChatMedia.into(url, iv);
        AlertDialog d = new AlertDialog.Builder(mHost.activity()).setView(iv)
                .setPositiveButton(R.string.chat_save_photo, (dlg, w) -> com.craftstudio.cslauncher.friends.ChatMedia.save(mCtx, url, (u, err) ->
                        toast(err == null ? R.string.chat_photo_saved : R.string.chat_photo_failed)))
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        d.show();
        iv.setOnClickListener(v -> d.dismiss());
    }

    private void sendChat() {
        if (mChatWith == null) return;
        String text = mInput.getText().toString().trim();
        if (text.isEmpty()) { Motion.shake(mInput); return; }
        Motion.bounce(mSend);
        mInput.setText("");
        final String to = mChatWith;
        final String reply = mReplyTo == null ? null : mReplyTo.id;
        setReply(null);
        mClient.send(to, text, reply, null, e -> { if (e != null) toast(e); });
    }

    // ------------------------------------------------------------------ photos

    private void showAttachMenu() {
        if (mChatWith == null || mSendingPhoto) return;
        android.widget.PopupMenu menu = new android.widget.PopupMenu(mCtx, mAttach, Gravity.START);
        menu.getMenu().add(0, 1, 0, R.string.chat_attach_screenshots);
        menu.getMenu().add(0, 2, 1, R.string.chat_attach_gallery);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) showScreenshotPicker(); else pickFromGallery();
            return true;
        });
        menu.show();
    }

    private void pickFromGallery() {
        android.content.Intent intent;
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            intent = new android.content.Intent(android.provider.MediaStore.ACTION_PICK_IMAGES);
        } else {
            intent = new android.content.Intent(android.content.Intent.ACTION_GET_CONTENT);
            intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
        }
        sActive = new java.lang.ref.WeakReference<>(this);
        try {
            mHost.activity().startActivityForResult(intent, REQ_PHOTO);
        } catch (android.content.ActivityNotFoundException e) {
            toast(R.string.chat_photo_failed);
        }
    }

    public static boolean onActivityResult(int requestCode, int resultCode, @Nullable android.content.Intent data) {
        if (requestCode != REQ_PHOTO) return false;
        FriendsPanel p = sActive == null ? null : sActive.get();
        sActive = null;
        if (p == null || resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        p.sendPhoto(data.getData(), null);
        return true;
    }

    private void showScreenshotPicker() {
        final List<java.io.File> shots = com.craftstudio.cslauncher.friends.ChatMedia.screenshots(60);
        if (shots.isEmpty()) { toast(R.string.chat_no_screenshots); return; }
        final int cell = dp(96);
        final int columns = Math.max(3, Math.min(6, (mRoot.getWidth() > 0 ? mRoot.getWidth() : dp(360)) / (cell + dp(8))));
        android.widget.GridView grid = new android.widget.GridView(mCtx);
        grid.setNumColumns(columns);
        grid.setColumnWidth(cell);
        grid.setStretchMode(android.widget.GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(dp(6));
        grid.setVerticalSpacing(dp(6));
        grid.setPadding(dp(12), dp(8), dp(12), dp(8));
        grid.setClipToPadding(false);
        grid.setAdapter(new android.widget.BaseAdapter() {
            @Override public int getCount() { return shots.size(); }
            @Override public Object getItem(int i) { return shots.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View convert, ViewGroup parent) {
                ImageView iv = convert instanceof ImageView ? (ImageView) convert : new ImageView(mCtx);
                iv.setLayoutParams(new android.widget.AbsListView.LayoutParams(cell, (int) (cell * 0.62f)));
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setBackgroundResource(R.drawable.bg_vl_pill);
                iv.setImageDrawable(null);
                final java.io.File f = shots.get(i);
                iv.setTag(f);
                com.craftstudio.cslauncher.friends.ChatMedia.thumbnailAsync(f, cell, b -> { if (f.equals(iv.getTag()) && b != null) iv.setImageBitmap(b); });
                return iv;
            }
        });
        AlertDialog d = new AlertDialog.Builder(mHost.activity())
                .setTitle(R.string.chat_attach_screenshots)
                .setView(grid)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        grid.setOnItemClickListener((parent, view, position, id) -> { d.dismiss(); sendPhoto(null, shots.get(position)); });
        d.show();
    }

    private void sendPhoto(@Nullable android.net.Uri uri, @Nullable java.io.File file) {
        if (mChatWith == null || mSendingPhoto) return;
        final String to = mChatWith;
        final String reply = mReplyTo == null ? null : mReplyTo.id;
        final String caption = mInput.getText().toString().trim();
        mSendingPhoto = true;
        mAttach.setAlpha(0.4f);
        toast(R.string.chat_sending_photo);
        com.craftstudio.cslauncher.friends.ChatMedia.Callback cb = (url, err) -> {
            mSendingPhoto = false;
            mAttach.setAlpha(1f);
            if (url == null) { toast("unreadable".equals(err) ? R.string.chat_photo_too_large : R.string.chat_photo_failed); return; }
            mInput.setText("");
            setReply(null);
            mClient.send(to, caption, reply, url, e -> { if (e != null) toast(e); });
        };
        if (uri != null) com.craftstudio.cslauncher.friends.ChatMedia.send(mCtx, uri, cb);
        else if (file != null) com.craftstudio.cslauncher.friends.ChatMedia.send(file, cb);
        else { mSendingPhoto = false; mAttach.setAlpha(1f); }
    }

    // ------------------------------------------------------------------ actions

    private void inviteAll() {
        E4mcPublisher p = E4mcPublisher.get();
        if (!p.isPublished()) return;
        act(() -> mClient.invite(null, p.address(), null, "java", e -> {
            done(e);
            if (e == null) { HostSettings.noteInvitedAll(); toast(R.string.friends_invite_sent); }
        }));
    }

    private void act(Runnable r) {
        if (mBusy) return;
        mBusy = true;
        r.run();
    }

    private void done(@Nullable String error) {
        mBusy = false;
        if (error != null) toast(error);
        render();
    }

    private void openProUpgrade() {
        new com.kdt.mcgui.DiscordInviteDialog(mCtx, com.kdt.mcgui.DiscordInviteDialog.Kind.DISCORD).show();
    }

    // ------------------------------------------------------------------ modern dark glass widgets

    private ImageView roundedAvatar(@Nullable String displayName, @Nullable String username, int sizeDp, boolean isMine, String strokeHex) {
        ImageView iv = new ImageView(mCtx);
        iv.setBackground(glassBox("#1B1B21", strokeHex, Math.round(sizeDp * 0.25f)));
        iv.setPadding(dp(1), dp(1), dp(1), dp(1));
        AvatarLoader.applyRounding(iv, dp(sizeDp) * 0.23f);
        AvatarLoader.into(iv, displayName, username, isMine);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        lp.rightMargin = dp(10);
        iv.setLayoutParams(lp);
        return iv;
    }

    private View avatarWithStatusDot(@Nullable String displayName, @Nullable String username, @Nullable Bitmap directFace, int sizeDp, String dotHex, boolean isMine) {
        FrameLayout frame = new FrameLayout(mCtx);
        ImageView iv = new ImageView(mCtx);
        iv.setBackground(glassBox("#1B1B21", "#34343D", Math.round(sizeDp * 0.25f)));
        iv.setPadding(dp(1), dp(1), dp(1), dp(1));
        AvatarLoader.applyRounding(iv, dp(sizeDp) * 0.23f);
        if (directFace != null) {
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(directFace);
        } else {
            AvatarLoader.into(iv, displayName, username, isMine);
        }
        frame.addView(iv, new FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));

        int dotSize = Math.max(dp(9), Math.round(dp(sizeDp) * 0.27f));
        View dot = new View(mCtx);
        GradientDrawable dg = new GradientDrawable();
        dg.setShape(GradientDrawable.OVAL);
        dg.setColor(Color.parseColor(dotHex));
        dg.setStroke(dp(2), Color.parseColor("#111115"));
        dot.setBackground(dg);
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dotSize, dotSize, Gravity.END | Gravity.BOTTOM);
        dlp.rightMargin = -dp(1);
        dlp.bottomMargin = -dp(1);
        frame.addView(dot, dlp);

        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        flp.rightMargin = dp(11);
        frame.setLayoutParams(flp);
        return frame;
    }

    private LinearLayout glassCard(String fillHex, String strokeHex) {
        LinearLayout c = new LinearLayout(mCtx);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(glassBox(fillHex, strokeHex, 16));
        int pad = dp(14);
        c.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        c.setLayoutParams(lp);
        return c;
    }

    private LinearLayout gradientCard(String topHex, String bottomHex, String strokeHex) {
        LinearLayout c = new LinearLayout(mCtx);
        c.setOrientation(LinearLayout.VERTICAL);
        if (LauncherBackground.isGlassActive(mCtx)) {
            c.setBackground(LauncherBackground.makeGlassDrawable(mCtx, 16, true));
        } else {
            GradientDrawable gd = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.parseColor(topHex), Color.parseColor(bottomHex)}
            );
            gd.setCornerRadius(dp(16));
            gd.setStroke(Math.max(1, dp(1)), Color.parseColor(strokeHex));
            c.setBackground(gd);
        }
        int pad = dp(14);
        c.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        c.setLayoutParams(lp);
        return c;
    }

    private LinearLayout glassRow(String fillHex, String strokeHex) {
        LinearLayout r = hrow();
        r.setBackground(glassBox(fillHex, strokeHex, 13));
        r.setPadding(dp(11), dp(9), dp(11), dp(9));
        return r;
    }

    /** Neutral frosted-glass drawable that automatically turns translucent over custom wallpapers. */
    private GradientDrawable glassBox(String fillHex, String strokeHex, int radiusDp) {
        int baseColor = Color.parseColor(fillHex);
        if (LauncherBackground.isGlassActive(mCtx) && isDarkNeutral(baseColor)) {
            int alphaPct = Math.max(28, Math.min(82,
                    androidx.preference.PreferenceManager.getDefaultSharedPreferences(mCtx)
                            .getInt("customBgGlassAlpha", 52)));
            int a = Math.round(alphaPct * 2.55f);
            baseColor = Color.argb(a, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor));
        }
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(baseColor);
        gd.setCornerRadius(dp(radiusDp));
        gd.setStroke(Math.max(1, dp(1)), Color.parseColor(strokeHex));
        return gd;
    }

    private GradientDrawable solidBox(String fillHex, String strokeHex, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        gd.setCornerRadius(dp(radiusDp));
        gd.setStroke(Math.max(1, dp(1)), Color.parseColor(strokeHex));
        return gd;
    }

    private static boolean isDarkNeutral(int argb) {
        int r = Color.red(argb), g = Color.green(argb), b = Color.blue(argb);
        return r < 60 && g < 60 && b < 72;
    }

    private GradientDrawable transparentBox() {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.TRANSPARENT);
        gd.setCornerRadius(dp(11));
        return gd;
    }

    private TextView miniBadge(String text, String bgHex, String strokeHex, String fgHex) {
        TextView tv = new TextView(mCtx);
        tv.setText(text);
        tv.setTextColor(Color.parseColor(fgHex));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setLetterSpacing(0.04f);
        tv.setBackground(glassBox(bgHex, strokeHex, 6));
        tv.setPadding(dp(5), dp(1), dp(5), dp(1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private TextView pillAction(String text, String bgHex, String strokeHex, String fgHex, @Nullable View.OnClickListener l) {
        TextView t = new TextView(mCtx);
        t.setText(text);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setTextColor(Color.parseColor(fgHex));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        t.setTypeface(null, Typeface.BOLD);
        t.setBackground(glassBox(bgHex, strokeHex, 11));
        t.setPadding(dp(12), 0, dp(12), 0);
        CSAnimationEngine.attachPressFeedback(t);
        if (l != null) t.setOnClickListener(l);
        return t;
    }

    private LinearLayout hrow() {
        LinearLayout r = new LinearLayout(mCtx);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        r.setLayoutParams(lp);
        return r;
    }

    private LinearLayout vcol() {
        LinearLayout c = new LinearLayout(mCtx);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return c;
    }

    private View gap() {
        View v = new View(mCtx);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(8), 1));
        return v;
    }

    private View gapSmall() {
        View v = new View(mCtx);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(5), 1));
        return v;
    }

    private TextView heading(String text) {
        TextView t = new TextView(mCtx);
        t.setText(text);
        t.setTextColor(Color.parseColor("#F3F5F9"));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        t.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(mCtx, R.font.noto_sans_bold));
        return t;
    }

    private TextView strong(String text) {
        TextView t = new TextView(mCtx);
        t.setText(text);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setTextColor(Color.parseColor("#F3F5F9"));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        t.setTypeface(null, Typeface.BOLD);
        return t;
    }

    private TextView body(String text) {
        TextView t = new TextView(mCtx);
        t.setText(text);
        t.setTextColor(Color.parseColor("#9CA3AF"));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        t.setLineSpacing(0, 1.18f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(5);
        t.setLayoutParams(lp);
        return t;
    }

    private TextView dim(String text) {
        TextView t = new TextView(mCtx);
        t.setText(text);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setTextColor(Color.parseColor("#9CA3AF"));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        return t;
    }

    private TextView eyebrow(String text) {
        TextView t = dim(text.toUpperCase(Locale.ROOT));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        t.setLetterSpacing(0.08f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.parseColor("#676D78"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        t.setLayoutParams(lp);
        return t;
    }

    private TextView statusLine(String text, int colorRes) {
        TextView t = new TextView(mCtx);
        t.setText(text);
        t.setTextColor(color(colorRes));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        t.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        t.setLayoutParams(lp);
        return t;
    }

    private TextView pill(String text) {
        TextView t = new TextView(mCtx);
        t.setText(text);
        t.setTextColor(Color.parseColor("#D4D4DC"));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        t.setBackground(glassBox("#222229", "#3B3B44", 99));
        t.setPadding(dp(10), dp(4), dp(10), dp(4));
        return t;
    }

    private TextView statusBadge(E4mcPublisher p) {
        int text, colorRes;
        switch (p.phase()) {
            case PUBLISHED: text = R.string.host_status_live; colorRes = R.color.vl_ok; break;
            case STARTING: text = R.string.host_status_connecting; colorRes = R.color.vl_warn; break;
            case FAILED: text = R.string.host_status_down; colorRes = R.color.vl_bad; break;
            default: text = R.string.host_status_stopped; colorRes = R.color.vl_text_dim;
        }
        TextView t = pill("●  " + mCtx.getString(text));
        t.setTextColor(color(colorRes));
        t.setTypeface(null, Typeface.BOLD);
        return t;
    }

    private LinearLayout settingRow(int icon, String title, String value, @Nullable String hint, @Nullable View action) {
        LinearLayout row = glassRow("#1B1B21", "#2E2E35");
        row.addView(iconTile(icon));
        row.addView(gap());
        LinearLayout text = vcol();
        text.addView(strong(title));
        TextView val = pill(value);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(4);
        val.setLayoutParams(plp);
        text.addView(val);
        if (hint != null && !hint.isEmpty()) text.addView(dim(hint));
        row.addView(text);
        if (action != null) {
            row.addView(gap());
            row.addView(action);
        }
        return row;
    }

    private View iconTile(int icon) {
        ImageView iv = new ImageView(mCtx);
        iv.setImageResource(icon);
        iv.setBackground(glassBox("#23232A", "#3B3B44", 10));
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iv.setPadding(dp(8), dp(8), dp(8), dp(8));
        iv.setImageTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#E5E7EB")));
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
        return iv;
    }

    private TextView button(String text, int bg, View.OnClickListener l) {
        TextView t = new TextView(mCtx);
        t.setText(text);
        t.setGravity(Gravity.CENTER);
        boolean platinum = bg == R.drawable.bg_vl_btn_primary;
        t.setTextColor(color(platinum ? R.color.vl_platinum_text : R.color.vl_text));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        t.setTypeface(null, Typeface.BOLD);
        t.setBackgroundResource(bg);
        t.setMinWidth(dp(44));
        CSAnimationEngine.attachPressFeedback(t);
        t.setPadding(dp(14), 0, dp(14), 0);
        t.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));
        t.setOnClickListener(l);
        return t;
    }

    private TextView smallButton(String text, int bg, View.OnClickListener l) {
        TextView t = button(text, bg, l);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        t.setPadding(dp(11), 0, dp(11), 0);
        t.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        return t;
    }

    private static boolean isHostPort(String text) {
        int i = text.lastIndexOf(':');
        if (i <= 0 || i == text.length() - 1) return false;
        try {
            int port = Integer.parseInt(text.substring(i + 1));
            return port > 0 && port <= 65535;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private int dp(int v) { return Math.round(v * mDp); }
    private int color(int res) { return ContextCompat.getColor(mCtx, res); }
    private static boolean isHorizon(@Nullable String engine) { return engine != null && engine.toLowerCase(Locale.ROOT).contains("horizon"); }

    private void copy(@Nullable String text, int toastRes) {
        if (text == null) return;
        ClipboardManager cm = (ClipboardManager) mCtx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("CS", text));
        toast(toastRes);
    }

    private void hideKeyboard(View v) {
        InputMethodManager imm = (InputMethodManager) mCtx.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    private void toast(int res) { Toast.makeText(mCtx, res, Toast.LENGTH_SHORT).show(); }
    private void toast(String s) { Toast.makeText(mCtx, s, Toast.LENGTH_SHORT).show(); }
}
