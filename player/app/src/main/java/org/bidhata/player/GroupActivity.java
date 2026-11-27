package org.bidhata.player;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The songs of one album, artist, folder or collection, with Play and Shuffle. */
public class GroupActivity extends Activity implements PlaybackService.Listener {

    /** Set by the opener (same process). If the process was recreated, there is nothing to show. */
    static Library.Group shown;

    static void open(Activity from, Library.Group g) {
        shown = g;
        from.startActivity(new Intent(from, GroupActivity.class));
    }

    private Library.Group group;
    private Rows.Songs adapter;
    private MiniPlayer mini;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        group = shown;
        if (group == null || group.tracks.isEmpty()) {
            finish();
            return;
        }
        setContentView(R.layout.activity_group);
        ListView list = (ListView) findViewById(R.id.list);
        findViewById(R.id.back).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        View header = LayoutInflater.from(this).inflate(R.layout.group_header, list, false);
        ((TextView) header.findViewById(R.id.title)).setText(group.name);
        String sub = Rows.count(this, group.tracks.size());
        if (group.sub != null && !group.sub.isEmpty() && !group.sub.startsWith("/")) sub = group.sub + " · " + sub;
        if (group.year > 0) sub = group.year + " · " + sub;
        ((TextView) header.findViewById(R.id.sub)).setText(sub);
        Art.into(this, (ImageView) header.findViewById(R.id.cover), group.tracks.get(0), 320, R.drawable.a_music);
        header.findViewById(R.id.play_all).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { play(group.tracks, 0); }
        });
        header.findViewById(R.id.shuffle_all).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                List<Track> l = new ArrayList<>(group.tracks);
                Collections.shuffle(l);
                play(l, 0);
            }
        });
        list.addHeaderView(header, null, false);
        adapter = new Rows.Songs(this, group.tracks);
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                // the header is row 0; a song tap follows the "tapping a song plays" setting
                PlaybackService s = PlaybackService.get();
                if (s != null) s.playTapped(group.tracks, pos - 1);
            }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) {
                if (pos < 1) return false;
                SongMenu.show(GroupActivity.this, group.tracks.get(pos - 1), new Runnable() {
                    @Override public void run() { adapter.notifyDataSetChanged(); }
                });
                return true;
            }
        });
        mini = new MiniPlayer(this);
    }

    private void play(List<Track> tracks, int start) {
        PlaybackService s = PlaybackService.get();
        if (s != null) s.play(tracks, start);
    }

    @Override
    public void onPlayerChanged() {
        PlaybackService s = PlaybackService.get();
        Track t = s != null ? s.current() : null;
        adapter.playingId = t != null ? t.id : -1;
        adapter.notifyDataSetChanged();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mini == null) return;
        mini.resume();
        PlaybackService.addListener(this);
        onPlayerChanged();
    }

    @Override
    protected void onPause() {
        if (mini != null) {
            mini.pause();
            PlaybackService.removeListener(this);
        }
        super.onPause();
    }
}
