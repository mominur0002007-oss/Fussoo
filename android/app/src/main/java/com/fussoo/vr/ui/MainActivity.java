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
        Boot.once(this);

        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN,
                android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
        Boot.immersive(this);

        tracker = new Tracker(this);

        // A phone with no gyroscope cannot head-track. Rather than freezing the view, fall
        // back to dragging to look around, which keeps the whole world usable.
        if (!tracker.usable()) {
            tracker.setManual(true);
        }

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
                        diagnostics.setDevice(glString(), "2.0",
                                tracker);
                        diagnostics.update(surface.renderer(), tracker,
                                controller.status());
                        if (surface.renderer() != null
                                && surface.renderer().bootError() != null) {
                            fatal.setText("The GPU rejected this app's shaders:\n\n"
                                    + surface.renderer().bootError());
                            fatal.setVisibility(View.VISIBLE);
                        }
                    }
                });
            }

            @Override
            public void onFps(float fps) {
                // No on-screen counter: this is a cinema, not a benchmark.
            }
        });

        diagnostics.setDevice(glString(), "?", tracker);

        String shared = Boot.videoIdFrom(getIntent());
        controller.start(shared);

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

    /** Makes the next launch report the previous crash instead of dying silently. */
    private void installCrashHandler() {
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        final Activity self = this;
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable ex) {
                try {
                    String where = t == null ? "?" : t.getName();
                    StringBuilder sb = new StringBuilder();
                    sb.append("Crashed on thread ").append(where).append(":\n")
                            .append(ex).append('\n');
                    for (StackTraceElement el : ex.getStackTrace()) {
                        sb.append("  at ").append(el).append('\n');
                        if (sb.length() > 1200) {
                            break;
                        }
                    }
                    getSharedPreferences("fussoo_crash", MODE_PRIVATE).edit()
                            .putString("last", sb.toString()).apply();
                } catch (Throwable ignored) {
                }
                if (previous != null) {
                    previous.uncaughtException(t, ex);
                }
            }
        });

        final String last = getSharedPreferences("fussoo_crash", MODE_PRIVATE)
                .getString("last", null);
        if (last != null && !last.isEmpty()) {
            getSharedPreferences("fussoo_crash", MODE_PRIVATE).edit().clear().apply();
        }
        this.lastCrash = last;
    }

    private String lastCrash;

    @Override
    protected void onResume() {
        super.onResume();
        Boot.immersive(this);
        if (this.lastCrash != null && this.diagnostics != null) {
            this.diagnostics.setError("previous run: " + this.lastCrash);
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
