package com.gen5w.regionkit.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/**
 * Installs maps into the slot that is not in use (/storage/navi = 0, /storage/navi2 = 1): check everything,
 * copy, verify, and only then switch. The old slot is not touched and is the way back.
 * If the other slot cannot be used, the maps in use are backed up to the USB drive, verified and replaced,
 * and put back if anything fails.
 */
public final class MapInstaller {
    private static final long MARGIN = 64L * 1024 * 1024;
    private static final String BACKUP_DIR = "gen5w-backup";

    private final Env env;
    private final Log log;

    public MapInstaller(Env env, Log log) {
        this.env = env;
        this.log = log;
    }

    /** Versions before 0.4.4 always wrote slot 0. */
    private static String target(Properties state) { return state.getProperty("target", "0"); }

    /** Names and sizes of the maps left in the old slot. */
    private File keptFile() { return new File(env.stateDir, "kept-maps.tsv"); }

    private void keep(File maps) throws IOException {
        Manifest m = Manifest.empty("kept");
        m.cars.addAll(Car.codes(env));
        for (String rel : Manifest.ignored(Files2.list(maps))) {
            if (!rel.startsWith("lost+found/")) m.put(rel, "-", new File(maps, rel).length());
        }
        if (m.files.isEmpty()) throw new Refused("no maps found in " + maps);
        m.write(keptFile());
        log.info("maps.backup", "the current maps stay in " + maps + " (" + m.files.size() + " files, " + mb(m.bytes())
                + " MB) and are not touched; no USB backup needed");
    }

    /** The maps an earlier install left in the old slot, or null if they are not all there. */
    private Manifest kept(Properties state) throws IOException {
        String slot = state.getProperty("slot", "");
        if (slot.length() == 0 || slot.equals(target(state)) || state.getProperty("backup", "").length() > 0
                || !keptFile().isFile()) return null;
        Manifest m = Manifest.read(keptFile());
        int bad = m.changed(slotDir(slot));
        if (bad == 0) return m;
        log.warn("maps.backup", bad + " of the old maps' files in " + slotDir(slot) + " are missing or changed");
        return null;
    }

    /** Whether the slot that is not in use can take the new maps; the reason is logged if not. */
    private boolean usable(File other, long need) throws IOException {
        String why = null;
        try {
            if (!other.isDirectory()) throw new Refused("it does not exist");
            long room = env.usableSpace(other) + Files2.bytes(other);
            if (room < need) throw new Refused("it has " + mb(room) + " MB, " + mb(need) + " MB needed");
            try {
                remount(other, true);
            } finally {
                remount(other, false);
            }
        } catch (IOException e) {
            why = e.getMessage();
        }
        if (why == null) return true;
        log.warn("maps.slot", "cannot use the other slot " + other + ": " + why);
        return false;
    }

    public static class Refused extends IOException {
        Refused(String m) { super(m); }
    }

    private File stateFile() { return new File(env.stateDir, "maps.properties"); }

    public Properties state() throws IOException {
        Properties p = new Properties();
        if (stateFile().isFile()) {
            FileInputStream in = new FileInputStream(stateFile());
            try {
                p.load(in);
            } finally {
                in.close();
            }
        }
        return p;
    }

    private void saveState(String status, String backup, String slot, String target) throws IOException {
        saveState(status, backup, slot, target, "");
    }

    /** slot held the maps before the install; target is where new maps go. They differ if the old maps are kept. */
    private void saveState(String status, String backup, String slot, String target, String pack)
            throws IOException {
        Files2.writeText(stateFile(), "status=" + status + "\nbackup=" + backup + "\nslot=" + slot
                + "\ntarget=" + target + "\npack=" + pack + "\n");
        // The wizard runs as an app and needs to see that an install was interrupted.
        env.stateDir.setReadable(true, false);
        env.stateDir.setExecutable(true, false);
        stateFile().setReadable(true, false);
    }

    public boolean interrupted() {
        try {
            return "installing".equals(state().getProperty("status"));
        } catch (IOException e) {
            return false;
        }
    }

    /** Tells a rebuilt map set from the one already installed. */
    private static String stampOf(File root, String code) {
        File m = new File(root, "maps/" + code + "/" + Manifest.NAME);
        return code + "-" + m.length() + "-" + m.lastModified() / 2000; // exFAT and FAT round the time
    }

    /** Whether the map set in root (the drive, or copied manifests) is the one on the unit. */
    public boolean installed(File root, String code) {
        try {
            Properties p = state();
            if (!"installed".equals(p.getProperty("status"))) return false;
            String pack = p.getProperty("pack", "");
            if (pack.length() > 0) return pack.equals(stampOf(root, code));
            // Installed by a version that did not record the map set.
            String[] codes = Car.mapCodes(env);
            return codes != null && java.util.Arrays.asList(codes).contains(code);
        } catch (IOException e) {
            return false;
        }
    }

    public void install(File usb, String code, boolean backup, boolean unknownCarAccepted)
            throws IOException {
        if (!code.matches("[A-Z]{3}")) throw new Refused("bad map code " + code);
        File pack = new File(usb, "maps/" + code);
        File src = new File(pack, "navi");
        log.info("maps.check", "map set " + pack);
        if (!src.isDirectory() || !new File(pack, Manifest.NAME).isFile()) {
            throw new Refused("no map set for " + code + " on the USB drive");
        }
        Manifest m = Manifest.read(new File(pack, Manifest.NAME));
        if (!m.region.equals(code)) throw new Refused("manifest is for " + m.region + ", not " + code);
        if (!new File(src, "BIN").isDirectory() || !new File(src, "DATA/NATION/" + code).isDirectory()) {
            throw new Refused("map set lacks BIN or DATA/NATION/" + code);
        }
        String region = env.prop("ro.product.locale.region");
        if (!code.equals(Regions.mapCode(region))) {
            throw new Refused("unit region is '" + region + "', which does not match " + code
                    + " maps. Change the region first and restart.");
        }
        File inUse = Car.activeMaps(env);
        if (!interrupted() && (inUse == null || !inUse.isDirectory())) {
            throw new Refused("cannot tell which maps are in use: map slot is '" + readSlot() + "'");
        }
        checkCar(m, unknownCarAccepted);
        log.info("maps.check", "verifying " + m.files.size() + " files, " + mb(m.bytes()) + " MB on the USB drive");
        int bad = m.verify(src, log, "maps.check");
        if (bad > 0) throw new Refused(bad + " files on the USB drive are bad; rebuild the stick");

        Properties prev = state();
        boolean interrupted = "installing".equals(prev.getProperty("status"));
        String now = readSlot();
        long need = m.bytes() + MARGIN;
        String slot, target, backupPath = "";
        // The maps in use came from this kit, so the other slot is where the original maps were.
        boolean ours = "installed".equals(prev.getProperty("status")) && now.equals(target(prev))
                && !now.equals(prev.getProperty("slot", ""));
        if (interrupted) {
            slot = prev.getProperty("slot", "");
            target = target(prev);
            backupPath = prev.getProperty("backup", "");
        } else if (ours && kept(prev) != null) {
            // The original maps stay the way back; the maps in use are replaced.
            slot = prev.getProperty("slot", "");
            target = now;
        } else if (now.length() > 0 && !ours && usable(slotDir(now.equals("1") ? "0" : "1"), need)) {
            slot = now;
            target = now.equals("1") ? "0" : "1";
            keep(slotDir(slot));
        } else {
            // Without a slot setting the unit may not know about the second partition at all. And maps that
            // changed since they were left in the other slot may be an official update, so they are not replaced.
            slot = target = now;
        }
        File dst = slotDir(target);
        boolean oldKept = !slotDir(slot).equals(dst);
        log.info("maps.slot", "maps in use: slot '" + now + "'; new maps go to " + dst
                + (oldKept ? "; the old maps stay in " + slotDir(slot) : ""));
        long room = env.usableSpace(dst) + Files2.bytes(dst);
        if (room < need) throw new Refused("not enough space: need " + mb(need) + " MB, have " + mb(room) + " MB");
        log.info("maps.check", "space ok: need " + mb(m.bytes()) + " MB, have " + mb(room) + " MB");

        if (interrupted && backupPath.length() > 0) {
            // The stick may be mounted elsewhere this time. Without the backup there is no way back.
            File found = backupOnStick(usb, backupPath);
            if (found == null) {
                throw new Refused("the last install was interrupted and its backup is not on this drive; "
                        + "plug in the drive that holds " + new File(backupPath).getName());
            }
            backupPath = found.getAbsolutePath();
        }
        if (interrupted) {
            // What is on the unit now is half-copied; backing it up would replace a good backup with junk.
            log.warn("maps.backup", "previous install was interrupted, keeping its backup: "
                    + (backupPath.length() > 0 ? backupPath : oldKept ? slotDir(slot).getPath() : "none"));
        } else if (oldKept) {
            log.info("maps.backup", "no USB backup needed");
        } else if (backup && Files2.bytes(dst) > 0) {
            backupPath = backup(usb, dst);
        } else {
            log.warn("maps.backup", backup ? "no current maps to back up" : "skipped at the user's request");
        }

        stopNavi();
        remount(dst, true);
        try {
            saveState("installing", backupPath, slot, target);
            // The unit must not be left on half-copied maps, whatever happens from here.
            if (oldKept) writeSlot(slot);
            try {
                replace(src, m, dst, "maps.copy");
                finishTree(dst, code + "_" + stamp());
                if (oldKept) writeSlot(target);
            } catch (IOException e) {
                log.error("maps.copy", "failed: " + e.getMessage());
                recover(backupPath, oldKept, slot, target);
                throw e;
            } catch (RuntimeException e) {
                log.error("maps.copy", "failed: " + e);
                recover(backupPath, oldKept, slot, target);
                throw e;
            }
        } finally {
            remount(dst, false);
        }
        saveState("installed", backupPath, slot, target, stampOf(usb, code));
        clearNaviData();
        log.info("maps.done", code + " maps installed; restart the unit");
    }

    private void checkCar(Manifest m, boolean unknownCarAccepted) throws Refused {
        // A half-finished install has no NATION folder left to recognise.
        if (!interrupted() && !Car.knownMapLayout(env)) {
            throw new Refused("unknown map layout: the active maps have no DATA/NATION");
        }
        if (!env.run("pm", "path", Car.NAVI_APP).out.startsWith("package:")) {
            throw new Refused("navigation app " + Car.NAVI_APP + " is not installed");
        }
        List<String> unit = Car.codes(env);
        Car.Match match = Car.matchMaps(unit, m.cars);
        log.info("maps.check", "unit car " + unit + ", map set cars " + m.cars + ": " + match);
        if (match == Car.Match.NO) {
            throw new Refused("these maps are for " + m.cars + ", not for this car " + unit);
        }
        if (match == Car.Match.UNKNOWN && !unknownCarAccepted) {
            throw new Refused("cannot tell whether these maps fit this car; confirm in the wizard");
        }
    }

    public void restore(File usb) throws IOException {
        Properties p = state();
        String slot = p.getProperty("slot", ""), target = target(p);
        Manifest old = kept(p);
        if (old != null) {
            log.info("maps.restore", "the previous maps are still in " + slotDir(slot) + ", switching back to them");
            stopNavi();
            writeSlot(slot);
            saveState("restored", "", slot, target);
            clearNaviData();
            warnRegion(old);
            log.info("maps.done", "previous maps restored; restart the unit");
            return;
        }
        if (usb == null) throw new Refused("plug in the USB drive that holds the map backup");
        File dir = backupOnStick(usb, p.getProperty("backup", ""));
        if (dir == null) throw new Refused("no complete map backup on this USB drive");
        Manifest m = Manifest.read(new File(dir, Manifest.NAME));
        if (Car.match(Car.codes(env), m.cars) == Car.Match.NO) {
            throw new Refused("this backup is from another car " + m.cars);
        }
        log.info("maps.restore", "verifying backup " + dir);
        if (m.verify(new File(dir, "navi"), log, "maps.restore") > 0) throw new Refused("backup is damaged");
        File dst = slotDir(target), before = slotDir(slot);
        // If the maps came from the other slot and are still there, switching back is enough.
        boolean stillThere = !before.equals(dst) && before.isDirectory()
                && m.verify(before, log, "maps.restore") == 0;
        stopNavi();
        if (!stillThere) {
            long room = env.usableSpace(dst) + Files2.bytes(dst);
            if (room < m.bytes()) throw new Refused("not enough space to restore");
            remount(dst, true);
            try {
                saveState("installing", dir.getAbsolutePath(), slot, target);
                replace(new File(dir, "navi"), m, dst, "maps.restore");
                finishTree(dst, "restored_" + stamp());
            } finally {
                remount(dst, false);
            }
        }
        String use = stillThere ? slot : target;
        if (use.length() > 0) writeSlot(use);
        saveState("restored", dir.getAbsolutePath(), slot, target);
        clearNaviData();
        warnRegion(m);
        log.info("maps.done", "previous maps restored; restart the unit");
    }

    private void warnRegion(Manifest backup) {
        String code = Regions.mapCode(env.prop("ro.product.locale.region"));
        for (String rel : backup.files.keySet()) {
            String path = rel.startsWith("navi/") ? rel.substring(5) : rel;
            if (path.startsWith("DATA/NATION/" + code + "/")) return;
            // US and Canada share one map set.
            if ((code.equals("USA") || code.equals("CAN")) && path.startsWith("Data/Nation/NA/")) return;
        }
        log.warn("maps.restore", "these maps do not match the current region; also use "
                + "\"Undo region and language changes\"");
    }

    private File slotDir(String slot) {
        return "1".equals(slot) ? env.navi2 : env.navi;
    }

    /** The recorded backup if it is there (the stick may mount elsewhere now), else the newest one. */
    private File backupOnStick(File usb, String recorded) {
        File root = new File(usb, BACKUP_DIR);
        if (recorded.length() > 0) {
            File same = new File(root, new File(recorded).getName());
            if (new File(same, "COMPLETE").isFile()) return same;
            return null;
        }
        String[] names = root.list();
        if (names == null) return null;
        java.util.Arrays.sort(names);
        for (int i = names.length - 1; i >= 0; i--) {
            File d = new File(root, names[i]);
            if (new File(d, "COMPLETE").isFile()) return d;
        }
        return null;
    }

    private String backup(File usb, File maps) throws IOException {
        long bytes = Files2.bytes(maps);
        if (env.usableSpace(usb) < bytes + MARGIN) {
            throw new Refused("USB drive needs " + mb(bytes + MARGIN) + " MB free for the backup");
        }
        File dir = new File(usb, BACKUP_DIR + "/" + stamp());
        File dst = new File(dir, "navi");
        log.info("maps.backup", "copying " + mb(bytes) + " MB to " + dir);
        Manifest m = Manifest.empty("backup");
        m.cars.addAll(Car.codes(env));
        long seen = 0;
        int last = 0;
        for (String rel : Manifest.ignored(Files2.list(maps))) {
            if (rel.startsWith("lost+found/")) continue;
            File f = new File(maps, rel);
            m.put(rel, Files2.copy(f, new File(dst, rel)), f.length());
            seen += f.length();
            int pct = (int) (seen * 100 / Math.max(1, bytes));
            if (pct >= last + 5) {
                last = pct - pct % 5;
                log.info("maps.backup", "copied " + mb(seen) + " of " + mb(bytes) + " MB (" + pct + "%)");
            }
        }
        if (m.files.isEmpty()) return "";
        log.info("maps.backup", "checking the copy");
        m.write(new File(dir, Manifest.NAME));
        if (m.verify(dst, log, "maps.backup") > 0) throw new Refused("backup did not verify; nothing was changed");
        Files2.writeText(new File(dir, "COMPLETE"), "ok\n");
        log.info("maps.backup", "verified");
        return dir.getAbsolutePath();
    }

    private void replace(File src, Manifest m, File dst, String step) throws IOException {
        log.info(step, "removing current files from " + dst);
        Files2.clear(dst);
        int done = 0, last = 0;
        long total = Math.max(1, m.bytes()), seen = 0;
        for (Map.Entry<String, Manifest.Entry> e : m.files.entrySet()) {
            Files2.copy(new File(src, e.getKey()), new File(dst, e.getKey()));
            done++;
            seen += e.getValue().size;
            int pct = (int) (seen * 100 / total);
            if (pct >= last + 5) {
                last = pct - pct % 5;
                log.info(step, "copied " + done + "/" + m.files.size() + " files (" + pct + "%)");
            }
        }
        int bad = m.verify(dst, log, step);
        if (bad > 0) throw new IOException(bad + " files did not verify after copying");
        log.info(step, "all " + m.files.size() + " files verified");
    }

    private void recover(String backupPath, boolean oldKept, String slot, String target) throws IOException {
        if (oldKept) {
            writeSlot(slot);
            saveState("restored", backupPath, slot, target);
            log.warn("maps.rollback", "the unit is on the old maps in " + slotDir(slot) + ", which were not touched");
        } else {
            rollback(backupPath, slot, target);
        }
    }

    private void rollback(String backupPath, String slot, String target) throws IOException {
        if (backupPath.length() == 0) {
            log.error("maps.rollback", "no backup, maps are incomplete. Run the install again.");
            return;
        }
        File dir = new File(backupPath), dst = slotDir(target);
        try {
            replace(new File(dir, "navi"), Manifest.read(new File(dir, Manifest.NAME)), dst, "maps.rollback");
            finishTree(dst, "restored_" + stamp());
            saveState("restored", backupPath, slot, target);
            log.info("maps.rollback", "previous maps are back");
        } catch (IOException e) {
            log.error("maps.rollback", "failed: " + e.getMessage() + ". Keep the USB drive and use Restore.");
        }
    }

    private void finishTree(File dst, String id) throws IOException {
        Files2.writeText(new File(dst, "MAP_INSTALL_COMPLETE"), id + "\n");
        Files2.writeText(new File(dst, "ME_INSTALLED_ID"), id + "\n");
        check("maps.finish", env.run("chmod", "-R", "777", dst.getPath()));
        // The navigation app also looks for <navi>/navi. Restored maps can have that as a real folder.
        File inner = new File(dst, "navi");
        if (!inner.exists()) env.run("ln", "-s", dst.getPath(), inner.getPath());
        env.run("sync");
    }

    private void stopNavi() {
        log.info("maps.stop", "stopping navigation");
        env.run("am", "force-stop", "com.mnsoft.navi");
        env.run("am", "force-stop", "com.hkmc.navitest");
        env.run("am", "force-stop", "com.mnsoft.navipopupservice");
    }

    private void clearNaviData() {
        check("maps.finish", env.run("pm", "clear", "com.mnsoft.navi"));
        check("maps.finish", env.run("pm", "clear", "com.mnsoft.navipopupservice"));
    }

    private void remount(File dir, boolean rw) throws IOException {
        String mode = rw ? "rw" : "ro";
        Env.Result r = env.run("mount", "-o", "remount," + mode, dir.getPath());
        if (r.code != 0) r = env.run("mount", "-o", mode + ",remount", dir.getPath());
        if (r.code != 0) {
            // Some mount tools only remount when given the device as well.
            for (String line : env.run("cat", "/proc/mounts").out.split("\n")) {
                String[] f = line.split(" ");
                if (f.length > 1 && f[1].equals(dir.getPath())) {
                    r = env.run("mount", "-o", "remount," + mode, f[0], f[1]);
                }
            }
        }
        log.info("maps.mount", dir + " remount " + mode + " rc=" + r.code + " " + r.out.trim());
        if (rw) {
            File probe = new File(dir, ".rwtest");
            try {
                Files2.writeText(probe, "x");
            } catch (IOException e) {
                throw new Refused("cannot write to " + dir + ": " + e.getMessage());
            }
            probe.delete();
        }
    }

    private String readSlot() {
        try {
            return env.slotFile.isFile() ? Files2.readText(env.slotFile) : "";
        } catch (IOException e) {
            return "";
        }
    }

    private void writeSlot(String slot) throws IOException {
        String old = readSlot();
        if (slot.equals(old)) return;
        Files2.writeText(env.slotFile, slot);
        env.run("chmod", "666", env.slotFile.getPath());
        if (!slot.equals(readSlot())) throw new IOException("the map slot setting did not change");
        log.info("maps.slot", "map slot changed from '" + old + "' to '" + slot + "'");
    }

    private void check(String step, Env.Result r) {
        if (r.code != 0) log.warn(step, "command failed rc=" + r.code + " " + r.out.trim());
    }

    private static String stamp() {
        return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
    }

    private static long mb(long b) { return b / (1024 * 1024); }

    /**
     * Copies the manifest of each map set to dir, in the same layout. Android lets an app without the
     * storage permission enter the USB drive but not list or read it, so the wizard works from these copies.
     */
    static void copyManifests(File usb, File dir, Log log) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        Files2.clear(dir);
        dir.setReadable(true, false);
        dir.setExecutable(true, false);
        if (usb == null) return;
        for (String code : packs(usb)) {
            String rel = "maps/" + code + "/" + Manifest.NAME;
            File from = new File(usb, rel), to = new File(dir, rel);
            try {
                Files2.copy(from, to);
            } catch (IOException e) {
                log.error("probe", "cannot read " + from + ": " + e.getMessage());
                continue;
            }
            to.setLastModified(from.lastModified());
            to.setReadable(true, false);
            for (File d = to.getParentFile(); !d.equals(dir); d = d.getParentFile()) {
                d.setReadable(true, false);
                d.setExecutable(true, false);
            }
        }
    }

    /** Map codes with a map set on the stick, or in a folder of copied manifests. */
    public static List<String> packs(File usb) {
        List<String> out = new ArrayList<String>();
        String[] names = new File(usb, "maps").list();
        if (names != null) {
            for (String n : names) {
                if (new File(usb, "maps/" + n + "/" + Manifest.NAME).isFile()) out.add(n);
            }
        }
        java.util.Collections.sort(out);
        return out;
    }
}
