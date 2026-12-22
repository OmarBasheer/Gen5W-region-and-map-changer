package com.gen5w.regionkit.core;

/**
 * System region (ro.product.locale.region) to map folder (DATA/NATION/x).
 * ME and KR are named by the source projects; the others come from public firmware names and are
 * not confirmed on a unit. Europe and Australia are left out: their units appear to run Linux
 * (S5W_L), so their maps are unlikely to fit an Android unit.
 */
public final class Regions {
    private Regions() {}

    public static final String[][] ALL = {
        // region, map code, confirmed
        {"ME", "MES", "yes"},
        {"KR", "KOR", "yes"},
        {"US", "USA", "no"},
        {"CA", "CAN", "no"},
        {"IN", "IND", "no"},
        {"ID", "IDN", "no"},
        {"JP", "JPN", "no"},
        {"BR", "BRA", "no"},
        {"SG", "SGP", "no"},
        {"RU", "RUS", "no"},
        {"TR", "TUR", "no"},
    };

    public static String mapCode(String region) {
        for (String[] r : ALL) if (r[0].equals(region)) return r[1];
        return "";
    }

    public static String region(String mapCode) {
        for (String[] r : ALL) if (r[1].equals(mapCode)) return r[0];
        return "";
    }

    public static boolean confirmed(String region) {
        for (String[] r : ALL) if (r[0].equals(region)) return r[2].equals("yes");
        return false;
    }
}
