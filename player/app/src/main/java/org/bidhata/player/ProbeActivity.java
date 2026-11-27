package org.bidhata.player;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.util.Log;
import android.widget.TextView;

/** Engine smoke test: plays the "path" extra and shows what the engine reports. */
public class ProbeActivity extends Activity {

    private static final String TAG = "BidhataPlayer";
    private final Handler handler = new Handler();
    private TextView out;
    private final StringBuilder events = new StringBuilder();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        out = new TextView(this);
        out.setTextSize(14);
        out.setPadding(24, 48, 24, 24);
        setContentView(out);

        boolean ok = Engine.nativeInit(getApplicationContext());
        log("init " + ok);
        String path = getIntent().getStringExtra("path");
        if (path != null) log("play " + path + " -> " + Engine.play(path));
        handler.post(tick);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            String ev;
            while ((ev = Engine.pollEvent()) != null) log("event " + ev);
            double[] p = Engine.progress();
            String pos = p == null ? "-" : String.format("%.1f / %.1f s  buffer %.2f", p[0], p[1], p[2]);
            out.setText("state: " + Engine.state() + "\n" + pos + "\n\n" + events);
            handler.postDelayed(this, 500);
        }
    };

    private void log(String s) {
        Log.i(TAG, s);
        events.append(s).append('\n');
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(tick);
        Engine.stop();
        super.onDestroy();
    }
}
