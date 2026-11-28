package com.fussoo.vr.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;

import com.fussoo.vr.BuildConfig;
import com.fussoo.vr.core.Tracker;
import com.fussoo.vr.gl.VrRenderer;

/**
 * A plain 2D overlay that explains what the app thinks is happening.
 *
 * <p>This exists because "the app is not running" is not a bug report I can act on, and a
 * black screen gives the user nothing to send back. Every startup fact that can differ
 * between phones is printed here: the GPU string, the GL version, whether shaders linked,
 * which sensors were found, the head-matrix feed rate, and any exception the render loop
 * swallowed. If the picture never appears, this text is the whole bug report.</p>
 *
 * <p>It is deliberately drawn on the normal Android view tree rather than in GL, so it
 * still works when the GL scene does not.</p>
 */
final class DiagnosticsView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bg = new Paint();
    private final StringBuilder text = new StringBuilder();

    private String[] lines = new String[]{"starting…"};
    private boolean visible = true;

    private String glInfo = "GL: (renderer not attached yet)";
    private String sensorInfo = "Sensors: ?";
    private String errorInfo;
    private float fps;
    private int frameErrors;

    DiagnosticsView(Context context) {
        super(context);
        init();
    }

    DiagnosticsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        paint.setTypeface(Typeface.MONOSPACE);
        bg.setColor(0xE6101216);
        setWillNotDraw(false);
        // Never intercept touches: the world underneath must keep working while the
        // overlay is up, otherwise the diagnostics would also be the bug.
        setClickable(false);
        setFocusable(false);
    }

    void setVisible(boolean v) {
        visible = v;
        setVisibility(v ? VISIBLE : GONE);
        invalidate();
    }

    boolean isVisibleNow() {
        return visible;
    }

    /** Called once by the activity with the static facts about this device. */
    void setDevice(String gpu, String glVersion, Tracker tracker) {
        glInfo = "GL: " + gpu + " · ES " + glVersion;
        sensorInfo = tracker == null ? "Sensors: none"
                : "Sensors: rotVector=" + tracker.hasRotationVector()
                + " gyro=" + tracker.hasGyro()
                + " using=" + tracker.usingRotationVector();
        invalidate();
    }

    void setError(String message) {
        errorInfo = message;
        invalidate();
    }

    void update(VrRenderer renderer, Tracker tracker, String extra) {
        fps = renderer == null ? 0f : renderer.fps();
        frameErrors = renderer == null ? 0 : renderer.errorCount();
        if (renderer != null && renderer.bootError() != null && errorInfo == null) {
            errorInfo = "GL setup: " + renderer.bootError();
        }
        java.util.List<String> out = new java.util.ArrayList<>();
        out.add("Fussoo VR " + BuildConfig.VERSION_NAME + "  ·  Android "
                + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        out.add(Build.MANUFACTURER + " " + Build.MODEL);
        out.add("");
        out.add(glInfo);
        out.add(sensorInfo);
        out.add(String.format(java.util.Locale.US, "fps %.1f   frame errors %d",
                fps, frameErrors));
        if (extra != null && !extra.isEmpty()) {
            out.add(extra);
        }
        if (errorInfo != null) {
            out.add("");
            out.add("PROBLEM:");
            for (String chunk : wrap(errorInfo, 44)) {
                out.add("  " + chunk);
            }
        }
        lines = out.toArray(new String[0]);
        invalidate();
    }

    private static java.util.List<String> wrap(String s, int width) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String rest = s == null ? "" : s;
        while (rest.length() > width) {
            out.add(rest.substring(0, width));
            rest = rest.substring(width);
        }
        if (!rest.isEmpty()) {
            out.add(rest);
        }
        return out;
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (!visible) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        float pad = 14f * density;
        float lineH = 15f * density;
        paint.setTextSize(11f * density);

        int widest = 0;
        for (String line : lines) {
            widest = Math.max(widest, (int) paint.measureText(line));
        }
        float boxW = Math.min(getWidth() - 2 * pad, widest + 2 * pad);
        float boxH = lines.length * lineH + 2 * pad;

        c.drawRoundRect(pad, pad, pad + boxW, pad + boxH, 8f * density, 8f * density, bg);
        float y = pad * 2f + 11f * density;
        boolean inProblem = false;
        for (String line : lines) {
            if (line.startsWith("PROBLEM")) {
                inProblem = true;
            } else if (line.isEmpty()) {
                inProblem = false;
            }
            paint.setColor(inProblem ? Color.parseColor("#FF8A80")
                    : Color.parseColor("#DCE3ED"));
            c.drawText(line, pad * 2f, y, paint);
            y += lineH;
        }
    }
}
