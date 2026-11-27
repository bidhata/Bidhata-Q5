package org.bidhata.player;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import java.io.File;
import java.util.Locale;

/**
 * "Open with" from a file manager. Invisible: songs go to the playback service (which plays the
 * file with its folder as the queue and shows Now playing), playlists are imported and opened.
 * The path is worked out here, while this activity still holds the file manager's permission.
 */
public class OpenWithActivity extends Activity {

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        final Uri u = getIntent().getData();
        if (u == null) {
            finish();
            return;
        }
        String type = getIntent().getType();
        String last = u.getLastPathSegment() != null ? u.getLastPathSegment().toLowerCase(Locale.ROOT) : "";
        boolean playlist = (type != null && type.contains("mpegurl")) || Playlists.isPlaylist(last);
        if (playlist) {
            PlaylistsActivity.importPlaylist(this, u, true);
            return;
        }
        final Context app = getApplicationContext();
        new Thread(() -> {
            final String path = OpenWith.localPath(app, u);
            runOnUiThread(() -> {
                if (path == null) {
                    Toast.makeText(app, R.string.queue_cannot_open, Toast.LENGTH_SHORT).show();
                } else {
                    startService(new Intent(app, PlaybackService.class)
                            .setAction(PlaybackService.ACTION_OPEN)
                            .setData(Uri.fromFile(new File(path))));
                }
                finish();
            });
        }, "open").start();
    }
}
