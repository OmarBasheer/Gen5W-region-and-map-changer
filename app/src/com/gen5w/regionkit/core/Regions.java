package com.gen5w.regionkit.core;

/**
 * System region (ro.product.locale.region) to map folder (DATA/NATION/x).
 * ME and KR are named by the source projects; the others are not confirmed on a unit.
 */
public final class Regions {
    private Regions() {}

    public static final String[][] ALL = {
        // region, map code, confirmed
        {"ME", "MES", "yes"},
        {"KR", "KOR", "yes"},
        {"US", "USA", "no"},
        {"EU", "EUR", "no"},
        {"RU", "RUS", "no"},
        {"AU", "AUS", "no"},
    };

    public static String mapCode(String region) {
        for (String[] r : ALL) if (r[0].equals(region)) return r[1];
        return "";
    }

    public static boolean confirmed(String region) {
        for (String[] r : ALL) if (r[0].equals(region)) return r[2].equals("yes");
        return false;
    }
}
