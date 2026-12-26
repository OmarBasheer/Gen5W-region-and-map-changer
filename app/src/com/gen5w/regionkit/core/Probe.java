package com.gen5w.regionkit.core;

import java.io.File;
import java.util.Arrays;

/** Read-only inventory of the unit, written to the log. */
public final class Probe {
    private static final String[] PROPS = {
        "ro.product.model", "ro.build.product", "ro.mobis.targetdir", "ro.product.brand",
        "ro.product.manufacturer", "ro.build.display.id", "ro.build.version.release",
        "ro.product.locale.region", "persist.sys.language_list", "persist.sys.language", "persist.sys.country",
    };

    private Probe() {}

    public static void run(Env env, Log log, File usb) {
        for (String k : PROPS) log.info("probe", k + "=" + env.prop(k));
        log.info("probe", "nemesis " + env.run("/system/xbin/nemesis", "version").out.trim());
        log.info("probe", "packages:\n" + env.run("/system/xbin/nemesis", "pkg-list").out.trim());
        log.info("probe", "livepatch:\n" + env.run("/system/xbin/nemesis", "livepatch", "status").out.trim());
        log.info("probe", env.navi + " free MB=" + env.usableSpace(env.navi) / 1048576
                + " total MB=" + env.navi.getTotalSpace() / 1048576);
        log.info("probe", "car code=" + Car.codes(env));
        log.info("probe", "active maps=" + Car.activeMaps(env) + " " + env.navi2 + " free MB="
                + env.navi2.getFreeSpace() / 1048576 + " total MB=" + env.navi2.getTotalSpace() / 1048576);
        log.info("probe", "onebin=" + names(env.onebin));
        for (File navi : new File[] {env.navi, env.navi2}) {
            File nation = Car.nationFolder(navi);
            // Without a known layout, one level more shows what is there instead.
            log.info("probe", navi + "=" + names(navi) + " map folder=" + nation
                    + (nation == null ? " navi=" + names(new File(navi, "navi")) : "=" + names(nation)
                    + " BIN=" + names(new File(nation.getParentFile().getParentFile(), "BIN"))));
        }
        for (String app : new String[] {Car.NAVI_APP, "com.mnsoft.navipopupservice"}) {
            log.info("probe", app + " installed=" + env.run("pm", "path", app).out.startsWith("package:"));
        }
        log.info("probe", "map codes=" + Arrays.toString(Car.mapCodes(env)));
        log.info("probe", "map slot=" + env.run("cat", env.slotFile.getPath()).out.trim());
        log.info("probe", "selinux=" + env.run("getenforce").out.trim() + " "
                + env.run("ls", "-dZ", env.navi.getPath(), env.navi2.getPath()).out.trim());
        log.info("probe", "mounts:\n" + env.run("cat", "/proc/mounts").out.trim());
        if (usb != null) log.info("probe", "USB " + usb + " free MB=" + env.usableSpace(usb) / 1048576
                + " map sets=" + MapInstaller.packs(usb));
    }

    private static String names(File dir) {
        String[] n = dir.list();
        if (n == null) return "(unreadable or missing)";
        Arrays.sort(n);
        return Arrays.toString(n);
    }
}
