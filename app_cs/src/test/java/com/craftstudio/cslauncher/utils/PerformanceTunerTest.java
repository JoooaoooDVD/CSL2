package com.craftstudio.cslauncher.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.craftstudio.cslauncher.prefs.LauncherPreferences;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class PerformanceTunerTest {
    @Test
    public void initialHeapCalculationIsSafe() {
        LauncherPreferences.PREF_PERF_PROFILE = PerformanceTuner.PROFILE_BALANCED;
        assertEquals(1024, PerformanceTuner.computeInitialHeapMb(2048, false));
        assertEquals(256, PerformanceTuner.computeInitialHeapMb(512, false));
        assertEquals(512, PerformanceTuner.computeInitialHeapMb(1024, true));

        LauncherPreferences.PREF_PERF_PROFILE = PerformanceTuner.PROFILE_PERFORMANCE;
        assertEquals(2048, PerformanceTuner.computeInitialHeapMb(2048, false));
        assertEquals(1024, PerformanceTuner.computeInitialHeapMb(2048, true));
    }

    @Test
    public void balancedProfileDoesNotAddExperimentalFlags() {
        LauncherPreferences.PREF_PERF_PROFILE = PerformanceTuner.PROFILE_BALANCED;
        List<String> out = new ArrayList<>();
        PerformanceTuner.appendJvmArgs(out, Collections.emptyList(), 21, 2048, false);
        assertTrue(out.contains("-XX:+UseG1GC"));
        assertFalse(out.contains("-XX:+UnlockExperimentalVMOptions"));
        assertFalse(out.contains("-XX:+AlwaysPreTouch"));
    }

    @Test
    public void respectsOffProfileAndUserGcOverride() {
        LauncherPreferences.PREF_PERF_PROFILE = PerformanceTuner.PROFILE_OFF;
        List<String> offArgs = new ArrayList<>();
        PerformanceTuner.appendJvmArgs(offArgs, Collections.emptyList(), 21, 2048, false);
        assertTrue(offArgs.isEmpty());

        LauncherPreferences.PREF_PERF_PROFILE = PerformanceTuner.PROFILE_BALANCED;
        List<String> userGc = new ArrayList<>();
        PerformanceTuner.appendJvmArgs(userGc, Collections.singletonList("-XX:+UseZGC"), 21, 4096, false);
        assertTrue(userGc.isEmpty());
    }
}
