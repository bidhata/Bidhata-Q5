package org.bidhata.player;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.widget.TextView;

/**
 * Engine test bench. Plays the "path" extra (and queues "next"), then takes commands:
 *   am broadcast -a org.bidhata.player.CMD --es cmd pause|resume|stop|seek:<s>|play:<path>|next:<path>
 * Everything the engine reports goes to logcat (tag BidhataPlayer).
 */
public class ProbeActivity extends Activity {

    private static final String TAG = "BidhataPlayer";
    private final Handler ui = new Handler();
    private HandlerThread worker;
    private Handler engine;
    private TextView out;
    private final StringBuilder events = new StringBuilder();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        out = new TextView(this);
        out.setTextSize(13);
        out.setPadding(24, 48, 24, 24);
        setContentView(out);
        worker = new HandlerThread("engine");
        worker.start();
        engine = new Handler(worker.getLooper());

        final String path = getIntent().getStringExtra("path");
        final String next = getIntent().getStringExtra("next");
        engine.post(new Runnable() {
            @Override public void run() {
                log("init " + Engine.nativeInit(getApplicationContext()));
                if (path != null) log("play -> " + Engine.play(path));
                if (next != null) log("queueNext -> " + Engine.queueNext(next));
            }
        });
        registerReceiver(commands, new IntentFilter("org.bidhata.player.CMD"));
        ui.post(tick);
    }

    private final BroadcastReceiver commands = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            final String cmd = i.getStringExtra("cmd");
            if (cmd == null) return;
            engine.post(new Runnable() {
                @Override public void run() {
                    String r;
                    if (cmd.equals("pause")) r = Engine.pause();
                    else if (cmd.equals("resume")) r = Engine.resume();
                    else if (cmd.equals("stop")) r = Engine.stop();
                    else if (cmd.startsWith("seek:")) r = Engine.seek(Double.parseDouble(cmd.substring(5)));
                    else if (cmd.startsWith("play:")) r = Engine.play(cmd.substring(5));
                    else if (cmd.startsWith("next:")) r = Engine.queueNext(cmd.substring(5));
                    else if (cmd.startsWith("writetest:")) r = writeTest(cmd.substring(10));
                    else r = "unknown";
                    log("cmd " + cmd + " -> " + r);
                }
            });
        }
    };

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            engine.post(new Runnable() {
                @Override public void run() {
                    String ev;
                    while ((ev = Engine.pollEvent()) != null) log("event " + ev.replace('\t', ' '));
                    final double[] p = Engine.progress();
                    final String st = Engine.state();
                    ui.post(new Runnable() {
                        @Override public void run() {
                            String pos = p == null ? "-" : String.format("%.1f / %.1f s  buffer %.2f", p[0], p[1], p[2]);
                            out.setText("state: " + st + "\n" + pos + "\n\n" + events);
                        }
                    });
                }
            });
            ui.postDelayed(this, 1000);
        }
    };

    /** Can this app create, write and delete a file in dir? (tag editing needs it on the SD card) */
    private static String writeTest(String dir) {
        java.io.File f = new java.io.File(dir, ".bidhata-write-test");
        try {
            java.io.FileOutputStream o = new java.io.FileOutputStream(f);
            o.write(1);
            o.close();
            return f.delete() ? "writable" : "written but not deletable";
        } catch (java.io.IOException e) {
            return "not writable: " + e.getMessage();
        }
    }

    private void log(final String s) {
        Log.i(TAG, s);
        ui.post(new Runnable() {
            @Override public void run() { events.append(s).append('\n'); }
        });
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(tick);
        unregisterReceiver(commands);
        engine.post(new Runnable() {
            @Override public void run() { Engine.stop(); }
        });
        worker.quitSafely();
        super.onDestroy();
    }
}
