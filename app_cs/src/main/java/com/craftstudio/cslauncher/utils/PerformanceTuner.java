package com.craftstudio.cslauncher.utils;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Process;
import android.util.Log;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.craftstudio.cslauncher.Architecture;
import com.craftstudio.cslauncher.Logger;
import com.craftstudio.cslauncher.Tools;
import com.craftstudio.cslauncher.game.renderer.RenderSpec;
import com.craftstudio.cslauncher.game.renderer.impl.MesaRenderSpec;
import com.craftstudio.cslauncher.prefs.LauncherPreferences;

import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Safe, zero-regression performance tuning for CS Launcher Plus.
 *
 * <p>Profiles:
 * <ul>
 *   <li>{@code balanced} (default): tuned G1GC, persistent shader cache, {@code MESA_NO_ERROR=1},
 *       silent driver logging, no thermal throttling override, high refresh rate.</li>
 *   <li>{@code performance}: tighter GC pause target, {@code vblank_mode=0}, lazy Zink descriptors,
 *       big-core pinning on big.LITTLE SoCs, urgent display thread priority.</li>
 *   <li>{@code battery}: enables Android sustained performance mode, caps display at 60 Hz,
 *       gentler GC/thread priority while keeping safe shader caching.</li>
 *   <li>{@code off}: stock launcher behavior (no extra JVM/GPU performance flags).</li>
 * </ul>
 */
public final class PerformanceTuner {
    private static final String TAG = "PerfTuner";

    public static final String PROFILE_BALANCED = "balanced";
    public static final String PROFILE_PERFORMANCE = "performance";
    public static final String PROFILE_BATTERY = "battery";
    public static final String PROFILE_OFF = "off";

    public static final String PREF_PROFILE = "perfProfile";
    public static final String PREF_HIGH_REFRESH = "perfHighRefreshRate";
    public static final String PREF_NO_GL_ERROR = "perfMesaNoError";
    public static final String PREF_MESA_GLTHREAD = "perfMesaGlThread";
    public static final String PREF_SHADER_CACHE = "perfShaderCache";
    public static final String PREF_AUTO_OPTIMIZE_MC = "perfAutoOptimizeOptions";

    private PerformanceTuner() {}

    @NonNull
    public static String activeProfile() {
        String p = LauncherPreferences.PREF_PERF_PROFILE;
        if (PROFILE_PERFORMANCE.equals(p) || PROFILE_BATTERY.equals(p) || PROFILE_OFF.equals(p)) {
            return p;
        }
        return PROFILE_BALANCED;
    }

    public static boolean isEnabled() {
        return !PROFILE_OFF.equals(activeProfile());
    }

    public static boolean isFpsBoost() {
        return PROFILE_PERFORMANCE.equals(activeProfile());
    }

    public static boolean isBattery() {
        return PROFILE_BATTERY.equals(activeProfile());
    }

    /** Android Sustained Performance mode throttles clocks to reduce heat; only use when opted in or Battery mode. */
    public static boolean shouldUseSustainedPerformance() {
        if (LauncherPreferences.PREF_SUSTAINED_PERFORMANCE) return true;
        return isBattery();
    }

    /** Pin render thread to fastest CPU core if explicitly enabled or in FPS Boost on big.LITTLE devices. */
    public static boolean shouldPinBigCore() {
        if (LauncherPreferences.PREF_BIG_CORE_AFFINITY) return true;
        return isFpsBoost() && Runtime.getRuntime().availableProcessors() > 4;
    }

    /**
     * Initial heap (-Xms). Full pre-commit reduces resize pauses on roomy 64-bit devices in FPS Boost;
     * otherwise start at half heap to cut cold-launch time and avoid Android LMK kills.
     */
    public static int computeInitialHeapMb(int maxHeapMb, boolean is32Bit) {
        if (maxHeapMb <= 0) return maxHeapMb;
        if (isFpsBoost() && !is32Bit && maxHeapMb >= 2048) {
            return maxHeapMb;
        }
        return Math.min(maxHeapMb, Math.max(256, maxHeapMb / 2));
    }

    /**
     * Appends safe, mobile-tuned JVM garbage collector flags unless the user already chose a GC
     * or selected the Stock ({@code off}) profile. Never adds {@code AlwaysPreTouch} or large pages.
     */
    public static void appendJvmArgs(@NonNull List<String> runtimeArgs,
                                     @NonNull List<String> userArgs,
                                     int javaVersion,
                                     int maxHeapMb,
                                     boolean is32Bit) {
        if (!isEnabled()) return;

        boolean userPickedGc = false;
        for (String arg : userArgs) {
            if (arg == null) continue;
            if (arg.startsWith("-XX:+Use") && arg.endsWith("GC")) {
                userPickedGc = true;
                break;
            }
        }

        addIfMissing(runtimeArgs, userArgs, "-XX:+PerfDisableSharedMem");
        addIfMissing(runtimeArgs, userArgs, "-XX:+DisableExplicitGC");

        if (userPickedGc) {
            Logger.appendToLog("[PerfTuner] Skipped GC preset because user specified a custom GC");
            return;
        }

        String profile = activeProfile();
        if (javaVersion >= 17) {
            int pauseMs = isFpsBoost() ? 30 : (isBattery() ? 55 : 40);
            int regionMb = (maxHeapMb >= 4096) ? 16 : (maxHeapMb >= 1536 ? 8 : 4);
            addIfMissing(runtimeArgs, userArgs, "-XX:+UseG1GC");
            addIfMissing(runtimeArgs, userArgs, "-XX:+ParallelRefProcEnabled");
            addIfMissing(runtimeArgs, userArgs, "-XX:MaxGCPauseMillis=" + pauseMs);
            addIfMissing(runtimeArgs, userArgs, "-XX:+UnlockExperimentalVMOptions");
            addIfMissing(runtimeArgs, userArgs, "-XX:G1NewSizePercent=20");
            addIfMissing(runtimeArgs, userArgs, "-XX:G1ReservePercent=20");
            addIfMissing(runtimeArgs, userArgs, "-XX:InitiatingHeapOccupancyPercent=15");
            addIfMissing(runtimeArgs, userArgs, "-XX:G1MixedGCCountTarget=4");
            addIfMissing(runtimeArgs, userArgs, "-XX:G1MixedGCLiveThresholdPercent=90");
            addIfMissing(runtimeArgs, userArgs, "-XX:G1RSetUpdatingPauseTimePercent=5");
            addIfMissing(runtimeArgs, userArgs, "-XX:SurvivorRatio=32");
            addIfMissing(runtimeArgs, userArgs, "-XX:MaxTenuringThreshold=1");
            addIfMissing(runtimeArgs, userArgs, "-XX:G1HeapRegionSize=" + regionMb + "M");
            Logger.appendToLog("[PerfTuner] Applied Java " + javaVersion + " G1GC (" + profile
                    + ", pause=" + pauseMs + "ms, region=" + regionMb + "M)");
        } else if (!is32Bit && maxHeapMb >= 1024) {
            addIfMissing(runtimeArgs, userArgs, "-XX:+UseG1GC");
            addIfMissing(runtimeArgs, userArgs, "-XX:+ParallelRefProcEnabled");
            addIfMissing(runtimeArgs, userArgs, "-XX:MaxGCPauseMillis=" + (isFpsBoost() ? 40 : 55));
            Logger.appendToLog("[PerfTuner] Applied Java " + javaVersion + " G1GC (" + profile + ")");
        } else {
            Logger.appendToLog("[PerfTuner] Applied safe Java " + javaVersion + " flags (" + profile
                    + ", 32bit=" + is32Bit + ")");
        }
    }

    private static void addIfMissing(List<String> target, List<String> userArgs, String flag) {
        String key = flag.contains("=") ? flag.substring(0, flag.indexOf('=') + 1) : flag;
        for (String u : userArgs) {
            if (u != null && u.startsWith(key)) return;
        }
        for (String t : target) {
            if (t != null && t.startsWith(key)) return;
        }
        target.add(flag);
    }

    /** Applies safe shader cache, error-skip, and driver logging env vars for the active renderer. */
    public static void applyRendererEnv(@NonNull Context context,
                                        @Nullable RenderSpec renderer,
                                        @NonNull Map<String, String> env) {
        if (!isEnabled()) return;

        boolean isMesa = renderer instanceof MesaRenderSpec;
        boolean isZink = renderer instanceof MesaRenderSpec.ZinkRenderSpec
                || renderer instanceof MesaRenderSpec.LegacyZinkRenderSpec;

        if (LauncherPreferences.PREF_SHADER_CACHE) {
            File shaderCacheDir = new File(Tools.DIR_CACHE, "mesa_shader_cache");
            //noinspection ResultOfMethodCallIgnored
            shaderCacheDir.mkdirs();
            String cachePath = shaderCacheDir.getAbsolutePath();
            env.put("MESA_SHADER_CACHE_DIR", cachePath);
            env.put("MESA_GLSL_CACHE_DIR", cachePath);
            env.put("MESA_SHADER_CACHE_MAX_SIZE", "512M");
            env.put("MESA_GLSL_CACHE_MAX_SIZE", "512M");
            env.put("MESA_SHADER_CACHE_DISABLE", "false");
        }

        if (isMesa) {
            if (LauncherPreferences.PREF_NO_GL_ERROR) {
                env.put("MESA_NO_ERROR", "1");
            }
            env.put("MESA_DEBUG", "silent");
            if (!LauncherPreferences.PREF_FORCE_VSYNC) {
                env.put("vblank_mode", "0");
            }
            if (LauncherPreferences.PREF_MESA_GLTHREAD) {
                env.put("mesa_glthread", "true");
            }
            if (isZink && isFpsBoost()) {
                env.put("ZINK_DESCRIPTORS", "lazy");
            }
        }

        Logger.appendToLog("[PerfTuner] Renderer env applied (profile=" + activeProfile()
                + ", shaderCache=" + LauncherPreferences.PREF_SHADER_CACHE
                + ", noError=" + LauncherPreferences.PREF_NO_GL_ERROR
                + ", glthread=" + LauncherPreferences.PREF_MESA_GLTHREAD
                + ", renderer=" + (renderer != null ? renderer.name() : "null") + ")");
    }

    /** Boosts the game launcher/JVM entry thread priority on Android unless Battery profile is active. */
    public static void boostRenderThreadPriority() {
        if (!isEnabled() || isBattery()) return;
        try {
            int priority = isFpsBoost()
                    ? Process.THREAD_PRIORITY_URGENT_DISPLAY
                    : Process.THREAD_PRIORITY_DISPLAY;
            Process.setThreadPriority(priority);
            Logger.appendToLog("[PerfTuner] Game thread priority set to " + priority);
        } catch (Throwable t) {
            Log.w(TAG, "Could not set thread priority: " + t.getMessage());
        }
    }

    /** Unlocks peak refresh rate (90/120/144 Hz) or caps at 60 Hz in Battery mode. */
    public static void applyDisplayFrameRate(@NonNull Activity activity) {
        Window window = activity.getWindow();
        if (window == null) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;

        try {
            Display display = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                    ? activity.getDisplay()
                    : activity.getWindowManager().getDefaultDisplay();
            if (display == null) return;

            Display.Mode current = display.getMode();
            if (current == null) return;

            boolean wantHigh = LauncherPreferences.PREF_HIGH_REFRESH && !isBattery() && isEnabled();
            Display.Mode target = current;
            if (wantHigh) {
                for (Display.Mode mode : display.getSupportedModes()) {
                    if (mode.getPhysicalWidth() == current.getPhysicalWidth()
                            && mode.getPhysicalHeight() == current.getPhysicalHeight()
                            && mode.getRefreshRate() > target.getRefreshRate()) {
                        target = mode;
                    }
                }
            } else if (isBattery()) {
                for (Display.Mode mode : display.getSupportedModes()) {
                    if (mode.getPhysicalWidth() == current.getPhysicalWidth()
                            && mode.getPhysicalHeight() == current.getPhysicalHeight()
                            && mode.getRefreshRate() >= 59f && mode.getRefreshRate() <= 61f) {
                        target = mode;
                        break;
                    }
                }
            }

            WindowManager.LayoutParams lp = window.getAttributes();
            if (lp.preferredDisplayModeId != target.getModeId()) {
                lp.preferredDisplayModeId = target.getModeId();
                window.setAttributes(lp);
                Log.i(TAG, String.format(Locale.US, "Display mode set to %.0f Hz", target.getRefreshRate()));
            }
        } catch (Throwable t) {
            Log.w(TAG, "Display refresh rate tuning skipped: " + t.getMessage());
        }
    }

    /**
     * Opt-in gentle optimization of Minecraft's {@code options.txt} before launch.
     * Only touches expensive non-gameplay settings when the user enables {@link #PREF_AUTO_OPTIMIZE_MC}.
     */
    public static void applyGameOptionsIfEnabled(@NonNull File gameDir) {
        if (!LauncherPreferences.PREF_AUTO_OPTIMIZE_MC || !isEnabled() || isBattery()) return;
        try {
            MCOptionUtils.load(gameDir.getAbsolutePath());
            MCOptionUtils.set("enableVsync", "false");
            MCOptionUtils.set("maxFps", "260");
            MCOptionUtils.set("entityShadows", "false");
            MCOptionUtils.set("particles", "1"); // Decreased
            MCOptionUtils.set("biomeBlendRadius", "1");
            if (isFpsBoost()) {
                MCOptionUtils.set("mipmapLevels", "2");
                MCOptionUtils.set("fancyGraphics", "false");
                MCOptionUtils.set("renderClouds", "\"fast\"");
            }
            MCOptionUtils.save();
            Logger.appendToLog("[PerfTuner] Applied opt-in options.txt tweaks (" + activeProfile() + ")");
        } catch (Throwable t) {
            Log.w(TAG, "Could not apply options.txt optimizations: " + t.getMessage());
        }
    }

    /** Writes device-tuned recommended performance settings and returns a short human-readable summary. */
    @NonNull
    public static String applyRecommended(@NonNull Context ctx) {
        boolean powerful = LauncherPreferences.isDevicePowerful(ctx);
        int ram = LauncherPreferences.findBestRAMAllocation(ctx);
        int res = LauncherPreferences.findBestResolution(ctx, powerful);
        String profile = powerful ? PROFILE_PERFORMANCE : PROFILE_BALANCED;
        boolean bigCore = !Architecture.is32BitsDevice() && Runtime.getRuntime().availableProcessors() > 4;

        SharedPreferences.Editor ed = LauncherPreferences.DEFAULT_PREF.edit();
        ed.putString(PREF_PROFILE, profile);
        ed.putBoolean(PREF_HIGH_REFRESH, true);
        ed.putBoolean(PREF_NO_GL_ERROR, true);
        ed.putBoolean(PREF_SHADER_CACHE, true);
        ed.putBoolean(PREF_MESA_GLTHREAD, false);
        ed.putBoolean("sustainedPerformance", false);
        ed.putBoolean("force_vsync", false);
        ed.putBoolean("alternate_surface", Build.VERSION.SDK_INT >= Build.VERSION_CODES.N);
        ed.putBoolean("bigCoreAffinity", bigCore);
        ed.putInt("allocation", ram);
        ed.putInt("resolutionRatio", res);
        ed.putString("renderer", "auto");
        ed.apply();

        LauncherPreferences.loadPreferences(ctx);
        return String.format(Locale.US, "Profile: %s • RAM: %d MB • Res: %d%% • Auto Renderer",
                PROFILE_PERFORMANCE.equals(profile) ? "FPS Boost" : "Balanced", ram, res);
    }
}
