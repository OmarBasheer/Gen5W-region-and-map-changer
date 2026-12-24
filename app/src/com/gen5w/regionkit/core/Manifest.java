package com.gen5w.regionkit.core;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Checksum list of a map set. Format, one entry per line:
 * "# region=MES" then "md5 TAB size TAB relative/path".
 */
public final class Manifest {
    public static final String NAME = "manifest.tsv";

    public static final class Entry {
        public final String md5;
        public final long size;
        Entry(String md5, long size) { this.md5 = md5; this.size = size; }
    }

    public final String region;
    public final Map<String, Entry> files;
    /** Car codes the map set was made for; empty when the PC tool could not know. */
    public final List<String> cars = new ArrayList<String>();

    Manifest(String region, Map<String, Entry> files) {
        this.region = region;
        this.files = files;
    }

    public long bytes() {
        long t = 0;
        for (Entry e : files.values()) t += e.size;
        return t;
    }

    public static Manifest read(File f) throws IOException {
        String region = "";
        List<String> cars = new ArrayList<String>();
        Map<String, Entry> files = new LinkedHashMap<String, Entry>();
        for (String line : Files2.lines(f)) {
            if (line.startsWith("# region=")) region = line.substring(9).trim();
            if (line.startsWith("# cars=")) {
                for (String c : line.substring(7).split(",")) if (c.trim().length() > 0) cars.add(c.trim());
            }
            if (line.startsWith("#") || line.length() == 0) continue;
            String[] p = line.split("\t", 3);
            if (p.length != 3 || !safe(p[2])) throw new IOException("bad manifest line: " + line);
            try {
                files.put(p[2], new Entry(p[0], Long.parseLong(p[1])));
            } catch (NumberFormatException e) {
                throw new IOException("bad size in manifest line: " + line);
            }
        }
        if (files.isEmpty()) throw new IOException("manifest lists no files: " + f);
        Manifest m = new Manifest(region, files);
        m.cars.addAll(cars);
        return m;
    }

    static boolean safe(String rel) {
        if (rel.length() == 0 || rel.startsWith("/")) return false;
        for (String part : rel.split("/", -1)) {
            if (part.length() == 0 || part.equals(".") || part.equals("..")) return false;
        }
        return true;
    }

    public void write(File f) throws IOException {
        StringBuilder b = new StringBuilder("# region=" + region + "\n");
        if (!cars.isEmpty()) {
            b.append("# cars=");
            for (int i = 0; i < cars.size(); i++) b.append(i > 0 ? "," : "").append(cars.get(i));
            b.append('\n');
        }
        for (Map.Entry<String, Entry> e : files.entrySet()) {
            b.append(e.getValue().md5).append('\t').append(e.getValue().size)
                    .append('\t').append(e.getKey()).append('\n');
        }
        Files2.writeText(f, b.toString());
    }

    /** Checks every listed file under root. Returns the number of bad or missing files. */
    public int verify(File root, Log log, String step) throws IOException {
        int bad = 0, done = 0, last = 0;
        long total = Math.max(1, bytes()), seen = 0;
        for (Map.Entry<String, Entry> e : files.entrySet()) {
            File f = new File(root, e.getKey());
            Entry want = e.getValue();
            if (!f.isFile()) {
                log.error(step, "missing " + e.getKey());
                bad++;
            } else if (f.length() != want.size || !Files2.md5(f).equals(want.md5)) {
                log.error(step, "checksum mismatch " + e.getKey());
                bad++;
            }
            done++;
            seen += want.size;
            int pct = (int) (seen * 100 / total);
            if (pct >= last + 10) {
                last = pct - pct % 10;
                log.info(step, "checked " + done + "/" + files.size() + " files (" + pct + "%)");
            }
        }
        return bad;
    }

    /** Quick check without reading the files: how many are missing or have another size. */
    public int changed(File root) {
        int bad = 0;
        for (Map.Entry<String, Entry> e : files.entrySet()) {
            File f = new File(root, e.getKey());
            if (!f.isFile() || f.length() != e.getValue().size) bad++;
        }
        return bad;
    }

    public static Manifest empty(String region) {
        return new Manifest(region, new LinkedHashMap<String, Entry>());
    }

    public void put(String rel, String md5, long size) {
        files.put(rel, new Entry(md5, size));
    }

    static List<String> ignored(List<String> paths) {
        paths.remove("MAP_INSTALL_COMPLETE");
        paths.remove("ME_INSTALLED_ID");
        return paths;
    }
}
