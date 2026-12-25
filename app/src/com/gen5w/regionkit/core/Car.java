package com.gen5w.regionkit.core;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Which car this unit is, and how much of the kit has been proven on it. The car is detected, never looked up. */
public final class Car {
    private Car() {}

    public static final String NAVI_APP = "com.mnsoft.navi";

    /** Cars with a report that region change and maps worked. Written by tools/cars.py from cars.json. */
    private static final List<String> WORKED = Arrays.asList("CN7N", "CN7NPE");

    public enum Support { VERIFIED, UNTESTED, BLOCKED }

    /** Upper case without "_", so the unit's "lx2pe" equals the firmware list's "LX2_PE". */
    public static String normalise(String code) {
        return code.toUpperCase(Locale.US).replace("_", "").trim();
    }

    /**
     * The unit's codes, the car folder first, then the firmware's. One firmware can serve several
     * cars, so a map set counts as right when it lists either of them.
     */
    public static List<String> codes(Env env) {
        List<String> out = new ArrayList<String>();
        String dir = env.prop("ro.mobis.targetdir");
        if (dir.length() > 0) {
            String name = new File(dir).getName()
                    .replaceFirst("(?i)_(us|ca|kr|me|eu|au|ru|in|id|jp|br|sg|tr|nz|cn)$", "");
            add(out, name);
        }
        add(out, env.prop("ro.build.product").split("\\.", 2)[0]);
        return out;
    }

    private static void add(List<String> out, String code) {
        String c = normalise(code);
        if (c.length() > 0 && !out.contains(c)) out.add(c);
    }

    /**
     * The partition the unit takes its maps from: map_index.cfg "0" (or none) is /storage/navi and "1" is
     * /storage/navi2. Null for any other value, so that nothing is guessed.
     */
    public static File activeMaps(Env env) {
        String slot = "";
        try {
            if (env.slotFile.isFile()) slot = Files2.readText(env.slotFile);
        } catch (IOException e) {
            // The app may not be allowed to read it; the root side can, and checks again.
        }
        if (slot.length() == 0 || slot.equals("0")) return env.navi;
        return slot.equals("1") ? env.navi2 : null;
    }

    /**
     * The folder in a map partition that holds BIN and DATA: the partition itself, or "navi" inside it
     * (seen on CN7NPE). Null if neither has any DATA/NATION.
     */
    public static File mapRoot(File partition) {
        for (File root : new File[] {partition, new File(partition, "navi")}) {
            String[] nations = new File(root, "DATA/NATION").list();
            if (nations != null && nations.length > 0) return root;
        }
        return null;
    }

    /** The active maps' region codes, such as MES; null if there are none where the kit looks. */
    public static String[] mapCodes(Env env) {
        File maps = activeMaps(env);
        File root = maps == null ? null : mapRoot(maps);
        return root == null ? null : new File(root, "DATA/NATION").list();
    }

    /** True if the active maps have a folder layout the map installer knows. */
    public static boolean knownMapLayout(Env env) {
        return mapCodes(env) != null;
    }

    public static Support support(Env env, boolean naviInstalled) {
        if (!knownMapLayout(env) || !naviInstalled) return Support.BLOCKED;
        for (String c : codes(env)) if (WORKED.contains(c)) return Support.VERIFIED;
        return Support.UNTESTED;
    }

    /** Whether the map set was made for this car. UNKNOWN when either side cannot say. */
    public enum Match { YES, NO, UNKNOWN }

    public static Match match(List<String> unit, List<String> mapSet) {
        if (unit.isEmpty() || mapSet.isEmpty()) return Match.UNKNOWN;
        for (String c : mapSet) if (unit.contains(normalise(c))) return Match.YES;
        return Match.NO;
    }
}
