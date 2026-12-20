package com.craftstudio.cslauncher.value;

import com.craftstudio.cslauncher.utils.maven.MavenName;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SubstitutionMap {
    public LibraryMap libraries;
    public ExtraNameMap artifactMapping;

    /** provider:module:extra -> every known version key for that module; filled by {@link #prepare()}. */
    private transient Map<String, List<MavenName>> moduleIndex;

    public LibrarySubstitution findSubstitution(MavenName mavenName) {
        switch (mavenName.provider) {
            case "org.lwjgl":
            case "org.lwjgl.lwjgl":
            case "net.java.jinput":
                break;
            default:
                return null;
        }
        if (mavenName.version == null) return null;

        LibrarySubstitution hit = libraries.get(mavenName);
        if (hit != null) return hit;

        // Mojang publishes its own LWJGL builds under suffixed versions (3.4.3-mojang,
        // 3.4.3-mojang-2.15.0, ...). They are the same LWJGL line as the plain version we
        // have an Android build for, so try the base version before anything else.
        int dash = mavenName.version.indexOf('-');
        if (dash > 0) {
            String base = mavenName.version.substring(0, dash);
            hit = libraries.get(new MavenName(mavenName.provider, mavenName.module, base, mavenName.extra));
            if (hit != null) return hit;
        }

        // Unknown version of a module we already know: reuse the closest Android build we have.
        // The glibc natives that would otherwise be downloaded cannot load on Android and crash
        // the game on the first library load, while the substituted build runs fine.
        return closestForModule(mavenName);
    }

    /** The known substitution closest to {@code wanted}: the highest version not above it, else the lowest. */
    private LibrarySubstitution closestForModule(MavenName wanted) {
        if (moduleIndex == null) buildModuleIndex();
        List<MavenName> candidates = moduleIndex.get(indexKey(wanted));
        if (candidates == null || candidates.isEmpty()) return null;

        MavenName bestAtOrBelow = null;
        MavenName lowest = null;
        for (MavenName candidate : candidates) {
            if (lowest == null || compareVersions(candidate.version, lowest.version) < 0) lowest = candidate;
            if (compareVersions(candidate.version, wanted.version) <= 0) {
                if (bestAtOrBelow == null || compareVersions(candidate.version, bestAtOrBelow.version) > 0) {
                    bestAtOrBelow = candidate;
                }
            }
        }
        MavenName pick = bestAtOrBelow != null ? bestAtOrBelow : lowest;
        return pick == null ? null : libraries.get(pick);
    }

    private static String indexKey(MavenName name) {
        return name.provider + ":" + name.module + ":" + (name.extra == null ? "" : name.extra);
    }

    private void buildModuleIndex() {
        moduleIndex = new HashMap<>();
        for (MavenName key : libraries.keySet()) {
            if (key.version == null) continue;
            String indexKey = indexKey(key);
            List<MavenName> list = moduleIndex.get(indexKey);
            if (list == null) {
                list = new ArrayList<>();
                moduleIndex.put(indexKey, list);
            }
            list.add(key);
        }
    }

    /** Numeric comparison per dot-separated component ("3.4.3" < "3.4.10", "2.9.4-mojo" == "2.9.4" prefix-wise). */
    private static int compareVersions(String a, String b) {
        String[] as = a.split("[.+]");
        String[] bs = b.split("[.+]");
        int n = Math.max(as.length, bs.length);
        for (int i = 0; i < n; i++) {
            int ai = i < as.length ? leadingNumber(as[i]) : -1;
            int bi = i < bs.length ? leadingNumber(bs[i]) : -1;
            if (ai != bi) return Integer.compare(ai, bi);
        }
        return a.compareTo(b);
    }

    private static int leadingNumber(String s) {
        int i = 0;
        while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
        if (i == 0) return -1;
        try {
            return Integer.parseInt(s.substring(0, i));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public SubstitutionMap prepare() {
        for (Map.Entry<MavenName, MavenName> mappingPair : artifactMapping.entrySet()) {
            LibrarySubstitution target = libraries.get(mappingPair.getValue());
            if (target != null) libraries.put(mappingPair.getKey(), target);
        }
        artifactMapping.clear();
        buildModuleIndex();
        return this;
    }

    public static class ExtraNameMap extends HashMap<MavenName, MavenName> {}
    public static class LibraryMap extends HashMap<MavenName, LibrarySubstitution> {}
}
