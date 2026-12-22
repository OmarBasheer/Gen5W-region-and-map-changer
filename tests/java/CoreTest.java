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
        final List<String> commands = new ArrayList<String>();
        final File root;

        Unit(File root) throws IOException {
            this.root = root;
            navi = new File(root, "storage/navi");
            slotFile = new File(root, "oem_data/map_index.cfg");
            stateDir = new File(root, "state");
            logDir = new File(root, "logs");
            Files2.writeText(new File(navi, "DATA/NATION/KOR/old.db"), "korea maps");
            Files2.writeText(new File(navi, "BIN/old.bin"), "old");
            Files2.writeText(slotFile, "1");
        }

        @Override public Result run(String... c) {
            String line = String.join(" ", c);
            commands.add(line);
            return new Result(0, "");
        }
        @Override public String prop(String k) { return k.equals("ro.product.locale.region") ? region : ""; }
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
        check(read(u.slotFile).equals("0"), "slot switched");
        check(u.commands.contains("pm clear com.mnsoft.navi"), "navigation data cleared");
        check(new File(usb, "gen5w-logs/t1.log").isFile(), "log on USB");
        check(cli(u, usb, "maps-restore") == 0, "restore succeeds");
        check(read(new File(u.navi, "DATA/NATION/KOR/old.db")).equals("korea maps"), "old maps back");
        check(read(u.slotFile).equals("1"), "slot back");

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
        check(read(f.slotFile).equals("1"), "slot unchanged after rollback");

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
