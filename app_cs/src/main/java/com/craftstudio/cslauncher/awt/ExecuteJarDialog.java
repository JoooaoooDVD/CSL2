package com.craftstudio.cslauncher.awt;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.craftstudio.cslauncher.CSLauncherApplication;
import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.Tools;
import com.craftstudio.cslauncher.multirt.MultiRTUtils;
import com.craftstudio.cslauncher.multirt.Runtime;
import com.craftstudio.cslauncher.utils.CSAnimationEngine;
import com.craftstudio.cslauncher.utils.LauncherBackground;
import com.craftstudio.cslauncher.utils.motion.Motion;

import org.apache.commons.io.IOUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * MojoLauncher-style pre-launch inspector &amp; executor for {@code .jar} GUI apps / installers
 * (Forge, OptiFine, Fabric, NeoForge, or any Java Swing/AWT jar).
 *
 * <p>Copies the chosen {@link Uri} into cache, reads its manifest {@code Main-Class} &amp; minimum
 * Java bytecode version, lets the user pick a Java runtime ({@code Auto} or any installed runtime),
 * add optional JVM/program arguments, toggle Log Output, and launch {@link AWTActivity}.</p>
 */
public final class ExecuteJarDialog {

    // CS Launcher Plus neutral obsidian / charcoal palette
    private static final int COL_BG          = 0xFF111115;
    private static final int COL_CARD        = 0xFF1A1A20;
    private static final int COL_ICON_BG     = 0xFF23232A;
    private static final int COL_STROKE      = 0xFF2E2E35;
    private static final int COL_TEXT        = 0xFFF3F5F9;
    private static final int COL_TEXT_DIM    = 0xFF9CA3AF;
    private static final int COL_TEXT_FAINT  = 0xFF676D78;
    private static final int COL_PLATINUM    = 0xFFE6E8EE;
    private static final int COL_PLAT_TEXT   = 0xFF0E0E11;
    private static final int COL_OK          = 0xFF34D399;
    private static final int COL_ERR         = 0xFFF87171;

    private ExecuteJarDialog() {}

    public static void show(@NonNull Activity activity, @NonNull Uri jarUri) {
        final float dp = activity.getResources().getDisplayMetrics().density;
        final boolean glass = LauncherBackground.isGlassActive(activity);
        final Handler main = new Handler(Looper.getMainLooper());
        final boolean[] alive = {true};
        final File[] cachedJar = {null};
        final String[] selectedRuntime = {"auto"};

        String displayName = "Selected JAR";
        try {
            String n = Tools.getFileName(activity, jarUri);
            if (n != null && !n.trim().isEmpty()) displayName = n.trim();
        } catch (Throwable ignored) {}
        final String finalName = displayName;

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(glass
                ? LauncherBackground.makeGlassDrawable(activity, 20, true)
                : box(COL_BG, COL_STROKE, 20, dp));
        int pad = Math.round(18 * dp);
        root.setPadding(pad, pad, pad, pad);

        // Header row with real JAR icon
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        ImageView ic = new ImageView(activity);
        ic.setImageResource(R.drawable.ic_menu_install_jar);
        ic.setColorFilter(COL_TEXT);
        ic.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        ic.setPadding(Math.round(9 * dp), Math.round(9 * dp), Math.round(9 * dp), Math.round(9 * dp));
        ic.setBackground(box(COL_ICON_BG, COL_STROKE, 12, dp));
        LinearLayout.LayoutParams iclp = new LinearLayout.LayoutParams(Math.round(42 * dp), Math.round(42 * dp));
        iclp.rightMargin = Math.round(12 * dp);
        header.addView(ic, iclp);

        LinearLayout htxt = new LinearLayout(activity);
        htxt.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(activity);
        title.setText("Execute JAR");
        title.setTextColor(COL_TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        title.setTypeface(null, Typeface.BOLD);
        TextView subtitle = new TextView(activity);
        subtitle.setText(finalName);
        subtitle.setTextColor(COL_TEXT_DIM);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        subtitle.setMaxLines(1);
        subtitle.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        htxt.addView(title);
        htxt.addView(subtitle);
        header.addView(htxt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(header);

        // JAR Info card (Main-Class, min Java, size)
        LinearLayout infoCard = new LinearLayout(activity);
        infoCard.setOrientation(LinearLayout.VERTICAL);
        infoCard.setBackground(box(COL_CARD, COL_STROKE, 14, dp));
        int ip = Math.round(13 * dp);
        infoCard.setPadding(ip, ip, ip, ip);
        LinearLayout.LayoutParams icardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        icardLp.topMargin = Math.round(14 * dp);

        ProgressBar spinner = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        spinner.setIndeterminate(true);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(COL_PLATINUM));
        infoCard.addView(spinner, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(4 * dp)));

        TextView mainClassTv = makeInfoLine(activity, "Inspecting JAR manifest…", COL_TEXT_DIM, false);
        mainClassTv.setPadding(0, Math.round(6 * dp), 0, 0);
        infoCard.addView(mainClassTv);

        TextView javaReqTv = makeInfoLine(activity, "", COL_TEXT_DIM, true);
        javaReqTv.setVisibility(View.GONE);
        javaReqTv.setPadding(0, Math.round(4 * dp), 0, 0);
        infoCard.addView(javaReqTv);
        root.addView(infoCard, icardLp);

        // Java Runtime picker row
        TextView rtLabel = makeSectionLabel(activity, "JAVA RUNTIME", dp);
        root.addView(rtLabel);

        final List<Runtime> installed = MultiRTUtils.getRuntimes();
        final List<String> rtLabels = new ArrayList<>();
        final List<String> rtValues = new ArrayList<>();
        rtLabels.add("Auto (Recommended)");
        rtValues.add("auto");
        for (Runtime rt : installed) {
            String pretty = rt.name + (rt.versionString != null && !rt.versionString.isEmpty()
                    ? "  ·  Java " + rt.javaVersion : "");
            rtLabels.add(pretty);
            rtValues.add(rt.name);
        }

        LinearLayout rtPicker = new LinearLayout(activity);
        rtPicker.setOrientation(LinearLayout.HORIZONTAL);
        rtPicker.setGravity(Gravity.CENTER_VERTICAL);
        rtPicker.setBackground(box(COL_CARD, COL_STROKE, 12, dp));
        rtPicker.setPadding(Math.round(14 * dp), Math.round(11 * dp), Math.round(14 * dp), Math.round(11 * dp));
        TextView rtValueTv = new TextView(activity);
        rtValueTv.setText(rtLabels.get(0));
        rtValueTv.setTextColor(COL_TEXT);
        rtValueTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        rtValueTv.setMaxLines(1);
        rtValueTv.setEllipsize(TextUtils.TruncateAt.END);
        rtPicker.addView(rtValueTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView chevron = new TextView(activity);
        chevron.setText("▾");
        chevron.setTextColor(COL_TEXT_DIM);
        chevron.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        rtPicker.addView(chevron);
        CSAnimationEngine.attachPressFeedback(rtPicker);
        rtPicker.setOnClickListener(v -> {
            new AlertDialog.Builder(activity)
                    .setTitle("Select Java Runtime")
                    .setItems(rtLabels.toArray(new String[0]), (d, which) -> {
                        selectedRuntime[0] = rtValues.get(which);
                        rtValueTv.setText(rtLabels.get(which));
                    })
                    .show();
        });
        LinearLayout.LayoutParams rtlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rtlp.topMargin = Math.round(6 * dp);
        root.addView(rtPicker, rtlp);

        // Optional JVM / program arguments
        root.addView(makeSectionLabel(activity, "OPTIONAL JVM ARGUMENTS", dp));
        EditText argsInput = new EditText(activity);
        argsInput.setHint("e.g. -Xmx1024M");
        argsInput.setSingleLine(true);
        argsInput.setTextColor(COL_TEXT);
        argsInput.setHintTextColor(COL_TEXT_FAINT);
        argsInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        argsInput.setBackground(box(COL_CARD, COL_STROKE, 12, dp));
        argsInput.setPadding(Math.round(13 * dp), Math.round(10 * dp), Math.round(13 * dp), Math.round(10 * dp));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = Math.round(6 * dp);
        root.addView(argsInput, alp);

        // Open Log Output toggle
        Switch logSwitch = new Switch(activity);
        logSwitch.setText("Open Log Output on launch");
        logSwitch.setTextColor(COL_TEXT);
        logSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        logSwitch.setChecked(false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Math.round(12 * dp);
        root.addView(logSwitch, slp);

        // Footer buttons
        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = Math.round(16 * dp);

        TextView cancelBtn = new TextView(activity);
        cancelBtn.setText("Cancel");
        cancelBtn.setTextColor(COL_TEXT_DIM);
        cancelBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        cancelBtn.setTypeface(null, Typeface.BOLD);
        cancelBtn.setGravity(Gravity.CENTER);
        cancelBtn.setBackground(box(COL_CARD, COL_STROKE, 12, dp));
        cancelBtn.setPadding(Math.round(18 * dp), 0, Math.round(18 * dp), 0);
        CSAnimationEngine.attachPressFeedback(cancelBtn);
        footer.addView(cancelBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(42 * dp)));

        TextView launchBtn = new TextView(activity);
        launchBtn.setText("Execute");
        launchBtn.setTextColor(COL_PLAT_TEXT);
        launchBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        launchBtn.setTypeface(null, Typeface.BOLD);
        launchBtn.setGravity(Gravity.CENTER);
        launchBtn.setBackground(box(COL_PLATINUM, 0xFFFFFFFF, 12, dp));
        launchBtn.setPadding(Math.round(22 * dp), 0, Math.round(22 * dp), 0);
        launchBtn.setEnabled(false);
        launchBtn.setAlpha(0.45f);
        CSAnimationEngine.attachPressFeedback(launchBtn);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(42 * dp));
        llp.leftMargin = Math.round(10 * dp);
        footer.addView(launchBtn, llp);
        root.addView(footer, flp);

        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(root)
                .create();
        cancelBtn.setOnClickListener(v -> dialog.dismiss());
        dialog.setOnDismissListener(d -> alive[0] = false);

        launchBtn.setOnClickListener(v -> {
            File target = cachedJar[0];
            if (target == null || !target.isFile()) return;
            Motion.bounce(v);
            Intent intent = new Intent(activity, AWTActivity.class);
            intent.putExtra("modPath", target.getAbsolutePath());
            intent.putExtra("openLogOutput", logSwitch.isChecked());
            if (!"auto".equals(selectedRuntime[0])) {
                intent.putExtra("selectedRuntime", selectedRuntime[0]);
            }
            ArrayList<String> parsedArgs = splitArgs(argsInput.getText().toString());
            if (!parsedArgs.isEmpty()) {
                intent.putStringArrayListExtra("javaArgs", parsedArgs);
            }
            dialog.dismiss();
            activity.startActivity(intent);
        });

        dialog.show();
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setWindowAnimations(R.style.Animation_CS_Dialog);
            int width = Math.min(Math.round(activity.getResources().getDisplayMetrics().widthPixels * 0.90f),
                    Math.round(520 * dp));
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        CSAnimationEngine.animateDialogContentView(root);

        // Copy URI to a stable cache file and inspect Manifest + bytecode version in background
        CSLauncherApplication.sExecutorService.execute(() -> {
            File dest = new File(activity.getCacheDir(), sanitizeFileName(finalName));
            String err = null;
            AWTActivity.JarFileProperties props = null;
            long size = 0L;
            try {
                InputStream in = activity.getContentResolver().openInputStream(jarUri);
                if (in == null) throw new java.io.IOException("Could not open selected JAR file");
                try (FileOutputStream out = new FileOutputStream(dest)) {
                    IOUtils.copy(in, out);
                } finally {
                    try { in.close(); } catch (Throwable ignored) {}
                }
                size = dest.length();
                props = AWTActivity.JarFileProperties.read(dest);
                if (props == null) {
                    err = activity.getString(R.string.execute_jar_failed_to_read_file);
                }
            } catch (Throwable t) {
                err = t.getMessage() == null ? "Failed to read JAR file" : t.getMessage();
            }

            final String fErr = err;
            final AWTActivity.JarFileProperties fProps = props;
            final long fSize = size;
            main.post(() -> {
                if (!alive[0]) return;
                spinner.setVisibility(View.GONE);
                if (fErr != null || fProps == null) {
                    mainClassTv.setText(fErr == null ? "Invalid JAR file" : fErr);
                    mainClassTv.setTextColor(COL_ERR);
                    javaReqTv.setVisibility(View.GONE);
                    Toast.makeText(activity, fErr == null ? "Invalid JAR" : fErr, Toast.LENGTH_LONG).show();
                    return;
                }
                cachedJar[0] = dest;
                mainClassTv.setText("Main-Class: " + fProps.mainClass);
                mainClassTv.setTextColor(COL_TEXT);

                String req = fProps.minJavaVersion > 0
                        ? ("Requires Java " + fProps.minJavaVersion + "+")
                        : "Java version unknown (pick manually if needed)";
                String meta = req + "  ·  " + formatSize(fSize);
                javaReqTv.setText(meta);
                javaReqTv.setTextColor(fProps.minJavaVersion > 0 ? COL_OK : COL_TEXT_DIM);
                javaReqTv.setVisibility(View.VISIBLE);

                launchBtn.setEnabled(true);
                launchBtn.setAlpha(1f);
            });
        });
    }

    private static ArrayList<String> splitArgs(@Nullable String raw) {
        ArrayList<String> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        String[] parts = raw.trim().split("\\s+");
        for (String p : parts) {
            if (!p.isEmpty()) out.add(p);
        }
        return out;
    }

    private static String sanitizeFileName(@NonNull String name) {
        String clean = name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (!clean.toLowerCase(Locale.ROOT).endsWith(".jar")) clean = clean + ".jar";
        return "exec_" + clean;
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.ROOT, "%.1f KB", kb);
        return String.format(Locale.ROOT, "%.2f MB", kb / 1024.0);
    }

    private static TextView makeSectionLabel(Context ctx, String text, float dp) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(COL_TEXT_FAINT);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f);
        tv.setLetterSpacing(0.08f);
        tv.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(14 * dp);
        tv.setLayoutParams(lp);
        return tv;
    }

    private static TextView makeInfoLine(Context ctx, String text, int color, boolean mono) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        if (mono) tv.setTypeface(Typeface.MONOSPACE);
        tv.setMaxLines(2);
        tv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        return tv;
    }

    private static GradientDrawable box(int fill, int stroke, float radiusDp, float dp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radiusDp * dp);
        gd.setStroke(Math.max(1, Math.round(dp)), stroke);
        return gd;
    }
}
