package com.gen5w.regionkit.core;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Appends "time [LEVEL] [step] message" lines to every sink, and to stdout. */
public final class Log {
    private final List<File> sinks = new ArrayList<File>();

    public Log(File... files) {
        for (File f : files) add(f);
    }

    public synchronized void add(File f) {
        if (f == null) return;
        File dir = f.getAbsoluteFile().getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) return;
        dir.setReadable(true, false);
        dir.setExecutable(true, false);
        sinks.add(f);
    }

    public void info(String step, String msg) { write("INFO", step, msg); }
    public void warn(String step, String msg) { write("WARN", step, msg); }
    public void error(String step, String msg) { write("ERROR", step, msg); }

    private synchronized void write(String level, String step, String msg) {
        String line = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())
                + " [" + level + "] [" + step + "] " + msg + "\n";
        System.out.print(line);
        for (File f : sinks) {
            // Opened and synced per line so the log survives a power cut or a pulled stick.
            try {
                FileOutputStream out = new FileOutputStream(f, true);
                try {
                    out.write(line.getBytes("UTF-8"));
                    out.getFD().sync();
                } finally {
                    out.close();
                }
                f.setReadable(true, false);
            } catch (IOException ignored) {
                // A missing sink must never stop the operation being logged.
            }
        }
    }
}
