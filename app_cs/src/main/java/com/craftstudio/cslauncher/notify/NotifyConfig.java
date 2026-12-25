package com.craftstudio.cslauncher.notify;

/**
 * Announcements and notifications gateway configuration. Real backend credentials live only in
 * Cloudflare Worker Secrets behind {@code api.craftstudios.site}.
 */
final class NotifyConfig {
    static final String BASE = com.craftstudio.cslauncher.net.CsBackend.NOTIFY_BASE;
    static final String CHANNEL_ID = "cs_announcements";
    static final String CHANNEL_LAN_ID = "cs_virtual_lan_players";
    /** Local events (downloads, crash Auto Fix, update notices) posted by {@link NotifyCenter}. */
    static final String CHANNEL_ACTIVITY_ID = "cs_activity";
    /** How often the background job looks for new notifications */
    static final long POLL_INTERVAL_MS = 3L * 60 * 60 * 1000;
    static final int JOB_ID = 7731;
    static final int NOTIFICATION_BASE_ID = 7000;

    private NotifyConfig() {}
}
