package com.gen5w.regionkit;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import com.gen5w.regionkit.core.Car;
import com.gen5w.regionkit.core.Cli;
import com.gen5w.regionkit.core.Env;
import com.gen5w.regionkit.core.LocalePackage;
import com.gen5w.regionkit.core.Log;
import com.gen5w.regionkit.core.MapInstaller;
import com.gen5w.regionkit.core.Manifest;
import com.gen5w.regionkit.core.Regions;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** The wizard. All privileged work goes through "nemesis root" (see core.Cli). */
public class MainActivity extends Activity {
    private static final String NEMESIS = "/system/xbin/nemesis";

    private final Env env = new Env();
    private final Handler ui = new Handler();
    private final String session = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
    private Log log;

    private File usb;
    private File sets; // copies of the map set manifests on the drive, made by the root side
    private String region = "", currentLangs = "";
    private final Map<String, Integer> available = new TreeMap<String, Integer>();

    // Choices
    private boolean doLang, doMaps, quick, backup = true;
    private String newRegion = "", currentLang = "", mapCode = "";
    private final Set<String> langs = new LinkedHashSet<String>();
    private Car.Support support = Car.Support.BLOCKED;
    private List<String> carCodes = new ArrayList<String>();
    private Car.Match carMatch = Car.Match.UNKNOWN;

    private LinearLayout page, buttons;
    private Runnable back;
    private volatile boolean busy;
    private volatile boolean otherJob; // the last root command found another map job running

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        log = new Log(new File(getFilesDir(), session + "-app.log"));
        sets = new File(getFilesDir(), "drive");
        catchCrashes();
        log.info("screen", "created");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 16, 32, 16);
        ScrollView scroll = new ScrollView(this);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        buttons = new LinearLayout(this);
        root.addView(buttons);
        setContentView(root);
        stepCheck();
    }

    @Override
    protected void onStop() {
        super.onStop();
        log.info("screen", "stopped, finishing=" + isFinishing());
        saveAppLog();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        log.info("screen", "destroyed, finishing=" + isFinishing());
        saveAppLog();
    }

    /** Writes any crash to the app log and the USB drive before Android closes the app. */
    private void catchCrashes() {
        final Thread.UncaughtExceptionHandler next = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                log.error("crash", android.util.Log.getStackTraceString(e));
                copyAppLog();
                if (next != null) next.uncaughtException(t, e);
            }
        });
    }

    private void saveAppLog() {
        new Thread() {
            @Override
            public void run() { copyAppLog(); }
        }.start();
    }

    @Override
    public void onBackPressed() {
        if (busy) return;
        if (back != null) back.run();
        else super.onBackPressed();
    }

    // ----- steps -----

    private void stepCheck() {
        begin(R.string.check_title, null);
        text(getString(R.string.checking));
        new Thread() {
            @Override
            public void run() {
                usb = findUsb();
                region = env.prop("ro.product.locale.region");
                currentLangs = env.prop("persist.sys.language_list");
                otherJob = false;
                root("maps-status");
                if (otherJob) {
                    ui.post(new Runnable() {
                        public void run() { showRunning(); }
                    });
                    return;
                }
                scanLanguages();
                root("probe " + sets.getPath());
                log.info("screen", "map sets on " + usb + ": " + MapInstaller.packs(sets));
                log.info("screen", "check finished, drawing results");
                ui.post(new Runnable() {
                    public void run() {
                        try {
                            showCheck();
                            log.info("screen", "results shown");
                        } catch (Throwable t) {
                            // Shown on screen as well, so a photo is enough to report it.
                            String trace = android.util.Log.getStackTraceString(t);
                            log.error("screen", trace);
                            page.removeAllViews();
                            text(trace).setTextSize(14);
                        }
                        saveAppLog();
                    }
                });
            }
        }.start();
    }

    private void showCheck() {
        begin(R.string.check_title, null);
        String[] nations = Car.mapCodes(env);
        String none = getString(R.string.none);
        text(getString(R.string.unit_info,
                env.prop("ro.build.display.id"), region, currentLangs,
                nations == null ? none : Arrays.toString(nations),
                usb == null ? none : usb.getPath(),
                usb == null ? none : String.valueOf(MapInstaller.packs(sets)), version()));
        carCodes = Car.codes(env);
        support = Car.support(env, naviInstalled());
        String car = carCodes.isEmpty() ? none : carCodes.get(0);
        text(getString(support == Car.Support.VERIFIED ? R.string.level_verified
                : support == Car.Support.UNTESTED ? R.string.level_untested : R.string.level_blocked, car));
        log.info("car", "codes=" + carCodes + " support=" + support);
        if (quickPlan()) {
            log.info("screen", "quick flow: " + mapCode + " region " + region + " -> " + newRegion);
            quick = true;
            text(getString(R.string.quick_ready));
            showPlan();
            link(R.string.customise, new Runnable() {
                public void run() {
                    quick = false;
                    stepTask();
                }
            });
            return;
        }
        quick = false;
        text(getString(R.string.engine));
        button(R.string.next, new Runnable() {
            public void run() { stepTask(); }
        });
    }

    /**
     * The drive holds one map set that fits this car and has not been installed yet: fill in every
     * choice from it, so that one Apply does the lot. Anything unclear goes to the step by step wizard.
     */
    private boolean quickPlan() {
        if (usb == null) return false;
        if (support == Car.Support.BLOCKED && !new MapInstaller(env, log).interrupted()) return false;
        List<String> packs = MapInstaller.packs(sets);
        if (packs.size() != 1) return false;
        String pack = packs.get(0);
        if (new MapInstaller(env, log).installed(sets, pack)) return false;
        String target = Regions.region(pack);
        if (target.length() == 0) return false;
        Set<String> keep = new LinkedHashSet<String>();
        for (String l : currentLangs.split(",")) if (l.trim().length() > 0) keep.add(l.trim());
        try {
            List<String> cars = Manifest.read(new File(sets, "maps/" + pack + "/" + Manifest.NAME)).cars;
            carMatch = Car.matchMaps(carCodes, cars);
            if (carMatch == Car.Match.NO) {
                log.warn("screen", "map set " + pack + " is for " + cars + ", not for this car " + carCodes);
                text(getString(R.string.wrong_car, String.valueOf(cars), String.valueOf(carCodes)));
                return false;
            }
            if (!target.equals(region)) LocalePackage.languageList(new ArrayList<String>(keep));
        } catch (IOException e) {
            log.warn("screen", "map set unreadable: " + e.getMessage());
            return false;
        } catch (IllegalArgumentException e) {
            return false;
        }
        doLang = !target.equals(region);
        doMaps = true;
        backup = true;
        newRegion = target;
        currentLang = "";
        mapCode = pack;
        langs.clear();
        langs.addAll(keep);
        return true;
    }

    private void stepTask() {
        begin(R.string.task_title, new Runnable() {
            public void run() { showCheck(); }
        });
        final CheckBox l = check(getString(R.string.task_lang), doLang);
        final CheckBox m = check(getString(R.string.task_maps), doMaps);
        // An interrupted install must stay retryable even though the maps now look unknown.
        final boolean mapsAllowed = usb != null && (support != Car.Support.BLOCKED
                || new MapInstaller(env, log).interrupted()
                || new File(usb, "gen5w-backup").isDirectory()); // the root side still checks
        m.setEnabled(mapsAllowed);
        if (!mapsAllowed) m.setChecked(false);
        link(R.string.undo_lang, new Runnable() {
            public void run() { confirmUndo(false); }
        });
        link(R.string.undo_maps, new Runnable() {
            public void run() { confirmUndo(true); }
        });
        button(R.string.next, new Runnable() {
            public void run() {
                doLang = l.isChecked();
                doMaps = m.isChecked() && mapsAllowed;
                if (doLang) stepRegion();
                else if (doMaps) stepMaps();
                else alert(getString(R.string.pick_task));
            }
        });
    }

    private void stepRegion() {
        begin(R.string.region_title, new Runnable() {
            public void run() { stepTask(); }
        });
        final RadioGroup g = group();
        List<String> codes = new ArrayList<String>();
        if (region.matches("[A-Z]{2,3}")) codes.add(region);
        for (String[] r : Regions.ALL) if (!codes.contains(r[0])) codes.add(r[0]);
        String selected = newRegion.length() > 0 ? newRegion : region;
        for (String c : codes) {
            boolean sure = Regions.confirmed(c) || c.equals(region);
            radio(g, sure ? c : getString(R.string.unconfirmed, c), c, c.equals(selected));
        }
        button(R.string.next, new Runnable() {
            public void run() {
                newRegion = picked(g);
                if (newRegion.length() > 0) stepLanguages();
            }
        });
    }

    private void stepLanguages() {
        begin(R.string.lang_title, new Runnable() {
            public void run() { stepRegion(); }
        });
        Set<String> selected = new LinkedHashSet<String>(langs);
        if (selected.isEmpty()) {
            for (String l : currentLangs.split(",")) if (l.length() > 0) selected.add(l.trim());
        }
        Set<String> offered = new LinkedHashSet<String>(selected);
        offered.addAll(available.keySet());
        final List<CheckBox> boxes = new ArrayList<CheckBox>();
        for (String l : offered) {
            CheckBox c = check(name(l), selected.contains(l));
            c.setTag(l);
            boxes.add(c);
        }
        text(getString(R.string.lang_current));
        final RadioGroup g = group();
        radio(g, getString(R.string.keep), "", currentLang.length() == 0);
        for (String l : offered) radio(g, name(l), l, l.equals(currentLang));
        button(R.string.next, new Runnable() {
            public void run() {
                langs.clear();
                for (CheckBox c : boxes) if (c.isChecked()) langs.add((String) c.getTag());
                currentLang = picked(g);
                if (currentLang.length() > 0) langs.add(currentLang);
                try {
                    LocalePackage.languageList(new ArrayList<String>(langs));
                } catch (IllegalArgumentException e) {
                    alert(langs.isEmpty() ? getString(R.string.pick_lang) : e.getMessage());
                    return;
                }
                if (doMaps) stepMaps();
                else stepReview();
            }
        });
    }

    private void stepMaps() {
        begin(R.string.maps_title, new Runnable() {
            public void run() {
                if (doLang) stepLanguages();
                else stepTask();
            }
        });
        List<String> packs = MapInstaller.packs(sets);
        if (packs.isEmpty()) {
            text(getString(R.string.no_maps));
            return;
        }
        final RadioGroup g = group();
        String wanted = Regions.mapCode(doLang ? newRegion : region);
        for (String p : packs) radio(g, p, p, p.equals(mapCode.length() > 0 ? mapCode : wanted));
        // A failed install must always leave a way back, so this cannot be switched off.
        check(getString(R.string.backup), true).setEnabled(false);
        button(R.string.next, new Runnable() {
            public void run() {
                mapCode = picked(g);
                if (mapCode.length() == 0) return;
                if (!mapCode.equals(Regions.mapCode(doLang ? newRegion : region))) {
                    alert(getString(R.string.mismatch, mapCode));
                    return;
                }
                try {
                    List<String> cars = Manifest.read(new File(sets, "maps/" + mapCode + "/" + Manifest.NAME)).cars;
                    carMatch = Car.matchMaps(carCodes, cars);
                    if (carMatch == Car.Match.NO) {
                        alert(getString(R.string.wrong_car, String.valueOf(cars), String.valueOf(carCodes)));
                        return;
                    }
                } catch (IOException e) {
                    alert(e.getMessage());
                    return;
                }
                stepReview();
            }
        });
    }

    private void stepReview() {
        begin(R.string.review_title, new Runnable() {
            public void run() {
                if (doMaps) stepMaps();
                else stepLanguages();
            }
        });
        showPlan();
    }

    /** What will happen, and the one button that does it. */
    private void showPlan() {
        if (doLang) {
            text(getString(R.string.rv_region, region, newRegion));
            text(getString(R.string.rv_langs, LocalePackage.languageList(new ArrayList<String>(langs))));
            if (currentLang.length() > 0) text(getString(R.string.rv_current, name(currentLang)));
            if (!Regions.confirmed(newRegion) && !newRegion.equals(region)) text(getString(R.string.rv_unconfirmed));
        }
        if (doMaps) {
            text(getString(R.string.rv_maps, mapCode));
            text(getString(backup ? R.string.rv_backup : R.string.rv_nobackup));
        }
        final EditText typed;
        if (doMaps && carMatch == Car.Match.UNKNOWN) {
            text(getString(R.string.unknown_car));
            typed = new EditText(this);
            typed.setSingleLine(true);
            page.addView(typed);
        } else {
            typed = null;
        }
        text(getString(R.string.engine));
        button(R.string.start, new Runnable() {
            public void run() {
                if (typed != null && !String.valueOf(typed.getText()).trim().equalsIgnoreCase("INSTALL")) {
                    alert(getString(R.string.type_install));
                    return;
                }
                final String accept = typed != null ? " unknown-ok" : "";
                runJob(new Job() {
                    public boolean run() {
                        if (doLang && !applyLocale()) return false;
                        if (!doMaps) return true;
                        return root("maps-install " + mapCode + (backup ? " backup" : " no-backup") + accept);
                    }
                });
            }
        });
    }

    private void confirmUndo(final boolean maps) {
        new AlertDialog.Builder(this)
                .setTitle(maps ? R.string.undo_maps : R.string.undo_lang)
                .setMessage(R.string.confirm_undo)
                .setNegativeButton(R.string.back, null)
                .setPositiveButton(R.string.start, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        runJob(new Job() {
                            public boolean run() {
                                if (maps) return root("maps-restore");
                                if (!root("lang-undo")) return false;
                                if (!env.run(NEMESIS, "pkg-list").out.contains("\n" + LocalePackage.ID + "|")
                                        && !env.run(NEMESIS, "pkg-list").out.startsWith(LocalePackage.ID + "|")) {
                                    log.info("locale", "package not installed, nothing to remove");
                                    return true;
                                }
                                return nemesis("queue uninstall " + LocalePackage.ID) && waitForPackage(null);
                            }
                        });
                    }
                }).show();
    }

    // ----- work (background thread) -----

    private interface Job {
        boolean run();
    }

    private void runJob(final Job job) {
        begin(R.string.working, null);
        busy = true;
        otherJob = false;
        final TextView out = text("");
        out.setTextSize(16);
        final Runnable tail = new Runnable() {
            public void run() {
                out.setText(tail(new File(env.logDir, session + ".log")));
                if (busy) ui.postDelayed(this, 1000);
            }
        };
        ui.post(tail);
        new Thread() {
            @Override
            public void run() {
                boolean ok;
                try {
                    ok = job.run();
                } catch (RuntimeException e) {
                    log.error("job", e.toString());
                    ok = false;
                }
                final boolean done = ok;
                copyAppLog();
                ui.post(new Runnable() {
                    public void run() {
                        busy = false;
                        if (otherJob) {
                            showRunning();
                            return;
                        }
                        String details = tail(new File(env.logDir, session + ".log"))
                                + tail(new File(getFilesDir(), session + "-app.log"));
                        begin(done ? R.string.done : R.string.failed, null);
                        if (!done && doMaps && quick) text(getString(R.string.quick_retry));
                        text(details).setTextSize(16);
                        if (done || (doMaps && quick)) rebootButton();
                        closeButton();
                    }
                });
            }
        }.start();
    }

    private void rebootButton() {
        button(R.string.reboot, new Runnable() {
            public void run() {
                new Thread() {
                    @Override
                    public void run() { nemesis("reboot"); }
                }.start();
            }
        });
    }

    private void closeButton() {
        button(R.string.close, new Runnable() {
            public void run() { finish(); }
        });
    }

    /** Follows a map job that an earlier window started; it keeps running when the window is left. */
    private void showRunning() {
        log.info("screen", "following a running map job");
        saveAppLog();
        begin(R.string.working, null);
        text(getString(R.string.running));
        final TextView out = text("");
        out.setTextSize(16);
        closeButton();
        new Thread() {
            @Override
            public void run() {
                Boolean ok = null;
                for (int i = 1; ok == null && !isFinishing(); i++) {
                    File file = Cli.jobLog(env);
                    final String all = file == null ? "" : tail(file, 64000);
                    ok = Cli.outcome(all);
                    // A job that was killed never writes its end, so ask for the lock now and then.
                    if (ok == null && i % 60 == 0) {
                        otherJob = false;
                        root("maps-status");
                        if (!otherJob) ok = false;
                    }
                    ui.post(new Runnable() {
                        public void run() { out.setText(all.substring(Math.max(0, all.length() - 2000))); }
                    });
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                if (ok == null) return;
                final boolean done = ok;
                ui.post(new Runnable() {
                    public void run() {
                        begin(done ? R.string.done : R.string.failed, null);
                        text(String.valueOf(out.getText())).setTextSize(16);
                        if (done) rebootButton();
                        closeButton();
                    }
                });
            }
        }.start();
    }

    private boolean applyLocale() {
        try {
            String d = LocalePackage.descriptor(newRegion, new ArrayList<String>(langs), new Date());
            File zip = new File(getFilesDir(), LocalePackage.ID + ".zip");
            getFilesDir().setExecutable(true, false);
            LocalePackage.write(zip, d);
            log.info("locale", "package: " + d.replace('\n', ' '));
            log.info("locale", "before: region=" + region + " languages=" + currentLangs);
            if (!nemesis("queue add " + zip.getAbsolutePath())) return false;
            String version = d.substring(d.indexOf("package-version=") + 16);
            if (!waitForPackage(version.substring(0, version.indexOf('\n')))) return false;
            if (!newRegion.equals(env.prop("ro.product.locale.region"))) {
                log.error("locale", "region did not change; check the NEMESIS log");
                return false;
            }
        } catch (IOException e) {
            log.error("locale", e.getMessage());
            return false;
        }
        return currentLang.length() == 0 || root("lang-set " + currentLang);
    }

    /** Waits for the queued job: the given version to be installed, or, with null, the package to be gone. */
    private boolean waitForPackage(String version) {
        for (int i = 0; i < 90; i++) {
            Env.Result r = env.run(NEMESIS, "pkg-list");
            String found = null;
            for (String line : r.out.split("\n")) {
                String[] f = line.split("\\|");
                if (f.length > 4 && f[0].equals(LocalePackage.ID)) found = f[4];
            }
            if (r.code == 0 && (version == null ? found == null : version.equals(found))) {
                log.info("locale", version == null ? "package removed" : "package installed");
                return true;
            }
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                return false;
            }
        }
        log.error("locale", "NEMESIS did not finish in 3 minutes; open Package Manager");
        return false;
    }

    private boolean nemesis(String command) {
        Env.Result r = env.run((NEMESIS + " " + command).split(" "));
        log.info("nemesis", command + " rc=" + r.code + " " + r.out.trim());
        return r.code == 0;
    }

    private boolean root(String command) {
        String drive = usb == null ? "-" : usb.getPath();
        String line = "CLASSPATH=" + getPackageCodePath()
                + " app_process /system/bin com.gen5w.regionkit.core.Cli " + session + " " + drive + " " + command;
        // The line is run by a root shell, so refuse anything that is not a plain word.
        if (!(getPackageCodePath() + drive + command).matches("[A-Za-z0-9 _./=~-]+")) {
            log.error("root", "refusing unsafe path or argument");
            return false;
        }
        Env.Result r = env.run(NEMESIS, "root", "-c", line);
        log.info("root", command + " rc=" + r.code);
        if (r.code == Cli.BUSY) {
            otherJob = true;
            return false;
        }
        if (r.code != 0) log.error("root", r.out.trim());
        return r.code == 0;
    }

    private void copyAppLog() {
        if (usb == null) return;
        // The app may not be allowed to write the stick; root can.
        env.run(NEMESIS, "root", "-c", "cat " + new File(getFilesDir(), session + "-app.log").getAbsolutePath()
                + " > " + usb.getPath() + "/gen5w-logs/" + session + "-app.log");
    }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return "?";
        }
    }

    private boolean naviInstalled() {
        try {
            getPackageManager().getPackageInfo(Car.NAVI_APP, 0);
            return true;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static File findUsb() {
        for (String p : new String[] {"/storage/usb0", "/storage/usb1", "/storage/usb2"}) {
            File f = new File(p);
            if (new File(f, "maps").isDirectory() || new File(f, "NEMESIS.data").isFile()) return f;
        }
        return null;
    }

    /** Locales the system apps ship resources for, with how many apps have each. */
    private void scanLanguages() {
        available.clear();
        // Stock Android apps carry dozens of locales, so the car maker's apps are the better guide.
        scan("com\\.(hkmc|mobis|mnsoft|hyundai|kia)\\..*");
        if (available.isEmpty()) {
            log.warn("scan", "no car maker apps recognised; listing languages from all system apps");
            scan(".*");
        }
        log.info("scan", "languages found: " + available);
    }

    private void scan(String packages) {
        for (PackageInfo p : getPackageManager().getInstalledPackages(0)) {
            if (p.packageName.equals("android") || (p.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) == 0) continue;
            if (!p.packageName.matches(packages)) continue;
            try {
                for (String raw : createPackageContext(p.packageName, 0).getAssets().getLocales()) {
                    String l = raw.replace('-', '_').replace("_r", "_");
                    if (!l.matches("[a-z]{2,3}_[A-Z]{2}")) continue;
                    Integer n = available.get(l);
                    available.put(l, n == null ? 1 : n + 1);
                }
            } catch (Exception e) {
                log.warn("scan", p.packageName + ": " + e);
            }
        }
    }

    private String name(String l) {
        String[] p = l.split("_");
        String text = p.length == 2 ? new Locale(p[0], p[1]).getDisplayName() : l;
        Integer n = available.get(l);
        return text + " (" + l + (n == null ? "" : ", " + n) + ")";
    }

    private static String tail(File f) {
        return tail(f, 4000);
    }

    private static String tail(File f, int bytes) {
        try {
            RandomAccessFile r = new RandomAccessFile(f, "r");
            try {
                long start = Math.max(0, r.length() - bytes);
                r.seek(start);
                byte[] b = new byte[(int) (r.length() - start)];
                r.readFully(b);
                return new String(b, "UTF-8");
            } finally {
                r.close();
            }
        } catch (IOException e) {
            return "";
        }
    }

    // ----- widgets -----

    private void begin(int title, final Runnable onBack) {
        page.removeAllViews();
        buttons.removeAllViews();
        back = onBack;
        TextView t = text(getString(title));
        t.setTextSize(28);
        if (onBack != null) button(R.string.back, onBack);
    }

    private TextView text(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(22);
        t.setPadding(0, 8, 0, 8);
        page.addView(t);
        return t;
    }

    private CheckBox check(String s, boolean on) {
        CheckBox c = new CheckBox(this);
        c.setText(s);
        c.setTextSize(22);
        c.setChecked(on);
        page.addView(c);
        return c;
    }

    private RadioGroup group() {
        RadioGroup g = new RadioGroup(this);
        page.addView(g);
        return g;
    }

    private void radio(RadioGroup g, String label, String value, boolean on) {
        RadioButton b = new RadioButton(this);
        b.setText(label);
        b.setTextSize(22);
        b.setTag(value);
        b.setId(g.getChildCount() + 1);
        g.addView(b);
        if (on) g.check(b.getId());
    }

    private static String picked(RadioGroup g) {
        View v = g.findViewById(g.getCheckedRadioButtonId());
        return v == null ? "" : (String) v.getTag();
    }

    private Button make(int label, final Runnable r) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(22);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { r.run(); }
        });
        return b;
    }

    private void button(int label, Runnable r) {
        buttons.addView(make(label, r), new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void link(int label, Runnable r) {
        page.addView(make(label, r));
    }

    private void alert(String message) {
        new AlertDialog.Builder(this).setMessage(message).setPositiveButton(R.string.close, null).show();
    }
}
