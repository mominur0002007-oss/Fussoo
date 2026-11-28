package com.fussoo.vr;

import android.app.Application;
import android.os.Build;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Process-wide safety net.
 *
 * <p>An app that dies during activity creation never gets to install a handler from
 * {@code onCreate}, so the handler lives here, in the Application, which is constructed
 * before any activity. Everything is written to a plain file with an explicit flush:
 * {@code SharedPreferences} is asynchronous and was being lost when the process was killed
 * a moment after the crash.</p>
 *
 * <p>The log is a breadcrumb trail, not just a stack trace: each startup stage appends a
 * line, so if the process vanishes without an exception (a native crash in the driver, for
 * instance) the last line still says how far it got.</p>
 */
public final class FussooApp extends Application {

    private static final String LOG_NAME = "boot.log";
    private static final int MAX_LOG = 24 * 1024;

    private static FussooApp instance;
    private static volatile String pendingCrash;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        installHandler();
        breadcrumb("Application created · " + Build.MANUFACTURER + " " + Build.MODEL
                + " · Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        pendingCrash = readCrash();
    }

    public static FussooApp get() {
        return instance;
    }

    /** The crash recorded by the previous run, or null. */
    public static String lastCrash() {
        return pendingCrash;
    }

    /** Clears the crash so the crash screen is not shown again. */
    public static void clearCrash() {
        pendingCrash = null;
        if (instance != null) {
            File f = new File(instance.getFilesDir(), "crash.txt");
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /** Appends one line to the breadcrumb log. Never throws. */
    public static void breadcrumb(String line) {
        if (instance == null) {
            return;
        }
        try {
            File f = new File(instance.getFilesDir(), LOG_NAME);
            if (f.length() > MAX_LOG) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
            String stamp = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date());
            FileWriter w = new FileWriter(f, true);
            try {
                w.write(stamp + "  " + line + "\n");
                w.flush();
            } finally {
                w.close();
            }
        } catch (Throwable ignored) {
        }
    }

    /** The breadcrumb log from this run and the previous one. */
    public static String bootLog() {
        if (instance == null) {
            return "(no application)";
        }
        try {
            File f = new File(instance.getFilesDir(), LOG_NAME);
            if (!f.exists()) {
                return "(empty)";
            }
            byte[] data = new byte[(int) Math.min(f.length(), 8192)];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            try {
                int n = in.read(data);
                return n <= 0 ? "(empty)" : new String(data, 0, n, "UTF-8");
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return "(unreadable: " + t + ")";
        }
    }

    /** Records a crash and returns the text that was saved. */
    public static String record(Throwable ex, Thread t) {
        StringBuilder sb = new StringBuilder();
        sb.append("thread ").append(t == null ? "?" : t.getName()).append('\n');
        sb.append(ex).append('\n');
        for (StackTraceElement el : ex.getStackTrace()) {
            sb.append("  at ").append(el).append('\n');
        }
        Throwable cause = ex.getCause();
        for (int depth = 0; cause != null && cause != ex && depth < 3; depth++) {
            sb.append("caused by ").append(cause).append('\n');
            for (StackTraceElement el : cause.getStackTrace()) {
                sb.append("  at ").append(el).append('\n');
            }
            cause = cause.getCause();
        }
        String text = sb.toString();
        saveCrash(text);
        return text;
    }

    private static void saveCrash(String text) {
        if (instance == null) {
            return;
        }
        try {
            File f = new File(instance.getFilesDir(), "crash.txt");
            FileWriter w = new FileWriter(f, false);
            try {
                w.write(text);
                w.flush();
            } finally {
                w.close();
            }
        } catch (Throwable ignored) {
        }
    }

    private static String readCrash() {
        if (instance == null) {
            return null;
        }
        try {
            File f = new File(instance.getFilesDir(), "crash.txt");
            if (!f.exists() || f.length() == 0) {
                return null;
            }
            byte[] data = new byte[(int) Math.min(f.length(), 16384)];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            try {
                int n = in.read(data);
                return n <= 0 ? null : new String(data, 0, n, "UTF-8");
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return "crash file unreadable: " + t;
        }
    }

    private void installHandler() {
        final Thread.UncaughtExceptionHandler system =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable ex) {
                try {
                    record(ex, t);
                    breadcrumb("CRASH on " + (t == null ? "?" : t.getName()) + ": " + ex);
                } catch (Throwable ignored) {
                }
                if (system != null) {
                    system.uncaughtException(t, ex);
                }
            }
        });
    }
}
