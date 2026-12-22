package com.gen5w.regionkit.core;

import java.io.File;
import java.io.IOException;

/** Switches the language in use now, remembering the first previous value for undo. */
public final class Language {
    private static final String[] KEYS = {"language_type_dr1", "language_type_dr2", "language_type"};

    private final Env env;
    private final Log log;

    public Language(Env env, Log log) {
        this.env = env;
        this.log = log;
    }

    private File saved() { return new File(env.stateDir, "language.previous"); }

    public void set(String locale) throws IOException {
        if (!locale.matches("[a-z]{2,3}_[A-Z]{2}")) throw new IOException("bad language " + locale);
        if (!saved().isFile()) {
            StringBuilder b = new StringBuilder();
            for (String k : KEYS) b.append(k).append('=').append(env.run("settings", "get", "system", k).out.trim()).append('\n');
            b.append("persist.sys.language=").append(env.prop("persist.sys.language")).append('\n');
            b.append("persist.sys.country=").append(env.prop("persist.sys.country")).append('\n');
            Files2.writeText(saved(), b.toString());
            log.info("lang.save", "previous values: " + b.toString().replace('\n', ' '));
        }
        apply(locale);
    }

    private void apply(String locale) {
        String[] p = locale.split("_");
        for (String k : KEYS) run("settings", "put", "system", k, locale);
        run("setprop", "persist.sys.language", p[0]);
        run("setprop", "persist.sys.country", p[1]);
        notifyChange();
        log.info("lang.set", "current language is " + locale);
    }

    public void undo() throws IOException {
        if (!saved().isFile()) {
            log.info("lang.undo", "nothing to restore");
            return;
        }
        for (String line : Files2.lines(saved())) {
            String[] kv = line.split("=", 2);
            if (kv.length != 2 || kv[1].length() == 0 || kv[1].equals("null")) continue;
            if (kv[0].startsWith("persist.")) run("setprop", kv[0], kv[1]);
            else run("settings", "put", "system", kv[0], kv[1]);
        }
        notifyChange();
        saved().delete();
        log.info("lang.undo", "previous language restored");
    }

    private void notifyChange() {
        run("settings", "put", "system", "settings.locale.change", "1");
        run("am", "broadcast", "-a", "android.intent.action.LOCALE_CHANGED");
    }

    private void run(String... cmd) {
        Env.Result r = env.run(cmd);
        if (r.code != 0) log.warn("lang", cmd[0] + " failed rc=" + r.code + " " + r.out.trim());
    }
}
