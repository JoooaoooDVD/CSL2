package com.craftstudio.cslauncher.game.renderer.def;

public final class Renderers {
    /** Automatically selects the best crash-free renderer for the Minecraft version and device GPU. */
    public static final String AUTO_RENDERER = "auto";
    public static final String LTW_RENDERER = "opengles3_ltw";
    public static final String GL4ES_RENDERER = "opengles2";
    public static final String ZINK_RENDERER = "vulkan_zink";
    public static final String FREEDRENO_RENDERER = "freedreno_kgsl";
    public static final String MESA_RENDERER = "mesa_desktop";
    public static final String MESA_RENDERER_EXT = "mesa_desktop_ext";
    public static final String LEGACYZINK_RENDERER = "vulkan_legacyzink";
    public static final String MOBILEGLUES_RENDERER = "opengles_mobileglues";
    public static final String SFPEW_RENDERER = "opengles_sfpew";
    /** Craft Studio Graphics Engine: the CS build of MobileGlues, shipped as libcsge.so next to it. */
    public static final String CSGE_RENDERER = "opengles_csge";
}
