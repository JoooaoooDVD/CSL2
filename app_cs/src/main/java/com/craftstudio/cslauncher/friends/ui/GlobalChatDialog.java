package com.craftstudio.cslauncher.friends.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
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
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.friends.AvatarLoader;
import com.craftstudio.cslauncher.friends.CsAccount;
import com.craftstudio.cslauncher.friends.FriendLinks;
import com.craftstudio.cslauncher.friends.FriendsClient;
import com.craftstudio.cslauncher.friends.GlobalChatApi;
import com.craftstudio.cslauncher.utils.CSAnimationEngine;
import com.craftstudio.cslauncher.utils.motion.Motion;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Upgraded Global Chat dialog & shared message-card builder for CS Launcher Plus.
 *
 * <p>Uses the shared {@code cs-social} backend with a free {@code PLUS} badge and renders real
 * rounded Minecraft player heads ({@link AvatarLoader}) beside every message.</p>
 */
public final class GlobalChatDialog {
    private static final long REFRESH_MS = 4000L;

    private GlobalChatDialog() {}

    public static void show(@NonNull Activity activity) {
        final float dp = activity.getResources().getDisplayMetrics().density;
        final Handler main = new Handler(Looper.getMainLooper());
        final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "cs-global-chat");
            t.setDaemon(true);
            return t;
        });
        final boolean[] alive = {true};
        final boolean[] sending = {false};
        final int[] lastCount = {-1};
        final GlobalChatApi.Message[] replyTo = {null};

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable rootBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#121620"), Color.parseColor("#0D1017")}
        );
        rootBg.setCornerRadius(18 * dp);
        rootBg.setStroke(Math.max(1, Math.round(dp)), Color.parseColor("#283044"));
        root.setBackground(rootBg);
        int pad = Math.round(14 * dp);
        root.setPadding(pad, pad, pad, pad);

        // Header
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(activity);
        title.setText("Global Chat");
        title.setTextColor(Color.parseColor("#F5F7FC"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(null, Typeface.BOLD);
        header.addView(title);

        header.addView(makeBadge(activity, "PLUS", "#0C4A6E", "#38BDF8", "#7DD3FC", dp));

        View spacer = new View(activity);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        header.addView(spacer);

        TextView closeBtn = new TextView(activity);
        closeBtn.setText("✕");
        closeBtn.setTextColor(Color.parseColor("#CBD5E1"));
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setBackground(roundBox("#1B2130", "#2C354A", 99, dp));
        CSAnimationEngine.attachPressFeedback(closeBtn);
        header.addView(closeBtn, new LinearLayout.LayoutParams(Math.round(32 * dp), Math.round(32 * dp)));
        root.addView(header);

        TextView status = new TextView(activity);
        status.setText("Connecting to Global Chat…");
        status.setTextColor(Color.parseColor("#94A3B8"));
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        status.setPadding(0, Math.round(4 * dp), 0, Math.round(10 * dp));
        root.addView(status);

        // Messages area
        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        root.addView(scroll);

        // Reply bar
        LinearLayout replyBar = new LinearLayout(activity);
        replyBar.setOrientation(LinearLayout.HORIZONTAL);
        replyBar.setGravity(Gravity.CENTER_VERTICAL);
        replyBar.setVisibility(View.GONE);
        replyBar.setPadding(Math.round(10 * dp), Math.round(7 * dp), Math.round(10 * dp), Math.round(7 * dp));
        replyBar.setBackground(roundBox("#182133", "#2C4266", 12, dp));
        LinearLayout.LayoutParams rblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rblp.topMargin = Math.round(8 * dp);
        replyBar.setLayoutParams(rblp);
        TextView replyLabel = new TextView(activity);
        replyLabel.setTextColor(Color.parseColor("#93C5FD"));
        replyLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        replyLabel.setMaxLines(1);
        replyLabel.setEllipsize(TextUtils.TruncateAt.END);
        replyLabel.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        replyBar.addView(replyLabel);
        TextView replyCancel = new TextView(activity);
        replyCancel.setText("✕");
        replyCancel.setTextColor(Color.parseColor("#94A3B8"));
        replyCancel.setPadding(Math.round(10 * dp), 0, Math.round(2 * dp), 0);
        replyCancel.setOnClickListener(v -> {
            replyTo[0] = null;
            Motion.hide(replyBar, true);
        });
        replyBar.addView(replyCancel);
        root.addView(replyBar);

        // Composer
        LinearLayout composer = new LinearLayout(activity);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = Math.round(10 * dp);
        composer.setLayoutParams(clp);

        EditText input = new EditText(activity);
        input.setHint(CsAccount.isSignedIn() ? "Write a message…" : "Sign in to chat");
        input.setEnabled(CsAccount.isSignedIn());
        input.setSingleLine(true);
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(Color.parseColor("#64748B"));
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setBackground(roundBox("#171C27", "#2A3347", 14, dp));
        input.setPadding(Math.round(14 * dp), Math.round(10 * dp), Math.round(14 * dp), Math.round(10 * dp));
        input.setLayoutParams(new LinearLayout.LayoutParams(0, Math.round(44 * dp), 1f));
        composer.addView(input);

        TextView sendBtn = new TextView(activity);
        sendBtn.setText("Send");
        sendBtn.setTextColor(Color.parseColor("#0B0E14"));
        sendBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sendBtn.setTypeface(null, Typeface.BOLD);
        sendBtn.setGravity(Gravity.CENTER);
        sendBtn.setBackground(roundBox("#F1F5F9", "#FFFFFF", 14, dp));
        CSAnimationEngine.attachPressFeedback(sendBtn);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(44 * dp));
        blp.leftMargin = Math.round(8 * dp);
        sendBtn.setLayoutParams(blp);
        sendBtn.setPadding(Math.round(18 * dp), 0, Math.round(18 * dp), 0);
        composer.addView(sendBtn);
        root.addView(composer);

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(root)
                .create();
        closeBtn.setOnClickListener(v -> dialog.dismiss());

        final Runnable[] pollHolder = new Runnable[1];

        final Runnable load = () -> {
            if (!alive[0]) return;
            io.execute(() -> {
                try {
                    List<GlobalChatApi.Message> msgs = GlobalChatApi.list(50, CsAccount.token());
                    main.post(() -> {
                        if (!alive[0]) return;
                        status.setText("Shared across CS Launcher  ·  Tap any player to reply or add friend");
                        boolean animateNew = lastCount[0] >= 0 && msgs.size() > lastCount[0];
                        int prevCount = lastCount[0];
                        lastCount[0] = msgs.size();
                        list.removeAllViews();
                        if (msgs.isEmpty()) {
                            TextView empty = new TextView(activity);
                            empty.setText("No messages yet. Say hello!");
                            empty.setTextColor(Color.parseColor("#64748B"));
                            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                            empty.setGravity(Gravity.CENTER);
                            empty.setPadding(0, Math.round(32 * dp), 0, Math.round(32 * dp));
                            list.addView(empty);
                        } else {
                            for (int i = 0; i < msgs.size(); i++) {
                                GlobalChatApi.Message m = msgs.get(i);
                                View row = buildMessageView(activity, m, dp, () ->
                                        showPlayerActions(activity, m, () -> {
                                            replyTo[0] = m;
                                            replyLabel.setText("↩ Replying to " + m.senderName + ": " + clip(m.body, 42));
                                            Motion.reveal(replyBar);
                                            input.requestFocus();
                                        }));
                                list.addView(row);
                                if (animateNew && i >= prevCount) {
                                    Motion.riseIn(row, 0, 10, Motion.SHORT);
                                }
                            }
                        }
                        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
                    });
                } catch (Exception e) {
                    main.post(() -> {
                        if (!alive[0]) return;
                        status.setText("Offline: " + (e.getMessage() == null ? "network error" : e.getMessage()));
                    });
                }
            });
        };

        Runnable sendAction = () -> {
            if (sending[0]) return;
            String token = CsAccount.token();
            if (token == null) { Toast.makeText(activity, "Sign in to CS Friends first", Toast.LENGTH_SHORT).show(); return; }
            String text = input.getText().toString().trim();
            if (text.isEmpty()) { Motion.shake(input); return; }
            Motion.bounce(sendBtn);
            sending[0] = true;
            sendBtn.setAlpha(0.55f);
            Long replyId = replyTo[0] == null ? null : replyTo[0].id;
            io.execute(() -> {
                try {
                    GlobalChatApi.send(token, text, replyId);
                    main.post(() -> {
                        sending[0] = false;
                        sendBtn.setAlpha(1f);
                        input.setText("");
                        replyTo[0] = null;
                        replyBar.setVisibility(View.GONE);
                        load.run();
                    });
                } catch (Exception e) {
                    main.post(() -> {
                        sending[0] = false;
                        sendBtn.setAlpha(1f);
                        Toast.makeText(activity, e.getMessage() == null ? "Failed to send" : e.getMessage(), Toast.LENGTH_SHORT).show();
                    });
                }
            });
        };
        sendBtn.setOnClickListener(v -> sendAction.run());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                sendAction.run();
                return true;
            }
            return false;
        });

        pollHolder[0] = new Runnable() {
            @Override
            public void run() {
                if (!alive[0]) return;
                load.run();
                main.postDelayed(this, REFRESH_MS);
            }
        };

        dialog.setOnDismissListener(d -> {
            alive[0] = false;
            main.removeCallbacks(pollHolder[0]);
            io.shutdownNow();
        });
        dialog.show();
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setWindowAnimations(R.style.Animation_CS_Dialog);
            int width = Math.min(Math.round(activity.getResources().getDisplayMetrics().widthPixels * 0.90f), Math.round(700 * dp));
            int height = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.90f);
            w.setLayout(width, height);
        }
        CSAnimationEngine.animateDialogContentView(root);
        main.post(pollHolder[0]);
    }

    /**
     * Builds one sleek Global Chat row WITH a real rounded Minecraft player head avatar,
     * incoming/outgoing alignment, crisp OWNER/PRO/PLUS badges, reply quote, and timestamp.
     * Reused directly inside the redesigned {@link FriendsPanel} Global Chat tab!
     */
    @NonNull
    public static View buildMessageView(
            @NonNull Context ctx,
            @NonNull GlobalChatApi.Message m,
            float dp,
            @NonNull Runnable onClick
    ) {
        final String myId = CsAccount.id();
        final String myCode = CsAccount.code();
        final boolean isMine = (myId != null && !myId.isEmpty() && myId.equals(m.senderId))
                || (myCode != null && !myCode.isEmpty() && myCode.equalsIgnoreCase(m.senderCode));

        LinearLayout outer = new LinearLayout(ctx);
        outer.setOrientation(LinearLayout.HORIZONTAL);
        outer.setGravity(isMine ? (Gravity.END | Gravity.TOP) : (Gravity.START | Gravity.TOP));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.bottomMargin = Math.round(8 * dp);
        outer.setLayoutParams(olp);

        // Crisp rounded player head avatar
        int avatarSize = Math.round(34 * dp);
        ImageView avatar = new ImageView(ctx);
        avatar.setBackground(roundBox("#1F2636", m.isOwnerSender() ? "#F59E0B" : (isMine ? "#38BDF8" : "#334155"), 9, dp));
        int padAvatar = Math.round(1 * dp);
        avatar.setPadding(padAvatar, padAvatar, padAvatar, padAvatar);
        AvatarLoader.applyRounding(avatar, 8.5f * dp);
        AvatarLoader.into(avatar, m.senderName, m.senderUsername, isMine);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(avatarSize, avatarSize);
        if (isMine) alp.leftMargin = Math.round(8 * dp);
        else alp.rightMargin = Math.round(8 * dp);
        alp.topMargin = Math.round(2 * dp);
        avatar.setLayoutParams(alp);

        // Message bubble card
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        if (m.isOwnerSender()) {
            card.setBackground(roundBox("#2A1E0A", "#D97706", 14, dp));
        } else if (isMine) {
            card.setBackground(roundBox("#182738", "#2E5B88", 14, dp));
        } else {
            card.setBackground(roundBox("#171B26", "#262E40", 14, dp));
        }
        int ph = Math.round(11 * dp);
        int pv = Math.round(8 * dp);
        card.setPadding(ph, pv, ph, pv);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        card.setLayoutParams(clp);
        CSAnimationEngine.attachPressFeedback(card);
        card.setOnClickListener(v -> onClick.run());

        // Sender header row
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView name = new TextView(ctx);
        name.setText(m.senderName.isEmpty() ? m.senderUsername : m.senderName);
        name.setTextColor(m.isOwnerSender() ? Color.parseColor("#FDE68A")
                : (isMine ? Color.parseColor("#7DD3FC") : Color.parseColor("#F1F5F9")));
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        name.setTypeface(null, Typeface.BOLD);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(name);

        if (m.isOwnerSender()) top.addView(makeBadge(ctx, "OWNER", "#78350F", "#F59E0B", "#FEF3C7", dp));
        if (m.isPro) top.addView(makeBadge(ctx, "PRO", "#4C1D95", "#8B5CF6", "#EDE9FE", dp));
        if (m.isPlus()) top.addView(makeBadge(ctx, "PLUS", "#0C4A6E", "#38BDF8", "#E0F2FE", dp));

        View hSpacer = new View(ctx);
        hSpacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        top.addView(hSpacer);

        String timeText = formatTime(m.createdAt);
        if (!timeText.isEmpty()) {
            TextView tvTime = new TextView(ctx);
            tvTime.setText(timeText);
            tvTime.setTextColor(Color.parseColor("#64748B"));
            tvTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            top.addView(tvTime);
        }
        card.addView(top);

        // Numeric ID sub-tag
        if (!m.senderCode.isEmpty()) {
            TextView idTv = new TextView(ctx);
            idTv.setText("#" + FriendLinks.numericId(m.senderCode));
            idTv.setTextColor(Color.parseColor("#64748B"));
            idTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            idTv.setTypeface(Typeface.MONOSPACE);
            card.addView(idTv);
        }

        // Reply quote strip
        if (m.replySender != null && !m.replySender.isEmpty()) {
            LinearLayout quote = new LinearLayout(ctx);
            quote.setOrientation(LinearLayout.HORIZONTAL);
            quote.setGravity(Gravity.CENTER_VERTICAL);
            quote.setBackground(roundBox("#111622", "#2C3A52", 8, dp));
            quote.setPadding(Math.round(8 * dp), Math.round(4 * dp), Math.round(8 * dp), Math.round(4 * dp));
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            qlp.topMargin = Math.round(4 * dp);
            qlp.bottomMargin = Math.round(2 * dp);
            quote.setLayoutParams(qlp);

            TextView rep = new TextView(ctx);
            rep.setText("↩ " + m.replySender + ": " + clip(m.replySnippet == null ? "" : m.replySnippet, 55));
            rep.setTextColor(Color.parseColor("#94A3B8"));
            rep.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            rep.setMaxLines(1);
            rep.setEllipsize(TextUtils.TruncateAt.END);
            quote.addView(rep);
            card.addView(quote);
        }

        // Message body
        TextView body = new TextView(ctx);
        String content = m.body;
        if (content.isEmpty() && m.mediaUrl != null) content = "[Media] " + m.mediaUrl;
        body.setText(content);
        body.setTextColor(Color.parseColor("#E2E8F0"));
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        body.setLineSpacing(0, 1.15f);
        body.setPadding(0, Math.round(4 * dp), 0, 0);
        card.addView(body);

        if (isMine) {
            outer.addView(card);
            outer.addView(avatar);
        } else {
            outer.addView(avatar);
            outer.addView(card);
        }
        return outer;
    }

    public static void showPlayerActions(@NonNull Activity act, @NonNull GlobalChatApi.Message m, @NonNull Runnable onReply) {
        String numId = FriendLinks.numericId(m.senderCode);
        String[] items = new String[]{
                "Reply to " + m.senderName,
                numId.isEmpty() ? "Add Friend" : "Add Friend (ID " + numId + ")",
                numId.isEmpty() ? "Copy Name" : "Copy Friend ID (" + numId + ")",
                "Copy Message"
        };
        new AlertDialog.Builder(act)
                .setTitle(m.senderName + (m.isPlus() ? "  [PLUS]" : m.isOwnerSender() ? "  [OWNER]" : m.isPro ? "  [PRO]" : ""))
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        onReply.run();
                    } else if (which == 1) {
                        if (m.senderCode.isEmpty()) { Toast.makeText(act, "Player ID unavailable", Toast.LENGTH_SHORT).show(); return; }
                        FriendsClient.get().addFriend(m.senderCode, err ->
                                Toast.makeText(act, err == null ? "Friend request sent to " + m.senderName + "!" : err, Toast.LENGTH_SHORT).show());
                    } else if (which == 2) {
                        String val = numId.isEmpty() ? m.senderName : numId;
                        copyText(act, "CS Friend ID", val);
                    } else if (which == 3) {
                        copyText(act, "Message", m.body);
                    }
                })
                .show();
    }

    private static void copyText(Context ctx, String label, String val) {
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, val));
        Toast.makeText(ctx, "Copied: " + clip(val, 24), Toast.LENGTH_SHORT).show();
    }

    static TextView makeBadge(Context ctx, String text, String bgHex, String strokeHex, String fgHex, float dp) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(Color.parseColor(fgHex));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setLetterSpacing(0.04f);
        tv.setBackground(roundBox(bgHex, strokeHex, 6, dp));
        tv.setPadding(Math.round(5.5f * dp), Math.round(1.5f * dp), Math.round(5.5f * dp), Math.round(1.5f * dp));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Math.round(6 * dp);
        tv.setLayoutParams(lp);
        return tv;
    }

    static GradientDrawable roundBox(String fillHex, String strokeHex, float radiusDp, float dp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        gd.setCornerRadius(radiusDp * dp);
        gd.setStroke(Math.max(1, Math.round(dp)), Color.parseColor(strokeHex));
        return gd;
    }

    private static String formatTime(@Nullable String iso) {
        if (iso == null || iso.length() < 16) return "";
        int t = iso.indexOf('T');
        if (t < 0 || t + 6 > iso.length()) return "";
        return iso.substring(t + 1, t + 6);
    }

    public static String clip(@Nullable String s, int max) {
        if (s == null) return "";
        String t = s.replace('\n', ' ').trim();
        return t.length() <= max ? t : t.substring(0, Math.max(1, max - 1)) + "…";
    }
}
