package com.fussoo.vr.ui;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.fussoo.vr.core.Boot;
import com.fussoo.vr.core.Tracker;

/**
 * A thin host for the theatre.
 *
 * <p>There is no phone-side UI any more, by design. Everything — browsing, searching,
 * playing, settings — happens inside the headset, the way iQIYI VR works. This activity
 * only owns the surface, the tracker and the controller.</p>
 *
 * <p>The phone screen still works without a headset: the stereo image is simply two copies,
 * and you can tap to select whatever the reticle is on. Because a post-mortem on a phone
 * with no logs attached is guesswork, a build-time diagnostics overlay sits on top and can
 * be toggled with a two-finger tap. If the picture never appears, that text is the bug
 * report.</p>
 */
public final class MainActivity extends Activity implements WorldSurface.Listener {

    private Tracker tracker;
    private WorldSurface surface;
    private WorldController controller;
    private DiagnosticsView diagnostics;
    private TextView fatal;
    private FrameLayout root;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        installCrashHandler();

        // If the last run died, show that reason *before* touching GL, sensors or the
        // player, because a crash during startup would otherwise kill the app again
        // before the report could ever be read.
        if (lastCrash != null) {
            showCrashScreen(lastCrash);
            return;
        }

        try {
            stage("boot");
            Boot.once(this);
            stage("window");
            setupWindow();
            stage("tracker");
            startTracker();
            stage("surface");
            buildSurface();
            stage("controller");
            startController();
            stage("intent");
            String shared = Boot.videoIdFrom(getIntent());
            controller.start(shared);
            stage("ready");
        } catch (Throwable t) {
            fail("startup failed during " + stage, t);
        }
    }

    private String stage = "init";

    private void stage(String name) {
        stage = name;
    }

    private void fail(String what, Throwable t) {
        android.util.Log.e("FussooVR", what, t);
        try {
            getSharedPreferences(CRASH_PREFS, MODE_PRIVATE).edit()
                    .putString(CRASH_KEY, what + "\n" + describe(t, Thread.currentThread()))
                    .commit();
        } catch (Throwable ignored) {
        }
        showFatal(what + "\n\n" + describe(t, Thread.currentThread()));
    }

    private void setupWindow() {
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN,
                android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
        Boot.immersive(this);
    }

    private void startTracker() {
        tracker = new Tracker(this);
        // A phone with no gyroscope cannot head-track; drag-to-look keeps the world usable.
        if (!tracker.usable()) {
            tracker.setManual(true);
        }
    }

    private void buildSurface() {
        surface = new WorldSurface(this, tracker);
        surface.setGestureListener(this);

        diagnostics = new DiagnosticsView(this);
        fatal = new TextView(this);
        fatal.setTextColor(0xFFFF8A80);
        fatal.setTextSize(13f);
        fatal.setGravity(Gravity.START);
        fatal.setPadding(28, 28, 28, 28);
        fatal.setVisibility(View.GONE);

        root = new FrameLayout(this);
        root.addView(surface, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(diagnostics, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(fatal, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        // Two-finger tap toggles diagnostics; a three-finger tap closes the app so a user
        // is never trapped by a frozen world with no way out.
        surface.setChords(new WorldSurface.Chords() {
            @Override
            public boolean onMultiTouch(int pointers, float x, float y) {
                if (pointers >= 3) {
                    finish();
                } else {
                    diagnostics.setVisible(!diagnostics.isVisibleNow());
                }
                return true;
            }
        });

        diagnostics.setDevice(glString(), "?", tracker);
    }

    private void startController() {
        controller = new WorldController(this, surface, tracker);
        controller.attachDiagnostics(diagnostics);

        // The GL context does not exist yet: the renderer tells us when the OES texture
        // is ready, and only then can the player be handed a Surface.
        surface.setRendererCallback(new com.fussoo.vr.gl.VrRenderer.Callback() {
            @Override
            public void onGlReady() {
                controller.onGlReady();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        com.fussoo.vr.gl.VrRenderer r = surface.renderer();
                        diagnostics.setDevice(glString(), "2.0", tracker);
                        diagnostics.update(r, tracker, controller.status());
                        if (r != null && r.bootError() != null) {
                            diagnostics.setError("GL setup: " + r.bootError());
                        }
                    }
                });
            }

            @Override
            public void onFps(float fps) {
                // No on-screen counter: this is a cinema, not a benchmark.
            }
        });
    }

    private String glString() {
        android.app.ActivityManager am =
                (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        String gpu = "";
        try {
            String[] names = {"ro.hardware.egl", "ro.board.platform"};
            for (String n : names) {
                String v = (String) Class.forName("android.os.SystemProperties")
                        .getMethod("get", String.class).invoke(null, n);
                if (v != null && !v.isEmpty()) {
                    gpu = gpu.isEmpty() ? v : gpu + "/" + v;
                }
            }
        } catch (Throwable ignored) {
        }
        return gpu.isEmpty() ? "unknown GPU" : gpu;
    }

    private static final String CRASH_PREFS = "fussoo_crash";
    private static final String CRASH_KEY = "last";

    /**
     * Shows the crash instead of dying silently.
     *
     * <p>Android's "keeps stopping" dialog tells the user nothing and kills the process
     * before {@code SharedPreferences} can flush, so the details are lost. This handler
     * writes the stack with {@code commit()} (synchronous), then keeps the process alive
     * with an explicit "Fussoo needs to close" screen carrying the reason. Next launch
     * also starts with the previous crash on screen.</p>
     */
    private void installCrashHandler() {
        final Thread.UncaughtExceptionHandler system =
                Thread.getDefaultUncaughtExceptionHandler();

        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable ex) {
                final String report = describe(ex, t);
                try {
                    getSharedPreferences(CRASH_PREFS, MODE_PRIVATE).edit()
                            .putString(CRASH_KEY, report).commit();
                } catch (Throwable ignored) {
                }
                try {
                    // Keep the process alive long enough to show this. The system handler
                    // calls Process.killProcess immediately, which is why nothing was
                    // ever visible.
                    final Activity a = MainActivity.this;
                    a.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            showFatal(report);
                        }
                    });
                    Thread.sleep(2500L);
                } catch (Throwable ignored) {
                }
                if (system != null) {
                    system.uncaughtException(t, ex);
                }
            }
        });

        lastCrash = getSharedPreferences(CRASH_PREFS, MODE_PRIVATE)
                .getString(CRASH_KEY, null);
        if (lastCrash != null) {
            getSharedPreferences(CRASH_PREFS, MODE_PRIVATE).edit()
                    .remove(CRASH_KEY).apply();
        }
    }

    private static String describe(Throwable ex, Thread t) {
        StringBuilder sb = new StringBuilder();
        sb.append(t == null ? "" : "thread " + t.getName() + "\n").append(ex).append('\n');
        int n = 0;
        for (StackTraceElement el : ex.getStackTrace()) {
            sb.append("  at ").append(el).append('\n');
            if (++n > 18) {
                break;
            }
        }
        Throwable cause = ex.getCause();
        if (cause != null && cause != ex) {
            sb.append("caused by ").append(cause).append('\n');
            n = 0;
            for (StackTraceElement el : cause.getStackTrace()) {
                sb.append("  at ").append(el).append('\n');
                if (++n > 10) {
                    break;
                }
            }
        }
        return sb.toString();
    }

    /**
     * The "it crashed last time" screen: the report, the stage it died in, and a retry.
     * Nothing here touches OpenGL, sensors or the network, so it cannot itself crash.
     */
    private void showCrashScreen(final String report) {
        TextView tv = new TextView(this);
        tv.setBackgroundColor(0xFF0B0D12);
        tv.setTextColor(0xFFE6EDF7);
        tv.setTextSize(11f);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setPadding(28, 48, 28, 28);
        tv.setText("Fussoo VR stopped last time.\n\n" + report
                + "\n\nTap anywhere to try again.");
        tv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                getSharedPreferences(CRASH_PREFS, MODE_PRIVATE).edit()
                        .remove(CRASH_KEY).commit();
                recreate();
            }
        });
        setContentView(tv);
    }

    /** Replaces the whole view with the reason, so the screen is the bug report. */
    private void showFatal(String report) {
        try {
            TextView tv = new TextView(this);
            tv.setBackgroundColor(0xFF12060A);
            tv.setTextColor(0xFFFFB4AB);
            tv.setTextSize(11f);
            tv.setTypeface(android.graphics.Typeface.MONOSPACE);
            tv.setPadding(30, 60, 30, 30);
            tv.setText("Fussoo VR stopped:\n\n" + report
                    + "\nThis text is saved; restarting the app shows it again.");
            setContentView(tv);
        } catch (Throwable ignored) {
        }
    }

    private String lastCrash;

    @Override
    protected void onResume() {
        super.onResume();
        Boot.immersive(this);
        if (this.lastCrash != null && this.diagnostics != null) {
            this.diagnostics.setError("previous run: " + this.lastCrash);
            this.diagnostics.setVisible(true);
        }
        if (surface != null) {
            surface.onResume();
        }
        tracker.start(this);
        if (controller != null) {
            controller.reloadPreferences();
            controller.resume();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (controller != null) {
            controller.pause();
        }
        tracker.stop();
        if (surface != null) {
            surface.onPause();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (tracker != null) {
            tracker.shutdown();
        }
        if (controller != null) {
            controller.destroy();
        }
        if (surface != null) {
            surface.onDestroy();
        }
    }

    @Override
    public void onBackPressed() {
        if (controller != null && controller.back()) {
            return;
        }
        super.onBackPressed();
    }

    // ------------------------------------------------ gesture passthrough
    // The surface keeps its own gestures; these forward to the controller so the world
    // still responds if the diagnostics overlay is on top.

    @Override
    public void onTap(float x, float y) {
        if (controller != null) {
            controller.onTap(x, y);
        }
    }

    @Override
    public void onDoubleTap() {
        if (controller != null) {
            controller.onDoubleTap();
        }
    }

    @Override
    public void onLongPress() {
        if (controller != null) {
            controller.onLongPress();
        }
    }

    @Override
    public void onSwipe(float dx, float dy) {
        if (tracker != null && tracker.isManual()) {
            tracker.drag(dx, dy, Math.max(1, getWindow().getDecorView().getWidth()));
            return;
        }
        if (controller != null) {
            controller.onSwipe(dx, dy);
        }
    }

    @Override
    public void onScrubStart() {
        if (controller != null) {
            controller.onScrubStart();
        }
    }

    @Override
    public void onScrub(float fraction) {
        if (controller != null) {
            controller.onScrub(fraction);
        }
    }

    @Override
    public void onScrubEnd(float fraction) {
        if (controller != null) {
            controller.onScrubEnd(fraction);
        }
    }
}
