package com.gen5w.regionkit.core;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;

/**
 * Root side of the wizard, started with app_process through "nemesis root".
 * Usage: Cli SESSION USB|- probe [COPY_DIR] | maps-install CODE backup|no-backup [unknown-ok] | maps-restore
 *        | maps-status
 *        | lang-set LOCALE | lang-undo
 */
public final class Cli {
    /** Exit code when another map job holds the lock. */
    public static final int BUSY = 4;

    private Cli() {}

    public static void main(String[] args) {
        System.exit(run(new Env(), args));
    }

    private static FileLock held;

    /** One map job at a time. The lock is dropped by run(), or by the system if the process dies. */
    private static boolean lock(Env env) throws IOException {
        if (!env.stateDir.isDirectory() && !env.stateDir.mkdirs()) throw new IOException("cannot create state folder");
        RandomAccessFile file = new RandomAccessFile(new File(env.stateDir, "maps.lock"), "rw");
        try {
            held = file.getChannel().tryLock();
        } catch (OverlappingFileLockException e) {
            held = null;
        } catch (IOException e) {
            if (!heldElsewhere(e)) {
                file.close();
                throw e;
            }
            held = null;
        }
        if (held == null) file.close();
        return held != null;
    }

    /** Android 4.4 throws when another process has the lock, where Java promises null. */
    public static boolean heldElsewhere(IOException e) {
        String m = String.valueOf(e.getMessage());
        return m.contains("EAGAIN") || m.contains("EACCES");
    }

    private static File sessionFile(Env env) { return new File(env.stateDir, "maps.session"); }

    private static void saveSession(Env env, String session) throws IOException {
        Files2.writeText(sessionFile(env), session + "\n");
        env.stateDir.setReadable(true, false);
        env.stateDir.setExecutable(true, false);
        sessionFile(env).setReadable(true, false);
    }

    /** The log of the latest map job, for a wizard that was reopened; null if there is none. */
    public static File jobLog(Env env) {
        try {
            String session = Files2.readText(sessionFile(env));
            return session.matches("[0-9A-Za-z-]+") ? new File(env.logDir, session + ".log") : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** What a job's log says about the latest map job in it: null while it runs, then whether it worked. */
    public static Boolean outcome(String text) {
        String job = text.substring(Math.max(0, Math.max(text.lastIndexOf("[start] maps-install"),
                text.lastIndexOf("[start] maps-restore"))));
        if (!job.contains("] [end] ")) return null;
        return job.contains("[end] maps-install OK") || job.contains("[end] maps-restore OK");
    }

    private static void unlock() {
        if (held == null) return;
        try {
            held.channel().close();
        } catch (IOException e) {
            // Closing drops the lock; the process is about to end either way.
        }
        held = null;
    }

    public static int run(Env env, String[] args) {
        if (args.length < 3 || !args[0].matches("[0-9A-Za-z-]+")) {
            System.out.println("usage: Cli SESSION USB|- COMMAND [ARGS]");
            return 2;
        }
        File usb = args[1].equals("-") ? null : new File(args[1]);
        Log log = new Log(new File(env.logDir, args[0] + ".log"));
        if (usb != null) log.add(new File(usb, "gen5w-logs/" + args[0] + ".log"));
        String cmd = args[2];
        log.info("start", cmd);
        try {
            if (cmd.equals("probe")) {
                Probe.run(env, log, usb);
                if (args.length == 4) MapInstaller.copyManifests(usb, new File(args[3]), log);
            } else if (cmd.startsWith("maps-") && !lock(env)) {
                log.warn("end", "another map job is already running");
                return BUSY;
            } else if (cmd.equals("maps-status")) {
                log.info("maps.status", "no map job is running");
            } else if (cmd.equals("maps-install") && (args.length == 5 || args.length == 6) && usb != null) {
                saveSession(env, args[0]);
                new MapInstaller(env, log).install(usb, args[3], !args[4].equals("no-backup"),
                        args.length == 6 && args[5].equals("unknown-ok"));
            } else if (cmd.equals("maps-restore") && usb != null) {
                saveSession(env, args[0]);
                new MapInstaller(env, log).restore(usb);
            } else if (cmd.equals("lang-set") && args.length == 4) {
                new Language(env, log).set(args[3]);
            } else if (cmd.equals("lang-undo")) {
                new Language(env, log).undo();
            } else {
                log.error("end", "unknown command or missing USB drive");
                return 2;
            }
            log.info("end", cmd + " OK");
            return 0;
        } catch (MapInstaller.Refused e) {
            log.error("end", "stopped: " + e.getMessage());
            return 3;
        } catch (IOException e) {
            log.error("end", "failed: " + e.getMessage());
            return 1;
        } catch (RuntimeException e) {
            log.error("end", "failed: " + e);
            return 1;
        } finally {
            unlock();
        }
    }
}
