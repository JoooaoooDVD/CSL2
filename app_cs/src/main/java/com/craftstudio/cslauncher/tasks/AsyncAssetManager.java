package com.craftstudio.cslauncher.tasks;


import static com.craftstudio.cslauncher.Architecture.archAsString;
import static com.craftstudio.cslauncher.CSLauncherApplication.sExecutorService;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import com.kdt.mcgui.ProgressLayout;

import com.craftstudio.cslauncher.Tools;
import com.craftstudio.cslauncher.multirt.MultiRTUtils;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public class AsyncAssetManager {

    private AsyncAssetManager(){}

    /**
     * Attempt to install the java 8 runtime, if necessary
     * @param am App context
     */
    public static void unpackRuntime(AssetManager am) {
        /* Check if JRE is included */
        String rt_version = null;
        String current_rt_version = MultiRTUtils.readInternalRuntimeVersion("Internal");
        try {
            rt_version = Tools.read(am.open("components/jre/version"));
        } catch (IOException e) {
            Log.e("JREAuto", "JRE was not included on this APK.", e);
        }
        String exactJREName = MultiRTUtils.getExactJreName(8);
        if(current_rt_version == null && exactJREName != null && !exactJREName.equals("Internal")/*this clause is for when the internal runtime is goofed*/) return;
        if(rt_version == null) return;
        if(rt_version.equals(current_rt_version)) return;

        // Install the runtime in an async manner, hope for the best
        String finalRt_version = rt_version;
        sExecutorService.execute(() -> {

            try {
                MultiRTUtils.installRuntimeNamedBinpack(
                        am.open("components/jre/universal.tar.xz"),
                        am.open("components/jre/bin-" + archAsString(Tools.DEVICE_ARCHITECTURE) + ".tar.xz"),
                        "Internal", finalRt_version);
                MultiRTUtils.postPrepare("Internal");
            }catch (IOException e) {
                Log.e("JREAuto", "Internal JRE unpack failed", e);
            }
        });
    }

    // Bumped to 3 so installs that received the binary-zip default.json from 84dce0f
    // automatically refresh to the clean plain-JSON default.json.
    private static final int DEFAULT_CONTROL_VERSION = 3;

    private static boolean needsDefaultControlRefresh(Context ctx) {
        File marker = new File(Tools.DIR_DATA, ".default_ctrl_ver");
        try {
            if (!marker.exists()) return true;
            String cur = Tools.read(marker.getAbsolutePath()).trim();
            return Integer.parseInt(cur) < DEFAULT_CONTROL_VERSION;
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static void markDefaultControlRefreshed(Context ctx) {
        try {
            File marker = new File(Tools.DIR_DATA, ".default_ctrl_ver");
            if (marker.getParentFile() != null) //noinspection ResultOfMethodCallIgnored
                marker.getParentFile().mkdirs();
            Tools.write(marker.getAbsolutePath(), String.valueOf(DEFAULT_CONTROL_VERSION));
        } catch (Throwable ignored) {}
    }

    /** Unpack single files, with no regard to version tracking */
    public static void unpackSingleFiles(Context ctx){
        ProgressLayout.setProgress(ProgressLayout.EXTRACT_SINGLE_FILES, 0);
        sExecutorService.execute(() -> {
            try {
                boolean resetDefaultCtrl = needsDefaultControlRefresh(ctx);
                Tools.copyAssetFile(ctx, "default.json", Tools.CTRLMAP_PATH, resetDefaultCtrl);
                if (resetDefaultCtrl) markDefaultControlRefreshed(ctx);
                Tools.copyAssetFile(ctx, "launcher_profiles.json", Tools.DIR_GAME_NEW, false);
                Tools.copyAssetFile(ctx,"resolv.conf",Tools.DIR_DATA, false);
            } catch (IOException e) {
                Log.e("AsyncAssetManager", "Failed to unpack critical components !");
            }
            ProgressLayout.clearProgress(ProgressLayout.EXTRACT_SINGLE_FILES);
        });
    }

    public static void unpackComponents(Context ctx){
        ProgressLayout.setProgress(ProgressLayout.EXTRACT_COMPONENTS, 0);
        sExecutorService.execute(() -> {
            tryUnpackComponent(ctx, "caciocavallo", false);
            tryUnpackComponent(ctx, "caciocavallo17", false);

            tryUnpackComponent(ctx, "security", true);
            tryUnpackComponent(ctx, "forge_installer", true);
            tryUnpackComponent(ctx, "cs_host_agent", true);
            tryUnpackComponent(ctx, "authlib-injector", true);
            tryUnpackComponent(ctx, "e4mc-agent", true);
            ProgressLayout.clearProgress(ProgressLayout.EXTRACT_COMPONENTS);
            // New Minecraft versions can need a newer authlib-injector (skins on local accounts, Ely.by)
            com.craftstudio.cslauncher.authenticator.yggdrasil.AuthlibInjectorUpdater.checkForUpdate();
        });
    }

    /**
     * Same version, or (for components with "b<build>" versions, like authlib-injector) an
     * installed build that is newer than the built-in one because it was updated online.
     */
    private static boolean isInstalledUpToDate(String installed, String builtin) {
        if (installed.equals(builtin)) return true;
        int installedBuild = com.craftstudio.cslauncher.authenticator.yggdrasil.AuthlibInjectorUpdater.buildOf(installed);
        int builtinBuild = com.craftstudio.cslauncher.authenticator.yggdrasil.AuthlibInjectorUpdater.buildOf(builtin);
        return installedBuild > 0 && builtinBuild > 0 && installedBuild >= builtinBuild;
    }

    private static String readInstalledComponentVersion(File componentRoot) {
        File localVersionFile = new File(componentRoot, "version");
        try(FileInputStream fileInputStream = new FileInputStream(localVersionFile)) {
            return IOUtils.toString(fileInputStream, StandardCharsets.UTF_8);
        }catch (IOException ignored) {}
        return null;
    }

    private static String readBuiltinComponentVersion(AssetManager assetManager, String componentName) {
        String componentVersionLocation = "components/"+componentName+"/version";
        try (InputStream inputStream = assetManager.open(componentVersionLocation)) {
            return IOUtils.toString(inputStream, StandardCharsets.UTF_8);
        }catch (IOException ignored) {}
        return null;
    }

    private static void tryUnpackComponent(Context ctx, String component, boolean privateDirectory) {
        try {
            unpackComponent(ctx, component, privateDirectory);
        }catch (IOException e) {
            Log.e("AssetUnpacker", "Failed to unpack component "+component, e);
        }
    }

    private static void unpackComponent(Context ctx, String component, boolean privateDirectory) throws IOException {
        AssetManager am = ctx.getAssets();
        String rootDir = privateDirectory ? Tools.DIR_DATA : Tools.DIR_GAME_HOME;
        File componentTarget = new File(rootDir, component);
        String installedVersion = readInstalledComponentVersion(componentTarget);
        String builtinVersion = readBuiltinComponentVersion(am, component);
        if(installedVersion != null && isInstalledUpToDate(installedVersion, builtinVersion)) {
            Log.i("AssetUnpacker", "Component "+component+" is up-to-date, continuing...");
            return;
        }
        Log.i("AssetUnpacker", "Updating "+component);

        if(componentTarget.exists()) {
            FileUtils.deleteDirectory(componentTarget);
        }
        if(!componentTarget.mkdirs()) {
            throw new IOException("Failed to create directory for "+component);
        }

        String componentSource = "components/" + component;

        String[] fileList = am.list(componentSource);
        for (String fileName : fileList) {
            if(fileName.equals("version")) continue;
            String sourcePath = componentSource + "/" + fileName;
            Tools.copyAssetFile(ctx, sourcePath, componentTarget.getAbsolutePath(), true);
        }

        // Always write the version file separately after extracting everything else, to improve
        // reliability.
        Tools.write(new File(componentTarget, "version"), builtinVersion);
    }

    public static void extractDefaultSettings(Context context, File gamedir)  {
        try {
            String gameDirPath = gamedir.getAbsolutePath();
            Tools.copyAssetFile(context, "options.txt", gameDirPath, false);
        }catch (IOException e) {
            Tools.showError(context, e);
        }
    }
}
