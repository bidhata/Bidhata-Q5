package org.bidhata.launcher;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.AdapterView;
import android.widget.GridView;
import android.widget.TextView;

import java.util.List;

/** "More": Wi-Fi Share switch and every installed app. Long-press an app for its info page. */
public class AppsActivity extends Activity {

    private TextView shareTitle, shareUrl;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_apps);

        shareTitle = (TextView) findViewById(R.id.share_title);
        shareUrl = (TextView) findViewById(R.id.share_url);
        findViewById(R.id.share).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleShare(); }
        });

        Extensions.addMoreRows(this, (android.widget.LinearLayout) findViewById(R.id.ext_rows));
        grid = (GridView) findViewById(R.id.grid);
        AppList.get(this, appsReady);
    }

    private GridView grid;

    private final AppList.Listener appsReady = new AppList.Listener() {
        @Override public void onApps(final List<AppList.App> apps) {
            grid.setAdapter(new AppList.Adapter(AppsActivity.this, apps));
            grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
                @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                    startActivity(apps.get(pos).launchIntent());
                }
            });
            grid.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
                @Override public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", apps.get(pos).component.getPackageName(), null)));
                    return true;
                }
            });
        }
    };

    @Override
    protected void onDestroy() {
        super.onDestroy();
        AppList.forget(appsReady);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateShare();
    }

    private void toggleShare() {
        Intent svc = new Intent(this, ShareService.class);
        if (ShareService.url != null) {
            stopService(svc);
            shareTitle.postDelayed(new Runnable() { @Override public void run() { updateShare(); } }, 300);
            return;
        }
        String[] perms = { android.Manifest.permission.READ_EXTERNAL_STORAGE,
                           android.Manifest.permission.WRITE_EXTERNAL_STORAGE };
        if (checkSelfPermission(perms[1]) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(perms, 2);
            return;
        }
        if (ShareService.currentIp(this) == null) {
            shareUrl.setText(R.string.share_no_wifi);
            shareUrl.setVisibility(View.VISIBLE);
            return;
        }
        startService(svc);
        shareTitle.postDelayed(new Runnable() { @Override public void run() { updateShare(); } }, 500);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code == 2 && results.length > 1 && results[1] == PackageManager.PERMISSION_GRANTED) toggleShare();
    }

    private void updateShare() {
        if (ShareService.url != null) {
            shareTitle.setText(R.string.share_on);
            shareTitle.setTextColor(getColor(R.color.accent));
            shareUrl.setText(ShareService.url);
            shareUrl.setVisibility(View.VISIBLE);
        } else {
            shareTitle.setText(R.string.share_off);
            shareTitle.setTextColor(getColor(R.color.text));
            // one line while it's off: the apps below get the room
            shareUrl.setVisibility(View.GONE);
        }
    }
}
