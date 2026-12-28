import com.gen5w.regionkit.core.*;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

/** Runs the installer against a fake head unit in a temp folder. Usage: CoreTest STICK_TEMPLATE */
public class CoreTest {
    static int checks;

    static class Unit extends Env {
        String region = "ME";
        long free = 1L << 40;
        String targetDir = "", product = "CN7N.USA.0000.V015";
        boolean naviApp = true;
        final List<String> commands = new ArrayList<String>();
        final File root;

        Unit(File root) throws IOException {
            this.root = root;
            navi = new File(root, "storage/navi");
            slotFile = new File(root, "oem_data/map_index.cfg");
            navi2 = new File(root, "storage/navi2");
            stateDir = new File(root, "state");
            logDir = new File(root, "logs");
            Files2.writeText(new File(navi, "DATA/NATION/KOR/old.db"), "korea maps");
            Files2.writeText(new File(navi, "BIN/old.bin"), "old");
            Files2.writeText(slotFile, "0");
        }

        @Override public Result run(String... c) {
            String line = String.join(" ", c);
            commands.add(line);
            if (line.startsWith("pm path ")) return new Result(0, naviApp ? "package:/system/app/n.apk\n" : "");
            return new Result(0, "");
        }
        @Override public String prop(String k) {
            if (k.equals("ro.product.locale.region")) return region;
            if (k.equals("ro.mobis.targetdir")) return targetDir;
            return k.equals("ro.build.product") ? product : "";
        }
        @Override public long usableSpace(File f) { return f.equals(navi) ? free : 1L << 40; }
    }

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    static File temp() throws IOException {
        File f = File.createTempFile("g5w", "");
        f.delete();
        f.mkdirs();
        return f;
    }

    static void copyTree(File from, File to) throws IOException {
        for (String p : Files2.list(from)) Files2.copy(new File(from, p), new File(to, p));
    }

    static int cli(Unit u, File usb, String... cmd) {
        List<String> a = new ArrayList<String>(Arrays.asList("t1", usb.getPath()));
        a.addAll(Arrays.asList(cmd));
        return Cli.run(u, a.toArray(new String[0]));
    }

    static String read(File f) throws IOException { return f.isFile() ? Files2.readText(f) : "<missing>"; }

    static Unit secondSlot() throws IOException {
        Unit u = new Unit(temp());
        Files2.writeText(new File(u.navi2, "DATA/NATION/KOR/active.db"), "active maps");
        Files2.writeText(new File(u.navi2, "BIN/active.bin"), "active");
        Files2.writeText(u.slotFile, "1");
        return u;
    }

    /** Which slot is written, which is used, and what happens on failure. */
    static void slots(File template) throws IOException {
        // Slot 0 in use and slot 1 free or holding old maps: slot 1 gets the new maps, slot 0 is the way back.
        File three = temp();
        copyTree(template, three);
        Unit c = new Unit(temp());
        Files2.writeText(new File(c.navi2, "DATA/NATION/KOR/stale.db"), "older maps");
        check(cli(c, three, "maps-install", "MES", "backup") == 0, "install into slot 1");
        check(read(c.slotFile).equals("1") && Arrays.toString(Car.mapCodes(c)).equals("[MES]"), "slot 1 in use");
        check(read(new File(c.navi, "DATA/NATION/KOR/old.db")).equals("korea maps"), "slot 0 untouched");
        check(!new File(three, "gen5w-backup").exists(), "no USB backup with two slots");
        check(cli(c, three, "maps-install", "MES", "backup") == 0 && read(c.slotFile).equals("1")
                && new File(c.navi, "DATA/NATION/KOR/old.db").isFile(), "reinstall keeps the originals in slot 0");
        check(cli(c, three, "maps-restore") == 0 && read(c.slotFile).equals("0"), "back on slot 0");
        // Power cut right after the switch, before the result was recorded.
        check(cli(c, three, "maps-install", "MES", "backup") == 0, "install again into slot 1");
        Files2.writeText(new File(c.stateDir, "maps.properties"), "status=installing\nbackup=\nslot=0\ntarget=1\n");
        check(cli(c, three, "maps-install", "MES", "backup") == 0 && read(c.slotFile).equals("1"), "retry after the switch");
        check(cli(c, three, "maps-restore") == 0 && read(c.slotFile).equals("0"), "still a way back");

        // A copy that fails: the unit stays on, or goes back to, the old slot.
        for (final boolean reinstall : new boolean[] {false, true}) {
            final File drive = temp();
            copyTree(template, drive);
            final boolean[] fail = {false};
            Unit bad2 = new Unit(temp()) {
                @Override public Result run(String... cmd) {
                    // Runs after the drive was verified and before the copy.
                    if (fail[0] && String.join(" ", cmd).equals("am force-stop com.mnsoft.navi")) {
                        new File(drive, "maps/MES/navi/DATA/NATION/MES/new.db").delete();
                    }
                    return super.run(cmd);
                }
            };
            bad2.navi2.mkdirs();
            if (reinstall) check(cli(bad2, drive, "maps-install", "MES", "backup") == 0, "first install");
            fail[0] = true;
            check(cli(bad2, drive, "maps-install", "MES", "backup") == 1, "failed copy is reported");
            check(read(bad2.slotFile).equals("0")
                    && read(new File(bad2.navi, "DATA/NATION/KOR/old.db")).equals("korea maps"), "on the old maps after a failure");
        }

        // The other slot is too small, or the slot setting is missing: USB backup and replace in place.
        Unit tight = new Unit(temp()) {
            @Override public long usableSpace(File f) { return f.equals(navi2) ? 1 : super.usableSpace(f); }
        };
        tight.navi2.mkdirs();
        check(cli(tight, three, "maps-install", "MES", "backup") == 0 && read(tight.slotFile).equals("0"), "in place");
        check(new File(three, "gen5w-backup").list().length == 1, "backed up to USB");
        Unit noSlot = new Unit(temp());
        noSlot.navi2.mkdirs();
        noSlot.slotFile.delete();
        check(cli(noSlot, three, "maps-install", "MES", "backup") == 0 && !noSlot.slotFile.exists(), "slot setting not invented");
        check(new File(noSlot.navi, "DATA/NATION/MES/new.db").isFile() && noSlot.navi2.list().length == 0, "slot 1 left alone");
        check(cli(noSlot, three, "maps-restore") == 0 && !noSlot.slotFile.exists()
                && new File(noSlot.navi, "DATA/NATION/KOR/old.db").isFile(), "restored in place");
    }

    public static void main(String[] args) throws Exception {
        File template = new File(args[0]);

        // Install, then restore.
        Unit u = new Unit(temp());
        File usb = temp();
        copyTree(template, usb);
        check(cli(u, usb, "maps-install", "MES", "backup") == 0, "install succeeds");
        check(read(new File(u.navi, "DATA/NATION/MES/new.db")).equals("middle east maps"), "new maps present");
        check(!new File(u.navi, "DATA/NATION/KOR").exists(), "old maps removed");
        check(new File(u.navi, "MAP_INSTALL_COMPLETE").isFile(), "marker written");
        check(read(u.slotFile).equals("0"), "slot stays 0");
        check(u.commands.contains("pm clear com.mnsoft.navi"), "navigation data cleared");
        check(new File(usb, "gen5w-logs/t1.log").isFile(), "log on USB");
        check(read(new File(usb, "gen5w-logs/t1.log")).contains("[maps.backup] copied "), "backup shows progress");
        check(cli(u, usb, "maps-restore") == 0, "restore succeeds");
        check(read(new File(u.navi, "DATA/NATION/KOR/old.db")).equals("korea maps"), "old maps back");
        check(read(u.slotFile).equals("0"), "slot after restore");

        // Every refusal must leave the unit untouched.
        u = new Unit(temp());
        u.region = "KR";
        check(cli(u, usb, "maps-install", "MES", "backup") == 3, "region mismatch refused");
        u.region = "ME";
        u.free = 0;
        check(cli(u, usb, "maps-install", "MES", "backup") == 3, "no space refused");
        u.free = 1L << 40;
        check(cli(u, usb, "maps-install", "../x", "backup") == 3, "bad code refused");
        File bad = temp();
        copyTree(template, bad);
        Files2.writeText(new File(bad, "maps/MES/navi/BIN/new.bin"), "tampered");
        check(cli(u, bad, "maps-install", "MES", "backup") == 3, "bad checksum refused");
        check(read(new File(u.navi, "DATA/NATION/KOR/old.db")).equals("korea maps"), "untouched after refusals");
        check(!u.commands.toString().contains("remount"), "never remounted");

        // A failed copy puts the old maps back.
        final File source = temp();
        copyTree(template, source);
        Unit f = new Unit(temp()) {
            int verifies;
            @Override public Result run(String... c) {
                Result r = super.run(c);
                if (String.join(" ", c).contains("navipopupservice") && c[0].equals("am")) {
                    try {
                        // The stick changes after the preflight check, so the copy cannot verify.
                        Files2.writeText(new File(source, "maps/MES/navi/BIN/new.bin"), "bitrot");
                    } catch (IOException e) { throw new RuntimeException(e); }
                }
                return r;
            }
        };
        check(cli(f, source, "maps-install", "MES", "backup") == 1, "bad copy fails");
        check(read(new File(f.navi, "DATA/NATION/KOR/old.db")).equals("korea maps"), "rolled back");
        check(read(f.slotFile).equals("0"), "slot unchanged after rollback");

        // After a power cut the good backup is kept, not replaced by the half-copied maps.
        Unit p = new Unit(temp());
        File s = temp();
        copyTree(template, s);
        check(cli(p, s, "maps-install", "MES", "backup") == 0, "first install");
        File state = new File(p.stateDir, "maps.properties");
        Files2.writeText(state, read(state).replace("status=installed", "status=installing"));
        Files2.writeText(new File(p.navi, "DATA/NATION/MES/new.db"), "half");
        int backups = new File(s, "gen5w-backup").list().length;
        Thread.sleep(1100);
        check(cli(p, s, "maps-install", "MES", "backup") == 0, "retry succeeds");
        check(new File(s, "gen5w-backup").list().length == backups, "no new backup on retry");
        check(cli(p, s, "maps-restore") == 0, "restore after retry");
        check(read(new File(p.navi, "DATA/NATION/KOR/old.db")).equals("korea maps"), "original maps back");

        // Which car this is.
        Unit k = new Unit(temp());
        check(Car.codes(k).toString().equals("[CN7N]"), "car from firmware when targetdir absent");
        k.targetDir = "/system/onebin/lx2pe_us";
        k.product = "LX2_PE.USA.S5W_M.V001";
        check(Car.codes(k).toString().equals("[LX2PE]"), "LX2_PE and lx2pe are one car");
        k.targetDir = "/system/onebin/cn7n23_us";
        k.product = "CN7N.USA";
        check(Car.codes(k).toString().equals("[CN7N23, CN7N]"), "car folder and firmware codes");
        check(Car.support(k, true) == Car.Support.VERIFIED, "verified");
        k.targetDir = "";
        k.product = "NEEV.USA";
        check(Car.support(k, true) == Car.Support.UNTESTED, "untested");
        check(Car.support(k, false) == Car.Support.BLOCKED, "blocked without navigation app");

        // Wrong-car and unknown-layout guards, all before anything changes.
        File cars = temp();
        copyTree(template, cars);
        File manifest = new File(cars, "maps/MES/manifest.tsv");
        String original = read(manifest).replace("# cars=CN7N\n", "");
        Files2.writeText(manifest, original.replace("# region=MES", "# region=MES\n# cars=NEEV,NEEV23") + "\n");
        Unit w = new Unit(temp());
        check(cli(w, cars, "maps-install", "MES", "backup", "unknown-ok") == 3, "wrong car refused");
        Files2.writeText(manifest, original + "\n");
        check(cli(w, cars, "maps-install", "MES", "backup") == 3, "unknown car needs confirmation");
        w.naviApp = false;
        check(cli(w, cars, "maps-install", "MES", "backup", "unknown-ok") == 3, "missing navigation app refused");
        w.naviApp = true;
        check(new File(w.navi, "DATA/NATION/KOR").renameTo(new File(w.navi, "DATA/elsewhere")), "setup");
        check(cli(w, cars, "maps-install", "MES", "backup", "unknown-ok") == 3, "missing NATION refused");
        check(!w.commands.toString().contains("remount"), "guards never remount");
        check(new File(w.navi, "BIN/old.bin").isFile(), "guards leave maps alone");
        Files2.writeText(new File(w.stateDir, "maps.properties"), "status=installing\n");
        check(cli(w, cars, "maps-install", "MES", "backup", "unknown-ok") == 0, "interrupted install resumes");

        // Unit running from the second partition: its maps are the ones backed up, and it is never written.
        File two = temp();
        copyTree(template, two);
        Unit b = secondSlot();
        check(cli(b, two, "maps-install", "MES", "backup") == 0, "install from slot 1");
        check(!new File(two, "gen5w-backup").exists(), "no USB backup when the old maps stay in the car");
        check(read(new File(b.navi2, "DATA/NATION/KOR/active.db")).equals("active maps"), "slot 2 untouched");
        check(read(b.slotFile).equals("0"), "switched to new maps");
        b.commands.clear();
        check(cli(b, two, "maps-restore") == 0, "restore to slot 1");
        check(read(b.slotFile).equals("1"), "back on slot 1");
        check(!b.commands.toString().contains("remount"), "switching back copies nothing");
        // Installing twice keeps the way back to the originals, also after a failed copy or a power cut.
        check(cli(b, two, "maps-install", "MES", "backup") == 0, "install again");
        check(cli(b, two, "maps-install", "MES", "backup") == 0, "install over the new maps");
        check(!new File(two, "gen5w-backup").exists() && read(b.slotFile).equals("0"), "still no USB backup");
        File props = new File(b.stateDir, "maps.properties");
        Files2.writeText(props, "status=installing\nbackup=\nslot=1\n");
        Files2.writeText(b.slotFile, "1");
        Files2.clear(b.navi);
        check(cli(b, two, "maps-install", "MES", "backup") == 0, "interrupted install resumes without a backup");
        check(read(new File(b.navi, "DATA/NATION/MES/new.db")).equals("middle east maps"), "resumed maps present");
        check(Cli.run(b, new String[] {"t1", "-", "maps-restore"}) == 0, "restore needs no drive");
        check(read(b.slotFile).equals("1"), "originals in use again");
        check(cli(b, two, "maps-install", "MES", "backup") == 0, "install once more");
        Files2.writeText(new File(b.navi2, "DATA/NATION/KOR/active.db"), "overwritten by an update");
        check(cli(b, two, "maps-restore") == 3 && read(b.slotFile).equals("0"), "changed originals are not switched to");
        check(cli(b, two, "maps-install", "MES", "backup") == 0 && new File(two, "gen5w-backup").list().length == 1,
                "with the originals gone the USB backup is made");
        Files2.writeText(b.slotFile, "7");
        check(cli(b, two, "maps-install", "MES", "backup") == 3, "unknown slot refused");

        slots(template);

        // CN7NPE: maps one folder down in the second slot, first slot empty but for a link to itself.
        File peUsb = temp();
        copyTree(template, peUsb);
        File peManifest = new File(peUsb, "maps/MES/manifest.tsv");
        Files2.writeText(peManifest, read(peManifest).replace("# cars=CN7N", "# cars=CN7NPE") + "\n");
        Unit pe = new Unit(temp());
        pe.targetDir = "/system/onebin/cn7npe_kr";
        pe.product = "CN7NPE.KOR.0000.V039.001.260902";
        Files2.clear(pe.navi);
        java.nio.file.Files.createSymbolicLink(new File(pe.navi, "navi").toPath(), pe.navi.toPath());
        check(!Car.knownMapLayout(pe), "empty slot has no maps");
        Files2.writeText(new File(pe.navi2, "navi/DATA/NATION/KOR/active.db"), "active maps");
        Files2.writeText(new File(pe.navi2, "navi/BIN/active.bin"), "active");
        Files2.writeText(new File(pe.navi2, "BIN.md5"), "sums");
        Files2.writeText(pe.slotFile, "1");
        check(Arrays.toString(Car.mapCodes(pe)).equals("[KOR]"), "maps found one folder down");
        check(Car.support(pe, true) == Car.Support.VERIFIED, "PE is verified");
        check(cli(pe, peUsb, "probe") == 0, "probe runs on PE");

        // The wizard cannot read the drive itself, so the probe hands it the manifests.
        File copies = temp();
        Files2.writeText(new File(copies, "maps/USA/manifest.tsv"), "left from another drive");
        check(cli(pe, peUsb, "probe", copies.getPath()) == 0, "probe copies manifests");
        check(MapInstaller.packs(copies).equals(MapInstaller.packs(peUsb))
                && MapInstaller.packs(copies).equals(Arrays.asList("MES")), "wizard sees the drive's map sets");
        File onDrive = new File(peUsb, "maps/MES/manifest.tsv"), copied = new File(copies, "maps/MES/manifest.tsv");
        check(read(copied).equals(read(onDrive)) && copied.lastModified() == onDrive.lastModified(),
                "copied manifest is the same");
        // Another process holds the lock: a plain answer, nothing touched, and the first job stays visible.
        check(Cli.jobLog(pe) == null, "no job yet");
        check(cli(pe, peUsb, "maps-status") == 0, "nothing running");
        java.io.RandomAccessFile lock = new java.io.RandomAccessFile(new File(pe.stateDir, "maps.lock"), "rw");
        lock.getChannel().lock();
        check(cli(pe, peUsb, "maps-install", "MES", "backup") == Cli.BUSY, "second install is refused as busy");
        check(cli(pe, peUsb, "maps-status") == Cli.BUSY, "status says busy");
        check(!new File(peUsb, "gen5w-backup").exists() && Cli.jobLog(pe) == null, "busy changes nothing");
        lock.close();
        check(Cli.heldElsewhere(new IOException("fcntl failed: EAGAIN (Try again)")), "Android's held lock error");
        check(!Cli.heldElsewhere(new IOException("open failed: EROFS")), "other errors stay errors");
        check(!new MapInstaller(pe, new Log()).installed(copies, "MES"), "not installed yet");
        check(cli(pe, peUsb, "maps-install", "MES", "backup") == 0, "PE install");
        check(new MapInstaller(pe, new Log()).installed(copies, "MES"), "not offered again");
        String jobText = read(Cli.jobLog(pe));
        check(Boolean.TRUE.equals(Cli.outcome(jobText)), "job log says it worked");
        check(Cli.outcome(jobText.substring(0, jobText.lastIndexOf("[end]"))) == null, "job log without an end is running");
        check(Boolean.FALSE.equals(Cli.outcome("[start] probe\nx [INFO] [end] probe OK\nx [INFO] [start] maps-install\n"
                + "x [ERROR] [end] failed: x")), "failed job");
        check(jobText.contains("not touched; no USB backup needed"), "log says why there is no backup");
        check(read(new File(pe.navi, "DATA/NATION/MES/new.db")).equals("middle east maps"), "PE new maps in slot 0");
        check(read(new File(pe.navi2, "navi/DATA/NATION/KOR/active.db")).equals("active maps"), "PE old maps untouched");
        check(read(pe.slotFile).equals("0"), "PE switched to new maps");
        check(cli(pe, peUsb, "maps-restore") == 0, "PE restore");
        check(read(pe.slotFile).equals("1"), "PE back on its own maps");
        // A USB backup from before 0.4.3, with the old slot gone: the nested folder comes back as a real folder.
        File old = new File(peUsb, "gen5w-backup/20260101-000000");
        Manifest om = Manifest.empty("backup");
        om.cars.add("CN7NPE");
        for (String rel : Files2.list(pe.navi2)) {
            File from = new File(pe.navi2, rel);
            om.put(rel, Files2.copy(from, new File(old, "navi/" + rel)), from.length());
        }
        om.write(new File(old, "manifest.tsv"));
        Files2.writeText(new File(old, "COMPLETE"), "ok");
        Files2.writeText(new File(pe.stateDir, "maps.properties"),
                "status=installed\nbackup=" + old.getPath() + "\nslot=1\n");
        Files2.clear(pe.navi2);
        pe.commands.clear();
        check(cli(pe, peUsb, "maps-restore") == 0, "PE restore from the drive");
        check(Arrays.toString(Car.mapCodes(pe)).equals("[KOR]"), "PE restored maps are found");
        check(!pe.commands.toString().contains("ln, -s") && !pe.commands.toString().contains("ln -s"),
                "no link over a real folder");

        // CN7N23 with its original US maps: Data/Nation in slot 0, one folder down, as in Hyundai's US update.
        File us = temp();
        copyTree(template, us);
        Unit n23 = new Unit(temp());
        n23.targetDir = "/system/onebin/cn7n23_us";
        n23.product = "CN7N23.USA.0000.V016.010.260903";
        Files2.clear(n23.navi);
        n23.navi2.mkdirs();
        Files2.writeText(new File(n23.navi, "navi/Data/Common/readme.txt"), "x");
        check(!Car.knownMapLayout(n23), "no nation folder, unknown layout");
        Files2.writeText(new File(n23.navi, "navi/Data/Nation/NA/Map/VIT_NA.hafp"), "us maps");
        Files2.writeText(new File(n23.navi, "navi/BIN/active.bin"), "active");
        check(Arrays.toString(Car.mapCodes(n23)).equals("[NA]"), "US maps are recognised");
        check(Car.support(n23, true) == Car.Support.VERIFIED, "map install is on, CN7N23 is verified");
        check(cli(n23, us, "maps-install", "MES", "backup") == 0, "CN7N maps install on CN7N23");
        check(read(n23.slotFile).equals("1") && Arrays.toString(Car.mapCodes(n23)).equals("[MES]"), "new maps in use");
        check(read(new File(n23.navi, "navi/Data/Nation/NA/Map/VIT_NA.hafp")).equals("us maps"), "US maps untouched");
        n23.region = "US";
        check(cli(n23, us, "maps-restore") == 0 && Arrays.toString(Car.mapCodes(n23)).equals("[NA]"), "US maps back");
        check(!read(new File(n23.logDir, "t1.log")).contains("do not match the current region"), "US maps suit region US");
        List<String> u23 = Arrays.asList("CN7N23");
        check(Car.matchMaps(u23, Arrays.asList("CN7NPE")) == Car.Match.YES, "CN7NPE sets hold the same maps");
        check(Car.matchMaps(u23, Arrays.asList("NX4")) == Car.Match.NO, "another car's maps are still refused");
        check(Car.matchMaps(Arrays.asList("NX423"), Arrays.asList("NX4")) == Car.Match.NO, "no guessing for other cars");
        check(Car.match(u23, Arrays.asList("CN7NPE")) == Car.Match.NO, "backups need the same car");

        // Kona N with the US maps in slot 1 and slot 0 empty, as in the log of a real one.
        File elantra = temp();
        copyTree(template, elantra);
        Unit kona = new Unit(temp());
        kona.targetDir = "/system/onebin/osnpe_us";
        kona.product = "OSNPE.USA.0000.V016.010.260903";
        Files2.clear(kona.navi);
        Files2.writeText(new File(kona.navi2, "navi/Data/Nation/NA/Map/VIT_NA.hafp"), "us maps");
        Files2.writeText(new File(kona.navi2, "navi/BIN/active.bin"), "active");
        Files2.writeText(kona.slotFile, "1");
        check(Car.support(kona, true) == Car.Support.UNTESTED, "Kona: map install is on, as untested");
        check(cli(kona, elantra, "maps-install", "MES", "backup") == 0, "CN7N maps install on a Kona N");
        check(read(kona.slotFile).equals("0") && Arrays.toString(Car.mapCodes(kona)).equals("[MES]"), "Kona: new maps in use");
        check(read(new File(kona.navi2, "navi/Data/Nation/NA/Map/VIT_NA.hafp")).equals("us maps"), "Kona: US maps untouched");
        for (String[] pair : new String[][] {{"OS_PE23", "OS_PE"}, {"OSNPE23", "OSNPE"}, {"OSPEEV23", "OSPEEV"},
                {"OSHEV", "OS_H_PE"}, {"OSEV", "CN7N"}}) {
            check(Car.matchMaps(Arrays.asList(Car.normalise(pair[0])), Arrays.asList(pair[1])) == Car.Match.YES,
                    pair[0] + " takes maps for " + pair[1]);
        }
        check(Car.matchMaps(Arrays.asList("OSNPE"), Arrays.asList("NX4")) == Car.Match.NO, "Kona: other maps refused");
        check(Car.matchMaps(Arrays.asList("OS19"), Arrays.asList("OSPE")) == Car.Match.NO, "older Kona system refused");

        // A backup from another car is never restored.
        Unit other = new Unit(temp());
        other.product = "NEEV.USA";
        check(cli(other, two, "maps-restore") == 3, "other car's backup refused");

        // After an interrupted install, a drive without that backup is refused.
        Unit cut = new Unit(temp());
        Files2.writeText(new File(cut.stateDir, "maps.properties"),
                "status=installing\nbackup=/gone/gen5w-backup/19990101-000000\nslot=0\n");
        check(cli(cut, two, "maps-install", "MES", "backup") == 3, "missing backup refused");

        // Locale package.
        String d = LocalePackage.descriptor("ME", Arrays.asList("ko_KR", "ar_EG", "ko_KR"), new Date(0));
        check(d.contains("value=ME\n") && d.contains("value=ko_KR,ar_EG\n"), "props written");
        check(d.matches("(?s).*package-version=1\\.\\d{8}\\.\\d{6}\n.*"), "numeric version");
        try {
            LocalePackage.descriptor("ME\nvalue=x", Arrays.asList("ar_EG"), new Date());
            check(false, "injection refused");
        } catch (IllegalArgumentException e) { check(true, ""); }
        try {
            List<String> many = new ArrayList<String>();
            for (char c = 'a'; c <= 'z'; c++) many.add("a" + c + "_XX");
            LocalePackage.languageList(many);
            check(false, "long list refused");
        } catch (IllegalArgumentException e) { check(true, ""); }

        System.out.println("OK " + checks + " checks");
    }
}
