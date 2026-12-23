package com.craftstudio.cslauncher.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.util.DisplayMetrics;

import com.craftstudio.cslauncher.Tools;
import com.google.gson.Gson;

import net.objecthunter.exp4j.ExpressionBuilder;
import net.objecthunter.exp4j.function.Function;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public class ControlAssetsTest {
    private static final String[] PRESETS = {
            "default.json",
            "default_normal.json",
            "default_bedrock.json"
    };

    @BeforeClass
    public static void initMetrics() {
        DisplayMetrics dm = new DisplayMetrics();
        dm.density = 2.5f;
        dm.widthPixels = 2400;
        dm.heightPixels = 1080;
        Tools.currentDisplayMetrics = dm;
    }

    private static File assetFile(String name) {
        File direct = new File("src/main/assets/" + name);
        if (direct.isFile()) return direct;
        return new File("app_cs/src/main/assets/" + name);
    }

    private static byte[] readBytes(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static double evalFormula(String raw, double widthDp, double heightDp) {
        String expr = raw
                .replace("${top}", "0")
                .replace("${left}", "0")
                .replace("${right}", Double.toString(2400.0 - widthDp * 2.5))
                .replace("${bottom}", Double.toString(1080.0 - heightDp * 2.5))
                .replace("${width}", Double.toString(widthDp * 2.5))
                .replace("${height}", Double.toString(heightDp * 2.5))
                .replace("${screen_width}", "2400")
                .replace("${screen_height}", "1080")
                .replace("${margin}", "8")
                .replace("${preferred_scale}", "100");
        return new ExpressionBuilder(expr)
                .function(new Function("dp", 1) {
                    @Override public double apply(double... args) { return args[0] / 2.5; }
                })
                .function(new Function("px", 1) {
                    @Override public double apply(double... args) { return args[0] * 2.5; }
                })
                .build()
                .evaluate();
    }

    private static void verifyControl(ControlData data, String label) {
        assertNotNull(label + ": null control", data);
        assertNotNull(label + ": null keycodes", data.keycodes);
        assertEquals(label + ": keycodes length must be 4", 4, data.keycodes.length);
        assertNotNull(label + ": null dynamicX", data.dynamicX);
        assertNotNull(label + ": null dynamicY", data.dynamicY);
        assertFalse(label + ": NaN in dynamicX", data.dynamicX.contains("NaN"));
        assertFalse(label + ": Infinity in dynamicX", data.dynamicX.contains("Infinity"));
        assertFalse(label + ": NaN in dynamicY", data.dynamicY.contains("NaN"));
        assertFalse(label + ": Infinity in dynamicY", data.dynamicY.contains("Infinity"));
        assertNull(label + ": plain JSON preset must not carry dangling bitmapTag", data.bitmapTag);
        double x = evalFormula(data.dynamicX, 50.0, 50.0);
        double y = evalFormula(data.dynamicY, 50.0, 50.0);
        assertTrue(label + ": dynamicX evaluated to non-finite value: " + x, Double.isFinite(x));
        assertTrue(label + ": dynamicY evaluated to non-finite value: " + y, Double.isFinite(y));
    }

    @Test
    public void allControlPresetsAreValidPlainJsonAndDeserializeCleanly() throws Exception {
        Gson gson = new Gson();
        for (String name : PRESETS) {
            File file = assetFile(name);
            assertTrue("Missing asset: " + file.getPath(), file.isFile());
            byte[] raw = readBytes(file);
            assertTrue(name + " is empty", raw.length > 100);
            assertFalse(name + " must be plain JSON, not a binary ZIP archive", raw[0] == 'P' && raw[1] == 'K');
            String json = new String(raw, StandardCharsets.UTF_8);
            CustomControls controls = gson.fromJson(json, CustomControls.class);
            assertNotNull(name + ": Gson returned null", controls);
            assertTrue(name + ": unsupported version " + controls.version, controls.version >= 3 && controls.version <= 9);
            assertNotNull(name + ": null mControlDataList", controls.mControlDataList);
            assertFalse(name + ": empty mControlDataList", controls.mControlDataList.isEmpty());
            assertNotNull(name + ": null mDrawerDataList", controls.mDrawerDataList);
            assertNotNull(name + ": null mJoystickDataList", controls.mJoystickDataList);

            for (int i = 0; i < controls.mControlDataList.size(); i++) {
                verifyControl(controls.mControlDataList.get(i), name + " btn[" + i + "]");
            }
            for (int i = 0; i < controls.mJoystickDataList.size(); i++) {
                verifyControl(controls.mJoystickDataList.get(i), name + " joystick[" + i + "]");
            }
            for (int i = 0; i < controls.mDrawerDataList.size(); i++) {
                ControlDrawerData drawer = controls.mDrawerDataList.get(i);
                verifyControl(drawer.properties, name + " drawer[" + i + "]");
                if (drawer.buttonProperties != null) {
                    for (int j = 0; j < drawer.buttonProperties.size(); j++) {
                        verifyControl(drawer.buttonProperties.get(j), name + " drawer[" + i + "].sub[" + j + "]");
                    }
                }
            }
        }
    }

    @Test
    public void defaultMatchesNormalAndBedrockHasJoystick() throws Exception {
        String def = new String(readBytes(assetFile("default.json")), StandardCharsets.UTF_8);
        String normal = new String(readBytes(assetFile("default_normal.json")), StandardCharsets.UTF_8);
        assertEquals("default.json must match default_normal.json", normal, def);

        String bedrock = new String(readBytes(assetFile("default_bedrock.json")), StandardCharsets.UTF_8);
        CustomControls bc = new Gson().fromJson(bedrock, CustomControls.class);
        assertEquals("default_bedrock.json should contain 1 joystick", 1, bc.mJoystickDataList.size());
    }
}
