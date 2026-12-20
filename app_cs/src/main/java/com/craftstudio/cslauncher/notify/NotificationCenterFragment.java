package com.craftstudio.cslauncher.notify;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.craftstudio.cslauncher.LauncherActivity;
import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.Tools;
import com.craftstudio.cslauncher.fragments.UpdatesFragment;
import com.craftstudio.cslauncher.game.crash.GameCrashActivity;
import com.craftstudio.cslauncher.utils.CSAnimationEngine;

import java.util.List;

/**
 * The Notification Center: every entry the launcher recorded (announcements, friends, updates,
 * downloads, crash fixes) newest first, with unread dots, one-tap actions and a category dialog
 * that toggles which kinds ring the system shade. Opened from the bell on the home banner.
 */
public class NotificationCenterFragment extends Fragment {
    public static final String TAG = "NotificationCenterFragment";

    private EntryAdapter mAdapter;

    public NotificationCenterFragment() {
        super(R.layout.fragment_notify_center);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        ImageView markAll = view.findViewById(R.id.nc_mark_all);
        ImageView categories = view.findViewById(R.id.nc_categories);
        ImageView clear = view.findViewById(R.id.nc_clear);
        CSAnimationEngine.attachPressFeedback(markAll);
        CSAnimationEngine.attachPressFeedback(categories);
        CSAnimationEngine.attachPressFeedback(clear);

        markAll.setOnClickListener(v -> {
            NotifyCenter.markAllRead(requireContext());
            refresh();
        });
        categories.setOnClickListener(v -> showCategoryDialog());
        clear.setOnClickListener(v -> new AlertDialog.Builder(requireContext())
                .setTitle(R.string.notify_center_clear)
                .setMessage(R.string.notify_center_clear_msg)
                .setPositiveButton(R.string.notify_center_clear, (d, w) -> {
                    NotifyCenter.clear(requireContext());
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show());

        ListView list = view.findViewById(R.id.nc_list);
        mAdapter = new EntryAdapter();
        list.setAdapter(mAdapter);
        list.setOnItemClickListener((parent, itemView, position, id) -> {
            NotifyCenter.Entry e = mAdapter.getItem(position);
            if (e == null) return;
            NotifyCenter.markRead(requireContext(), e.id);
            open(e);
            refresh();
        });
        refresh();
    }

    @Override
    public void onResume() {
        super.onResume();
        refresh(); // entries may have arrived while away
    }

    private void refresh() {
        View root = getView();
        if (root == null || mAdapter == null) return;
        List<NotifyCenter.Entry> entries = NotifyCenter.entries(requireContext());
        mAdapter.submit(entries);
        TextView empty = root.findViewById(R.id.nc_empty);
        TextView title = root.findViewById(R.id.nc_title);
        empty.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
        int unread = 0;
        for (NotifyCenter.Entry e : entries) if (!e.read) unread++;
        title.setText(unread > 0
                ? getString(R.string.notify_center_title_fmt, unread)
                : getString(R.string.notify_center_title));
    }

    /** What a tap on an entry does (the system shade taps reuse the same targets). */
    private void open(NotifyCenter.Entry e) {
        try {
            if (!e.url.isEmpty()) {
                Tools.openURL(requireActivity(), e.url);
                return;
            }
            switch (e.action) {
                case "updates":
                    Tools.swapFragment(requireActivity(), UpdatesFragment.class, UpdatesFragment.TAG, null);
                    break;
                case "crash":
                    startActivity(new Intent(requireContext(), GameCrashActivity.class));
                    break;
                case "chat":
                    if (!e.arg.isEmpty()) {
                        Intent chat = new Intent(requireContext(), LauncherActivity.class)
                                .setAction(Intent.ACTION_MAIN)
                                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                .putExtra(com.craftstudio.cslauncher.friends.FriendsNotifier.EXTRA_CHAT, e.arg);
                        startActivity(chat);
                    }
                    break;
                default:
                    break; // history-only entry: marking it read is the whole interaction
            }
        } catch (Throwable t) {
            Tools.showError(requireContext(), t);
        }
    }

    private void showCategoryDialog() {
        final String[] cats = NotifyCenter.CATEGORIES;
        final String[] labels = new String[cats.length];
        final boolean[] on = new boolean[cats.length];
        for (int i = 0; i < cats.length; i++) {
            labels[i] = categoryLabel(cats[i]);
            on[i] = NotifyCenter.enabled(requireContext(), cats[i]);
        }
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.notify_center_categories)
                .setMultiChoiceItems(labels, on, (d, which, isChecked) ->
                        NotifyCenter.setEnabled(requireContext(), cats[which], isChecked))
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private String categoryLabel(String cat) {
        switch (cat) {
            case NotifyCenter.CAT_FRIENDS: return getString(R.string.notify_cat_friends);
            case NotifyCenter.CAT_UPDATES: return getString(R.string.notify_cat_updates);
            case NotifyCenter.CAT_DOWNLOADS: return getString(R.string.notify_cat_downloads);
            case NotifyCenter.CAT_CRASH: return getString(R.string.notify_cat_crash);
            default: return getString(R.string.notify_cat_announcements);
        }
    }

    private static int categoryIcon(String cat) {
        switch (cat) {
            case NotifyCenter.CAT_FRIENDS: return R.drawable.ic_friends_bell;
            case NotifyCenter.CAT_UPDATES: return R.drawable.ic_cs_update;
            case NotifyCenter.CAT_DOWNLOADS: return R.drawable.ic_download;
            case NotifyCenter.CAT_CRASH: return R.drawable.ic_incompatible_warning;
            default: return R.drawable.ic_st_bell;
        }
    }

    // ---------------------------------------------------------------- adapter

    private static class EntryAdapter extends BaseAdapter {
        private final List<NotifyCenter.Entry> mItems = new java.util.ArrayList<>();

        void submit(List<NotifyCenter.Entry> items) {
            mItems.clear();
            mItems.addAll(items);
            notifyDataSetChanged();
        }

        @Override public int getCount() { return mItems.size(); }
        @Override public NotifyCenter.Entry getItem(int position) { return mItems.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            NotifyCenter.Entry e = getItem(position);
            View v = convertView;
            if (v == null) {
                v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_notify_entry, parent, false);
            }
            ((ImageView) v.findViewById(R.id.ne_icon)).setImageResource(categoryIcon(e.cat));
            ((TextView) v.findViewById(R.id.ne_title)).setText(e.title);
            TextView body = v.findViewById(R.id.ne_body);
            body.setText(e.body);
            body.setVisibility(e.body.isEmpty() ? View.GONE : View.VISIBLE);
            ((TextView) v.findViewById(R.id.ne_time)).setText(
                    DateUtils.getRelativeTimeSpanString(e.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS));
            View dot = v.findViewById(R.id.ne_unread);
            dot.setVisibility(e.read ? View.INVISIBLE : View.VISIBLE);
            v.setAlpha(e.read ? 0.65f : 1f);
            return v;
        }
    }
}
