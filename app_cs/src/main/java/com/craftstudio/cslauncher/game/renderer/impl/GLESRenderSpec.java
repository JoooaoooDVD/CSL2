package com.craftstudio.cslauncher.game.renderer.impl;

import android.content.Context;
import android.util.Log;

import com.craftstudio.cslauncher.Tools;
import com.craftstudio.cslauncher.extra.ExtraConstants;
import com.craftstudio.cslauncher.extra.ExtraCore;
import com.craftstudio.cslauncher.instances.Instance;
import com.craftstudio.cslauncher.instances.Instances;
import com.craftstudio.cslauncher.game.renderer.GameRenderer;
import com.craftstudio.cslauncher.game.renderer.RenderSpec;
import com.craftstudio.cslauncher.game.renderer.def.Renderers;
import com.craftstudio.cslauncher.game.renderer.extra.GLESProvider;
import com.craftstudio.cslauncher.prefs.LauncherPreferences;
import com.craftstudio.cslauncher.utils.JREUtils;
import com.craftstudio.cslauncher.utils.jre.GameRunner;

import java.io.File;
import java.io.IOException;
import java.util.Map;

import com.craftstudio.cslauncher.R;
import com.craftstudio.jreexec.JreExec;

/**
 * Base GLES RenderSpec. Represents a desktop OpenGL wrapper running on-top of {@link GLESProvider}
 */
public abstract class GLESRenderSpec implements RenderSpec {
    private boolean nsBypass = false;
    protected abstract int glesVersion();
    public void setupEnvironment(Context context, Map<String, String> envMap) {
        GLESProvider provider = GLESProvider.getGlesProvider(context, LauncherPreferences.PREF_USE_ANGLE, LauncherPreferences.PREF_USE_SYSTEM_ANGLE);
        Log.i("GLESRenderSpec", "Using GLESProvider: " + provider.type());
        provider.setEnvironment(envMap);
        this.nsBypass = provider.requiresNamespace();
        if (LauncherPreferences.PREF_DUMP_SHADERS)
            envMap.put("LIBGL_VGPU_DUMP", "1");
        envMap.put("force_glsl_extensions_warn", "true");
        envMap.put("allow_higher_compat_version", "true");
        envMap.put("allow_glsl_extension_directive_midshader", "true");
        // Prevent OptiFine (and other error-reporting stuff in Minecraft) from balooning the log
        envMap.put("LIBGL_NOERROR", "1");
    }
    public boolean setupRenderer() {
        return JreExec.prepareEgl(library(), nsBypass, true, glesVersion());
    }

    public static class LTWRenderSpec extends GLESRenderSpec {
        public boolean compatibleDevice(Context context) {
            return JREUtils.getDetectedVersion() >= 3 && new File(Tools.NATIVE_LIB_DIR, this.library()).exists();
        }
        public String name() {
            return "OpenLTW";
        }
        public int displayName() {
            return R.string.mcl_setting_renderer_ltw;
        }
        public String tag() {
            return Renderers.LTW_RENDERER;
        }
        public String library() {
            return "libltw.so";
        }
        public void setupEnvironment(Context context, Map<String, String> envMap) {
            super.setupEnvironment(context, envMap);
            // Help OpenLTW stay stable on modern MC (1.21.5+ / 1.21.11 / 26.x)
            envMap.put("LIBGL_ES", "3");
            envMap.put("LTW_GL_ERROR_SUPPRESS", "1");
            envMap.put("allow_higher_compat_version", "true");
            envMap.put("force_glsl_extensions_warn", "true");
            envMap.put("allow_glsl_extension_directive_midshader", "true");
            envMap.put("LIBGL_NOERROR", "1");
        }
        protected int glesVersion() {
            return 3;
        }
    }

    public static class GL4ESRenderSpec extends GLESRenderSpec {
        public boolean compatibleDevice(Context context) {
            return true;
        }
        public String name() {
            return "GL4ES";
        }
        public int displayName() {
            return R.string.mcl_setting_renderer_gles2_4;
        }
        public String tag() {
            return Renderers.GL4ES_RENDERER;
        }
        public String library() {
            return "libgl4es_114.so";
        }
        protected int glesVersion() {
            return 2;
        }
    }

    /**
     * SFPEW (Simple FPE Wrapper). Emulates the fixed function pipeline on top of the GLES backend
     * selected through SFPEW_EGL. Like upstream PojavLauncher, the backend is MobileGlues.
     */
    public static class SFPEWRenderSpec extends GLESRenderSpec {
        /** Backend library SFPEW wraps */
        public static final String BACKEND_LIBRARY = "libmobileglues.so";

        public boolean compatibleDevice(Context context) {
            return JREUtils.getDetectedVersion() >= 3
                    && new File(Tools.NATIVE_LIB_DIR, this.library()).exists()
                    && new File(Tools.NATIVE_LIB_DIR, BACKEND_LIBRARY).exists();
        }
        public String name() {
            return "SFPEW";
        }
        public int displayName() {
            return R.string.mcl_setting_renderer_sfpew;
        }
        public void setupEnvironment(Context context, Map<String, String> envMap) {
            // Same MG-ES config as the standalone MobileGlues renderer, since MG is the backend here
            try {
                LauncherPreferences.writeMGRendererSettings();
            } catch (IOException e) {
                Log.e("SFPEWRenderSpec", "Failed to write MG-ES renderer settings", e);
            }
            envMap.put("MG_DIR_PATH", Tools.DIR_DATA + "/MobileGlues");

            Instance instance = Instances.loadSelectedInstance();
            boolean hasAngelica = instance != null && GameRunner.hasAngelica(instance.getGameDirectory());
            // If Angelica is present, don't set SFPEW_EGL (Angelica provides its own FPE)
            if (!hasAngelica) {
                envMap.put("SFPEW_EGL", BACKEND_LIBRARY);
            }
        }
        public String tag() {
            return Renderers.SFPEW_RENDERER;
        }
        public String library() {
            return "libSimpleFPEWrapper.so";
        }
        protected int glesVersion() {
            return 3;
        }
    }
}
