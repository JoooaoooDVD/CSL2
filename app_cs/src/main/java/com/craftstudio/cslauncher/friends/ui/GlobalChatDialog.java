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
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.craftstudio.cslauncher.friends.CsAccount;
import com.craftstudio.cslauncher.friends.FriendLinks;
import com.craftstudio.cslauncher.friends.FriendsClient;
import com.craftstudio.cslauncher.friends.GlobalChatApi;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shared CS Global Chat dialog inside CS Launcher Plus.
 * Uses the exact same {@code cs-social} backend as X/Pro, with a free {@code PLUS} badge shown
 * on messages from CS Launcher Plus.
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
        final GlobalChatApi.Message[] replyTo = {null};

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#111419"));
        int pad = Math.round(14 * dp);
        root.setPadding(pad, pad, pad, pad);

        // Header
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(activity);
        title.setText("Global Chat");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        title.setLayoutParams(tlp);
        header.addView(title);

        TextView plusPill = makeBadge(activity, "PLUS", "#0EA5E9", "#E0F2FE", dp);
        header.addView(plusPill);

        TextView closeBtn = new TextView(activity);
        closeBtn.setText("  Close");
        closeBtn.setTextColor(Color.parseColor("#9CA3AF"));
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        closeBtn.setPadding(Math.round(10 * dp), Math.round(4 * dp), Math.round(2 * dp), Math.round(4 * dp));
        header.addView(closeBtn);
        root.addView(header);

        TextView status = new TextView(activity);
        status.setText("Loading messages…");
        status.setTextColor(Color.parseColor("#9CA3AF"));
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        status.setPadding(0, Math.round(4 * dp), 0, Math.round(8 * dp));
        root.addView(status);

        // Messages area
        ScrollView scroll = new ScrollView(activity);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scroll.setLayoutParams(slp);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        root.addView(scroll);

        // Reply bar
        LinearLayout replyBar = new LinearLayout(activity);
        replyBar.setOrientation(LinearLayout.HORIZONTAL);
        replyBar.setGravity(Gravity.CENTER_VERTICAL);
        replyBar.setVisibility(View.GONE);
        replyBar.setPadding(Math.round(8 * dp), Math.round(6 * dp), Math.round(8 * dp), Math.round(6 * dp));
        GradientDrawable rbBg = new GradientDrawable();
        rbBg.setColor(Color.parseColor("#1D2430"));
        rbBg.setCornerRadius(8 * dp);
        replyBar.setBackground(rbBg);
        TextView replyLabel = new TextView(activity);
        replyLabel.setTextColor(Color.parseColor("#93C5FD"));
        replyLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        replyLabel.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        replyBar.addView(replyLabel);
        TextView replyCancel = new TextView(activity);
        replyCancel.setText("✕");
        replyCancel.setTextColor(Color.parseColor("#9CA3AF"));
        replyCancel.setPadding(Math.round(8 * dp), 0, Math.round(2 * dp), 0);
        replyCancel.setOnClickListener(v -> { replyTo[0] = null; replyBar.setVisibility(View.GONE); });
        replyBar.addView(replyCancel);
        root.addView(replyBar);

        // Composer
        LinearLayout composer = new LinearLayout(activity);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = Math.round(8 * dp);
        composer.setLayoutParams(clp);

        EditText input = new EditText(activity);
        input.setHint(CsAccount.isSignedIn() ? "Message Global Chat…" : "Sign in to chat");
        input.setEnabled(CsAccount.isSignedIn());
        input.setSingleLine(true);
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(Color.parseColor("#6B7280"));
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        GradientDrawable inBg = new GradientDrawable();
        inBg.setColor(Color.parseColor("#1B2028"));
        inBg.setCornerRadius(12 * dp);
        inBg.setStroke(Math.round(1 * dp), Color.parseColor("#2E3745"));
        input.setBackground(inBg);
        int ip = Math.round(12 * dp);
        input.setPadding(ip, Math.round(9 * dp), ip, Math.round(9 * dp));
        input.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        composer.addView(input);

        TextView sendBtn = new TextView(activity);
        sendBtn.setText("Send");
        sendBtn.setTextColor(Color.parseColor("#0B0D10"));
        sendBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sendBtn.setTypeface(null, Typeface.BOLD);
        sendBtn.setGravity(Gravity.CENTER);
        GradientDrawable sBg = new GradientDrawable();
        sBg.setColor(Color.parseColor("#F3F4F6"));
        sBg.setCornerRadius(12 * dp);
        sendBtn.setBackground(sBg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(40 * dp));
        blp.leftMargin = Math.round(8 * dp);
        sendBtn.setLayoutParams(blp);
        sendBtn.setPadding(Math.round(16 * dp), 0, Math.round(16 * dp), 0);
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
                        status.setText("Shared across CS Launcher · Free PLUS tag active");
                        list.removeAllViews();
                        for (GlobalChatApi.Message m : msgs) {
                            list.addView(buildMessageView(activity, m, dp, () -> {
                                showPlayerActions(activity, m, () -> {
                                    replyTo[0] = m;
                                    replyLabel.setText("Replying to " + m.senderName + ": " + clip(m.body, 40));
                                    replyBar.setVisibility(View.VISIBLE);
                                });
                            }));
                        }
                        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
                    });
                } catch (Exception e) {
                    main.post(() -> {
                        if (!alive[0]) return;
                        status.setText("Global Chat offline: " + (e.getMessage() == null ? "network error" : e.getMessage()));
                    });
                }
            });
        };

        Runnable sendAction = () -> {
            if (sending[0]) return;
            String token = CsAccount.token();
            if (token == null) { Toast.makeText(activity, "Sign in to CS Friends first", Toast.LENGTH_SHORT).show(); return; }
            String text = input.getText().toString().trim();
            if (text.isEmpty()) return;
            sending[0] = true;
            sendBtn.setAlpha(0.5f);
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
            int width = Math.min(Math.round(activity.getResources().getDisplayMetrics().widthPixels * 0.88f), Math.round(680 * dp));
            int height = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.88f);
            w.setLayout(width, height);
        }
        main.post(pollHolder[0]);
    }

    private static View buildMessageView(Context ctx, GlobalChatApi.Message m, float dp, Runnable onClick) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        if (m.isOwnerSender()) {
            bg.setColor(Color.parseColor("#2A1E0A"));
            bg.setStroke(Math.round(1 * dp), Color.parseColor("#F59E0B"));
        } else {
            bg.setColor(Color.parseColor("#181C24"));
            bg.setStroke(Math.round(1 * dp), Color.parseColor("#252C38"));
        }
        bg.setCornerRadius(10 * dp);
        card.setBackground(bg);
        int p = Math.round(9 * dp);
        card.setPadding(p, Math.round(7 * dp), p, Math.round(7 * dp));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Math.round(6 * dp);
        card.setLayoutParams(lp);
        card.setOnClickListener(v -> onClick.run());

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(ctx);
        name.setText(m.senderName.isEmpty() ? m.senderUsername : m.senderName);
        name.setTextColor(m.isOwnerSender() ? Color.parseColor("#FFD86B") : Color.WHITE);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        name.setTypeface(null, Typeface.BOLD);
        top.addView(name);

        if (m.isOwnerSender()) top.addView(makeBadge(ctx, "OWNER", "#92400E", "#FDE68A", dp));
        if (m.isPro) top.addView(makeBadge(ctx, "PRO", "#5B21B6", "#EDE9FE", dp));
        if (m.isPlus()) top.addView(makeBadge(ctx, "PLUS", "#0369A1", "#E0F2FE", dp));

        if (!m.senderCode.isEmpty()) {
            TextView idTv = new TextView(ctx);
            idTv.setText("  #" + FriendLinks.numericId(m.senderCode));
            idTv.setTextColor(Color.parseColor("#6B7280"));
            idTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            idTv.setTypeface(Typeface.MONOSPACE);
            top.addView(idTv);
        }
        card.addView(top);

        if (m.replySender != null && !m.replySender.isEmpty()) {
            TextView rep = new TextView(ctx);
            rep.setText("↩ " + m.replySender + ": " + clip(m.replySnippet == null ? "" : m.replySnippet, 55));
            rep.setTextColor(Color.parseColor("#9CA3AF"));
            rep.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            rep.setPadding(0, Math.round(2 * dp), 0, Math.round(2 * dp));
            card.addView(rep);
        }

        TextView body = new TextView(ctx);
        String content = m.body;
        if (content.isEmpty() && m.mediaUrl != null) content = "[Media] " + m.mediaUrl;
        body.setText(content);
        body.setTextColor(Color.parseColor("#E5E7EB"));
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        body.setPadding(0, Math.round(2 * dp), 0, 0);
        card.addView(body);
        return card;
    }

    private static void showPlayerActions(Activity act, GlobalChatApi.Message m, Runnable onReply) {
        String numId = FriendLinks.numericId(m.senderCode);
        String[] items = new String[]{
                "Reply",
                numId.isEmpty() ? "Add Friend" : "Add Friend (ID " + numId + ")",
                numId.isEmpty() ? "Copy Name" : "Copy Friend ID (" + numId + ")",
        };
        new AlertDialog.Builder(act)
                .setTitle(m.senderName)
                .setItems(items, (d, which) -> {
                    if (which == 0) onReply.run();
                    else if (which == 1) {
                        if (m.senderCode.isEmpty()) { Toast.makeText(act, "Player ID unavailable", Toast.LENGTH_SHORT).show(); return; }
                        FriendsClient.get().addFriend(m.senderCode, err ->
                                Toast.makeText(act, err == null ? "Friend request sent to " + m.senderName + "!" : err, Toast.LENGTH_SHORT).show());
                    } else if (which == 2) {
                        String val = numId.isEmpty() ? m.senderName : numId;
                        ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("CS Friend ID", val));
                        Toast.makeText(act, "Copied: " + val, Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private static TextView makeBadge(Context ctx, String text, String bgHex, String fgHex, float dp) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(Color.parseColor(fgHex));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        tv.setTypeface(null, Typeface.BOLD);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(6 * dp);
        tv.setBackground(gd);
        tv.setPadding(Math.round(5 * dp), Math.round(1.5f * dp), Math.round(5 * dp), Math.round(1.5f * dp));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Math.round(6 * dp);
        tv.setLayoutParams(lp);
        return tv;
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        String t = s.replace('\n', ' ').trim();
        return t.length() <= max ? t : t.substring(0, max - 1) + "…";
    }
}
