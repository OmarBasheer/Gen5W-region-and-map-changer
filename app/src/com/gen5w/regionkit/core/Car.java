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
    private static final List<String> WORKED = Arrays.asList("CN7N", "CN7N23", "CN7NPE");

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
     * The folder in a map partition that names the maps' regions. It is in the partition itself, or in "navi"
     * inside it (CN7NPE and US units). US and Canadian maps spell it Data/Nation, and the unit's file system
     * tells upper from lower case. Null if there is none, or it is empty.
     */
    public static File nationFolder(File partition) {
        for (File root : new File[] {partition, new File(partition, "navi")}) {
            for (String path : new String[] {"DATA/NATION", "Data/Nation"}) {
                File nation = new File(root, path);
                String[] codes = nation.list();
                if (codes != null && codes.length > 0) return nation;
            }
        }
        return null;
    }

    /** The active maps' region codes, such as MES, or NA for US and Canada; null if there are none. */
    public static String[] mapCodes(Env env) {
        File maps = activeMaps(env);
        File nation = maps == null ? null : nationFolder(maps);
        return nation == null ? null : nation.list();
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

    /**
     * Cars that take the same maps. In every region where Hyundai lists more than one of them, their updates hold
     * the same map archives (same size and CRC32; the CN7NPE ones are encrypted, see map_source in
     * pc/make_map_usb.py). Not every one is listed in every region: the 2023 models have no Middle East entry.
     * Keep in step with SAME_MAPS in pc/make_map_usb.py.
     */
    private static final List<String> SAME_MAPS = Arrays.asList(
            "CN7N", "CN7N23", "CN7NPE", // Elantra N
            "OSPE", "OSPE23", "OSNPE", "OSNPE23", "OSHPE", "OSHEV", "OSEV", "OSPEEV", "OSPEEV23"); // Kona

    /** Like match, for a downloaded map set, which also fits the cars that take the same maps. */
    public static Match matchMaps(List<String> unit, List<String> mapSet) {
        List<String> accepted = new ArrayList<String>(unit);
        for (String c : unit) {
            if (SAME_MAPS.contains(c)) {
                accepted.addAll(SAME_MAPS);
                break;
            }
        }
        return match(accepted, mapSet);
    }
}
