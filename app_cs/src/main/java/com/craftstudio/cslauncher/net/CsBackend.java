package com.craftstudio.cslauncher.net;

/**
 * Single public gateway URL for CS Launcher services.
 *
 * <p>All real API keys, upstream database URLs, Supabase anon keys, and Firebase RTDB paths live
 * exclusively inside encrypted Cloudflare Worker Secrets behind {@code api.craftstudios.site}.
 * Zero secrets are shipped inside the APK.
 */
public final class CsBackend {
    public static final String HOST = "api.craftstudios.site";
    public static final String BASE = "https://" + HOST;

    public static final String FRIENDS_RPC = BASE + "/v1/friends/rpc/";
    public static final String SKINS_BASE = BASE + "/v1/skins/";
    public static final String ICONS_BASE = BASE + "/v1/icons/";
    public static final String CHAT_MEDIA_BASE = BASE + "/v1/chat-media/";
    public static final String CHAT_URL = BASE + "/v1/chat";
    public static final String NOTIFY_BASE = BASE + "/v1/notify/";
    public static final String CURSEFORGE_API = BASE + "/v1/curseforge";
    public static final String CONTROLS_API = BASE + "/v1/controls";
    public static final String CALLS_BASE = BASE + "/v1/calls";
    public static final String CONFIG_URL = BASE + "/v1/config";
    public static final String DIR_URL = BASE + "/v1/dir";

    /** Harmless non-secret sentinel meaning "route CurseForge through the Cloudflare Worker gateway". */
    public static final String CURSEFORGE_GATEWAY_KEY = "__CS_GATEWAY__";

    public static boolean isGatewayKey(String apiKey) {
        return apiKey == null || apiKey.trim().isEmpty() || CURSEFORGE_GATEWAY_KEY.equals(apiKey.trim());
    }

    /** Uses the Cloudflare gateway by default; only hits CurseForge directly if a user set a custom override key. */
    public static String curseforgeBase(String apiKey) {
        return isGatewayKey(apiKey) ? CURSEFORGE_API : "https://api.curseforge.com/v1";
    }

    private CsBackend() {}
}
