package com.craftstudio.cslauncher.game.renderer;

import static com.craftstudio.cslauncher.game.renderer.def.Renderers.AUTO_RENDERER;
import static com.craftstudio.cslauncher.game.renderer.def.Renderers.FREEDRENO_RENDERER;
import static com.craftstudio.cslauncher.game.renderer.def.Renderers.GL4ES_RENDERER;
import static com.craftstudio.cslauncher.game.renderer.def.Renderers.LEGACYZINK_RENDERER;
import static com.craftstudio.cslauncher.game.renderer.def.Renderers.LTW_RENDERER;
import static com.craftstudio.cslauncher.game.renderer.def.Renderers.MESA_RENDERER;
import static com.craftstudio.cslauncher.game.renderer.def.Renderers.MESA_RENDERER_EXT;
import static com.craftstudio.cslauncher.game.renderer.def.Renderers.MOBILEGLUES_RENDERER;
import static com.craftstudio.cslauncher.game.renderer.def.Renderers.CSGE_RENDERER;
import static com.craftstudio.cslauncher.game.renderer.def.Renderers.SFPEW_RENDERER;
import static com.craftstudio.cslauncher.game.renderer.def.Renderers.ZINK_RENDERER;

import android.content.Context;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;

import com.craftstudio.cslauncher.Architecture;
import com.craftstudio.cslauncher.Logger;
import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.Tools;
import com.craftstudio.cslauncher.utils.GpuUtils;
import com.craftstudio.cslauncher.utils.JREUtils;
import com.craftstudio.cslauncher.utils.jre.GameRunner;
import androidx.annotation.Nullable;
import java.io.File;
import com.craftstudio.cslauncher.game.renderer.impl.GLESRenderSpec;
import com.craftstudio.cslauncher.game.renderer.impl.MesaRenderSpec;
import com.craftstudio.cslauncher.game.renderer.impl.MobileGluesRenderSpec;
import com.craftstudio.cslauncher.game.renderer.impl.CsgeRenderSpec;
import com.craftstudio.cslauncher.prefs.LauncherPreferences;

import java.util.HashMap;
import java.util.Map;

import com.craftstudio.jreexec.JreExec;

/*
 How to add an extra renderer (guide 2026 mediafire works):

 1. Create RenderSpec for that renderer
 2. Add all requires locale strings and wire them up inside your freshly cooked RenderSpec
 3. Add the renderer tag onto the getKnownRenderer() mapping
 4. (Optional): Add the renderer tag into constant list in Renderers class
 5. Add the renderer tag onto the list of renderers to check for the compatibility (see RendererCache)
 6. ???
 7. PROFIT

*/

/**
 * Class for managing game renderers (OpenGL ES & Vulkan)
 */
public class GameRenderer {
    private final static String TAG = "Renderer";
    private final static String FALLBACK_RENDERER = GL4ES_RENDERER;
    private RenderSpec currentRenderer;
    private Map<String, String> environment = new HashMap<>();

    public GameRenderer(String currentRenderer) {
        this.currentRenderer = getKnownRenderer(currentRenderer);
        if(this.currentRenderer == null) this.currentRenderer = getKnownRenderer(GL4ES_RENDERER);
        if(this.currentRenderer == null) throw new IllegalStateException("Failed to create the current renderer!");
    }

    /**
     * Map renderer string to a known RenderSpec
     *
     * @param renderer renderer string
     * @return RenderSpec instance if found, null otherwise
     */
    public static RenderSpec getKnownRenderer(String renderer) {
        if (renderer == null) return null;
        switch (renderer) {
            case AUTO_RENDERER: return new AutoRenderSpec();
            // For compatibility
            case "opengles2_4":
            case "opengles2_5":
            case GL4ES_RENDERER: return new GLESRenderSpec.GL4ESRenderSpec();
            case LTW_RENDERER: return new GLESRenderSpec.LTWRenderSpec();
            case ZINK_RENDERER: return new MesaRenderSpec.ZinkRenderSpec();
            case FREEDRENO_RENDERER: return new MesaRenderSpec.FreedrenoRenderSpec();
            case MESA_RENDERER: return new MesaRenderSpec();
            case MESA_RENDERER_EXT: return new MesaRenderSpec.ExtMesaRenderSpec();
            case LEGACYZINK_RENDERER: return new MesaRenderSpec.LegacyZinkRenderSpec();
            case MOBILEGLUES_RENDERER: return new MobileGluesRenderSpec();
            case CSGE_RENDERER: return new CsgeRenderSpec();
            case SFPEW_RENDERER: return new GLESRenderSpec.SFPEWRenderSpec();
            default:
                Log.e(TAG, "Unknown renderer " + renderer);
                return null;
        }
    }

    /**
     * Set renderer library path
     *
     * @param mainPath       base library path
     * @param additionalPath additional library path to search libs at
     */
    public static void setRendererLibraryPath(String mainPath, String additionalPath) {
        if (additionalPath != null) mainPath = additionalPath + ":" + mainPath;
        JreExec.setNativeLibraryDir(mainPath);
    }



    /**
     * Setup current selected renderer environment. Call before using {@link GameRenderer#maybeSetupRenderer()}
     *
     * @param context application context
     * @throws ErrnoException if underlying Os#setenv call threw an exception
     */
    public void setupEnvironment(Context context) throws ErrnoException {
        if(environment == null) {
            Log.w(TAG, "Tried to call setupEnvironment in already initialized environment");
            return;
        }
        currentRenderer.setupEnvironment(context, environment);
        com.craftstudio.cslauncher.utils.PerformanceTuner.applyRendererEnv(context, currentRenderer, environment);
        for(Map.Entry<String, String> e : environment.entrySet()) {
            Logger.appendToLog("Added renderer env: " + e.getKey() + '=' + e.getValue());
            Os.setenv(e.getKey(), e.getValue(), true);
        }
        environment.clear();
        environment = null;
    }

    /**
     * Get current selected renderer in this GameRenderer instance
     *
     * @return renderer
     */
    public RenderSpec getCurrentRenderer() {
        return currentRenderer;
    }

    /**
     * Set current selected renderer. Call this before {@link GameRenderer#setupEnvironment} or bad things may happen
     *
     * @param spec renderer
     */
    public void setCurrentRenderer(RenderSpec spec) {
        Log.i(TAG, "Replacing default renderer with the new: " + spec.name());
        currentRenderer = spec;
    }

    /**
     * Set current selected renderer. Call this before {@link GameRenderer#setupEnvironment} or bad things may happen
     *
     * @param renderer renderer string
     * @throws IllegalArgumentException if incorrect renderer string is given
     */
    public void setCurrentRenderer(String renderer) throws IllegalArgumentException {
        RenderSpec spec = getKnownRenderer(renderer);
        if(spec == null) throw new IllegalArgumentException("Invalid renderer string" + renderer + "!");
        this.setCurrentRenderer(spec);
    }

    /**
     * Set up the current renderer or fallback to {@link GameRenderer#FALLBACK_RENDERER} if failed
     *
     * @return whether the renderer setup was successful
     */
    public boolean maybeSetupRenderer() {
        setRendererLibraryPath(Tools.NATIVE_LIB_DIR, currentRenderer.librarySearchPath());
        if (!currentRenderer.setupRenderer()) {
            Log.e(TAG, "Failed to setup renderer " + currentRenderer.name() + ", falling back to " + FALLBACK_RENDERER);
            // Hopefully (yes, it's going to be fun if it returns null for the fallback renderer. Shouldn't happen though)
            return getKnownRenderer(FALLBACK_RENDERER).setupRenderer();
        }
        return true;
    }

    /**
     * Pseudo-spec displayed as "Auto" in the renderer picker. Resolved to a real renderer
     * at launch time via {@link #resolveAutoRenderer(Context, String, File)}.
     */
    public static class AutoRenderSpec implements RenderSpec {
        @Override public boolean compatibleDevice(Context context) { return true; }
        @Override public String name() { return "Auto"; }
        @Override public int displayName() { return R.string.mcl_setting_renderer_auto; }
        @Override public String tag() { return AUTO_RENDERER; }
        @Override public String library() { return ""; }
        @Override public void setupEnvironment(Context context, Map<String, String> envMap) {}
        @Override public boolean setupRenderer() { return false; }
    }

    /**
     * Picks the best crash-free renderer for the given Minecraft version and device hardware.
     * On MC 1.21.11 / 26.x, prioritizes Zink (Vulkan 4.6 Core) -> MobileGlues -> CSGE -> Freedreno
     * before OpenLTW to avoid known LTW OpenGL context/shader crashes.
     */
    public static String resolveAutoRenderer(Context ctx, @Nullable String versionId, @Nullable File gamedir) {
        boolean is32Bit = Architecture.is32BitsDevice();
        boolean hasVulkan = GpuUtils.checkVulkanSupport(ctx.getPackageManager());
        boolean isAdreno = GpuUtils.getGlInfo().isAdreno();
        int totalRamMb = Tools.getTotalDeviceMemory(ctx);
        boolean hasMesa = android.os.Build.VERSION.SDK_INT >= 29 && hasLib("libEGL_mesa.so");
        boolean hasMg = hasLib("libmobileglues.so");
        boolean hasCsge = hasLib("libcsge.so");
        boolean hasLtw = JREUtils.getDetectedVersion() >= 3 && hasLib("libltw.so");
        boolean hasSodium = gamedir != null && GameRunner.hasSodium(gamedir);
        boolean hasAngelica = gamedir != null && GameRunner.hasAngelica(gamedir);

        int[] ver = parseMcVersion(versionId);
        int maj = ver[0], min = ver[1], pat = ver[2];
        // On MC 26.x / 1.21.11+, check hasSodium safely via public GameRunner.hasSodium
        boolean isUltraModern = maj >= 26 || (maj == 1 && (min > 21 || (min == 21 && pat >= 11)));
        boolean is1215Plus = isUltraModern || (maj == 1 && (min > 21 || (min == 21 && pat >= 5)));
        boolean is117Plus = is1215Plus || (maj == 1 && min >= 17);

        String picked;
        if (isUltraModern) {
            if (!is32Bit && hasVulkan && hasMesa && (isAdreno || totalRamMb >= 5120)) picked = ZINK_RENDERER;
            else if (hasMg && JREUtils.getDetectedVersion() >= 3) picked = MOBILEGLUES_RENDERER;
            else if (hasCsge && JREUtils.getDetectedVersion() >= 3) picked = CSGE_RENDERER;
            else if (!is32Bit && isAdreno && hasMesa) picked = FREEDRENO_RENDERER;
            else if (hasLtw) picked = LTW_RENDERER;
            else picked = GL4ES_RENDERER;
        } else if (is117Plus) {
            if (is32Bit) {
                if (hasMg) picked = MOBILEGLUES_RENDERER;
                else if (hasCsge) picked = CSGE_RENDERER;
                else if (hasLtw) picked = LTW_RENDERER;
                else picked = GL4ES_RENDERER;
            } else if (hasSodium || is1215Plus) {
                if (hasMg) picked = MOBILEGLUES_RENDERER;
                else if (hasCsge) picked = CSGE_RENDERER;
                else if (hasVulkan && hasMesa && isAdreno) picked = ZINK_RENDERER;
                else if (hasLtw) picked = LTW_RENDERER;
                else picked = GL4ES_RENDERER;
            } else {
                if (hasMg) picked = MOBILEGLUES_RENDERER;
                else if (hasLtw) picked = LTW_RENDERER;
                else if (hasCsge) picked = CSGE_RENDERER;
                else if (hasVulkan && hasMesa && isAdreno) picked = ZINK_RENDERER;
                else picked = GL4ES_RENDERER;
            }
        } else {
            // MC <= 1.16.5 (compat GL 2.1/3.0 context)
            if (hasAngelica && hasLtw) picked = LTW_RENDERER;
            else if (hasAngelica && hasMg) picked = MOBILEGLUES_RENDERER;
            else picked = GL4ES_RENDERER;
        }

        // Verify the picked renderer reports compatibleDevice, else fall back cleanly
        RenderSpec spec = getKnownRenderer(picked);
        if (spec == null || !spec.compatibleDevice(ctx)) {
            picked = hasMg ? MOBILEGLUES_RENDERER : (hasLtw ? LTW_RENDERER : GL4ES_RENDERER);
        }
        String summary = "[AutoRenderer] MC=" + (versionId == null ? "?" : versionId)
                + " | arch=" + (is32Bit ? "arm32" : "arm64")
                + " | adreno=" + isAdreno + " | vulkan=" + hasVulkan
                + " | ram=" + totalRamMb + "MB -> " + picked;
        Log.i(TAG, summary);
        try {
            Logger.appendToLog(summary);
        } catch (Throwable ignored) {}
        return picked;
    }

    /** True for Minecraft 1.21.11+ or 26.x+ where OpenLTW frequently fails OpenGL context/shaders. */
    public static boolean isUltraModernMc(@Nullable String versionId) {
        int[] ver = parseMcVersion(versionId);
        return ver[0] >= 26 || (ver[0] == 1 && (ver[1] > 21 || (ver[1] == 21 && ver[2] >= 11)));
    }

    private static boolean hasLib(String name) {
        return Tools.NATIVE_LIB_DIR != null && new File(Tools.NATIVE_LIB_DIR, name).exists();
    }

    /** Extracts [major, minor, patch] from version IDs like "fabric-loader-0.20.1-26.1.2" or "1.21.11". */
    private static int[] parseMcVersion(@Nullable String id) {
        if (id == null || id.isEmpty()) return new int[]{1, 20, 0};
        java.util.regex.Matcher m26 = java.util.regex.Pattern.compile("(^|[^0-9])(2[6-9]|[3-9][0-9])\\.(\\d+)(?:\\.(\\d+))?").matcher(id);
        if (m26.find()) {
            return new int[]{safeInt(m26.group(2)), safeInt(m26.group(3)), safeInt(m26.group(4))};
        }
        java.util.regex.Matcher m1 = java.util.regex.Pattern.compile("(^|[^0-9])1\\.(\\d+)(?:\\.(\\d+))?").matcher(id);
        if (m1.find()) {
            return new int[]{1, safeInt(m1.group(2)), safeInt(m1.group(3))};
        }
        return new int[]{1, 20, 0};
    }

    private static int safeInt(@Nullable String s) {
        if (s == null || s.isEmpty()) return 0;
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return 0; }
    }

    /**
     * Enable custom Vulkan driver (Turnip) usage
     */
    public void overrideVulkanDriver() {
        // In most cases we load Turnip so use Turnip environment variables
        if(LauncherPreferences.PREF_FREEDRENO_SYSMEM) environment.put("TU_DEBUG", "sysmem");
        if(LauncherPreferences.PREF_UBWC_WORKAROUND) environment.put("FD_DEV_FEATURES", "enable_tp_ubwc_flag_hint=1");
        JreExec.setUseTurnip(true);
    }
}
