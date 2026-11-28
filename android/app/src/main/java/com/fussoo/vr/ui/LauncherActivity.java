package com.fussoo.vr.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.fussoo.vr.FussooApp;

/**
 * The launcher: a diagnostic screen that cannot crash.
 *
 * <p>Every previous version launched straight into OpenGL, ExoPlayer and the YouTube
 * extractor, so any failure in any of the three looked identical to the user — the app
 * closed. Worse, a crash during activity creation could outrun the crash handler.</p>
 *
 * <p>This activity touches nothing but TextView and Button. It always renders, it always
 * reports the last crash and the breadcrumb trail, and it only starts the theatre when the
 * user presses the button. If the theatre dies, the launcher is still there and shows why.
 * </p>
 */
public final class LauncherActivity extends Activity {

    private TextView logView;
    private TextView statusView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FussooApp.breadcrumb("Launcher shown");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B0D12);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Fussoo VR");
        title.setTextColor(0xFFF2F5FA);
        title.setTextSize(24f);
        root.addView(title);

        statusView = new TextView(this);
        statusView.setTextSize(13f);
        statusView.setPadding(0, pad / 2, 0, pad);
        root.addView(statusView);

        Button go = new Button(this);
        go.setText("Open the theatre");
        go.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FussooApp.breadcrumb("Opening theatre on request");
                startActivity(new Intent(LauncherActivity.this, MainActivity.class));
            }
        });
        root.addView(go, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView label = new TextView(this);
        label.setText("\nLog (newest last). Long-press to copy everything.");
        label.setTextColor(0xFF8A93A3);
        label.setTextSize(11f);
        root.addView(label);

        ScrollView scroll = new ScrollView(this);
        logView = new TextView(this);
        logView.setTextSize(9f);
        logView.setTypeface(android.graphics.Typeface.MONOSPACE);
        logView.setTextColor(0xFFB9C4D4);
        logView.setGravity(Gravity.START);
        logView.setTextIsSelectable(true);
        logView.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                copyAll();
                return true;
            }
        });
        scroll.addView(logView);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        refresh();
    }

    private void copyAll() {
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Fussoo log",
                    logView.getText()));
            statusView.setText("Copied. Paste it into the chat.");
            statusView.setTextColor(0xFF7CD992);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        String crash = FussooApp.lastCrash();
        if (crash != null) {
            statusView.setText("Last run crashed. The reason is below.\n"
                    + "The theatre is still available — press the button to retry.");
            statusView.setTextColor(0xFFFF8A80);
            logView.setText("=== CRASH ===\n" + crash + "\n\n=== LOG ===\n"
                    + FussooApp.bootLog());
        } else {
            statusView.setText("Ready. OpenGL, sensors and the video player are only "
                    + "started when you continue.");
            statusView.setTextColor(0xFF7CD992);
            logView.setText("=== LOG ===\n" + FussooApp.bootLog());
        }
    }
}
