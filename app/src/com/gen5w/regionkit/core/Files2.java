package com.gen5w.regionkit.core;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** File helpers for Android 4.4 (no java.nio.file). Symlinks are never followed. */
public final class Files2 {
    private Files2() {}

    public static boolean isLink(File f) throws IOException {
        File parent = f.getAbsoluteFile().getParentFile();
        File c = parent == null ? f : new File(parent.getCanonicalFile(), f.getName());
        return !c.getCanonicalFile().equals(c.getAbsoluteFile());
    }

    /** Regular files under root, as sorted relative paths with '/' separators. */
    public static List<String> list(File root) throws IOException {
        List<String> out = new ArrayList<String>();
        walk(root, "", out);
        return out;
    }

    private static void walk(File dir, String prefix, List<String> out) throws IOException {
        String[] names = dir.list();
        if (names == null) throw new IOException("cannot read folder " + dir);
        Arrays.sort(names);
        for (String n : names) {
            File f = new File(dir, n);
            if (isLink(f)) continue;
            if (f.isDirectory()) walk(f, prefix + n + "/", out);
            else out.add(prefix + n);
        }
    }

    public static long bytes(File root) throws IOException {
        long total = 0;
        for (String p : list(root)) total += new File(root, p).length();
        return total;
    }

    /** Copies src to dst, syncs it, and returns the md5 of the bytes read from src. */
    public static String copy(File src, File dst) throws IOException {
        File dir = dst.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        InputStream in = new FileInputStream(src);
        try {
            FileOutputStream out = new FileOutputStream(dst);
            try {
                String md5 = pump(in, out);
                out.getFD().sync();
                return md5;
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }

    public static String md5(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            return pump(in, null);
        } finally {
            in.close();
        }
    }

    private static String pump(InputStream in, OutputStream out) throws IOException {
        MessageDigest d;
        try {
            d = MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("no MD5");
        }
        byte[] buf = new byte[256 * 1024];
        for (int n; (n = in.read(buf)) > 0; ) {
            d.update(buf, 0, n);
            if (out != null) out.write(buf, 0, n);
        }
        StringBuilder s = new StringBuilder();
        for (byte b : d.digest()) s.append(String.format("%02x", b & 0xff));
        return s.toString();
    }

    /** Removes everything inside dir but keeps dir itself. */
    public static void clear(File dir) throws IOException {
        File[] kids = dir.listFiles();
        if (kids == null) throw new IOException("cannot read folder " + dir);
        for (File f : kids) {
            // ext4 creates lost+found; it belongs to the filesystem, not the maps.
            if (f.getName().equals("lost+found")) continue;
            delete(f);
        }
    }

    private static void delete(File f) throws IOException {
        if (!isLink(f) && f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids == null) throw new IOException("cannot read folder " + f);
            for (File k : kids) delete(k);
        }
        if (!f.delete()) throw new IOException("cannot delete " + f);
    }

    public static String readText(File f) throws IOException {
        return Env.slurp(new FileInputStream(f)).trim();
    }

    public static void writeText(File f, String text) throws IOException {
        File dir = f.getAbsoluteFile().getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(text.getBytes("UTF-8"));
            out.getFD().sync();
        } finally {
            out.close();
        }
    }

    public static List<String> lines(File f) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
        try {
            List<String> out = new ArrayList<String>();
            for (String l; (l = r.readLine()) != null; ) out.add(l);
            return out;
        } finally {
            r.close();
        }
    }
}
