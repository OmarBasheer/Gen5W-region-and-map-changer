package com.gen5w.regionkit.core;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;

/** Everything that touches the head unit. Tests override the paths and commands. */
public class Env {
    public File navi = new File("/storage/navi");
    public File navi2 = new File("/storage/navi2");
    public File onebin = new File("/system/onebin");
    public File slotFile = new File("/oem_data/map_index.cfg");
    public File stateDir = new File("/data/nemesis/gen5w.regionkit");
    public File logDir = new File("/data/nemesis/logs/gen5w.regionkit");

    public static final class Result {
        public final int code;
        public final String out;
        public Result(int code, String out) { this.code = code; this.out = out; }
    }

    public Result run(String... cmd) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            p.getOutputStream().close();
            String out = slurp(p.getInputStream());
            return new Result(p.waitFor(), out);
        } catch (IOException e) {
            return new Result(127, String.valueOf(e.getMessage()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(130, "interrupted");
        }
    }

    public String prop(String key) {
        Result r = run("getprop", key);
        return r.code == 0 ? r.out.trim() : "";
    }

    public long usableSpace(File f) { return f.getUsableSpace(); }

    static String slurp(InputStream in) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        StringBuilder b = new StringBuilder();
        for (String l; (l = r.readLine()) != null; ) b.append(l).append('\n');
        r.close();
        return b.toString();
    }
}
