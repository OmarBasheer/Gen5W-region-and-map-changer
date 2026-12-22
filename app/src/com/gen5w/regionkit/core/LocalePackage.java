package com.gen5w.regionkit.core;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Builds gen5w.locale.zip: a LivePatch package holding only [prop.N] sections. */
public final class LocalePackage {
    private LocalePackage() {}

    public static final String ID = "gen5w.locale";
    private static final int PROP_MAX = 91;

    public static String languageList(List<String> langs) {
        Set<String> set = new LinkedHashSet<String>(langs);
        if (set.isEmpty()) throw new IllegalArgumentException("choose at least one language");
        StringBuilder b = new StringBuilder();
        for (String l : set) {
            if (!l.matches("[a-z]{2,3}_[A-Z]{2}")) throw new IllegalArgumentException("bad language " + l);
            if (b.length() > 0) b.append(',');
            b.append(l);
        }
        if (b.length() > PROP_MAX) {
            throw new IllegalArgumentException("too many languages: the list is limited to " + PROP_MAX + " characters");
        }
        return b.toString();
    }

    public static String descriptor(String region, List<String> langs, Date now) {
        if (!region.matches("[A-Z]{2,3}")) throw new IllegalArgumentException("bad region '" + region + "'");
        String version = "1." + new SimpleDateFormat("yyyyMMdd.HHmmss", Locale.US).format(now);
        return "[nemesis]\n"
                + "version=1.2\n"
                + "id=" + ID + "\n"
                + "name=Gen5W Region and Languages\n"
                + "type=application\n"
                + "package-version=" + version + "\n"
                + "short-desc=\"Region " + region + " and chosen languages\"\n"
                + "depends=\"!arabic.full,!arabic.ui\"\n"
                + "\n[prop.1]\nkey=ro.product.locale.region\nvalue=" + region + "\n"
                + "\n[prop.2]\nkey=persist.sys.language_list\nvalue=" + languageList(langs) + "\n";
    }

    public static void write(File zip, String descriptor) throws IOException {
        ZipOutputStream z = new ZipOutputStream(new FileOutputStream(zip));
        try {
            z.putNextEntry(new ZipEntry("NEMESIS.data"));
            z.write(descriptor.getBytes("UTF-8"));
            z.closeEntry();
        } finally {
            z.close();
        }
        zip.setReadable(true, false);
    }
}
