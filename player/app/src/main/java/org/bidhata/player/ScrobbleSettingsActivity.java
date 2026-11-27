package org.bidhata.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.io.IOException;

/** Scrobbling settings: Last.fm and ListenBrainz on/off, sign in/out, Wi-Fi only, waiting listens. */
public class ScrobbleSettingsActivity extends Activity {

    private SharedPreferences p;
    private Switch lfmOn, lbOn, wifi;
    private TextView lfmState, lfmBtn, lbState, lbBtn, pendingText, sendBtn;
    private boolean binding;
    private boolean visible;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.tools_scrobble);
        Tools.back(this);
        p = Prefs.get(this);
        ((TextView) findViewById(R.id.page_title)).setText(R.string.tools_scrobbling);
        lfmOn = (Switch) findViewById(R.id.lfm_on);
        lbOn = (Switch) findViewById(R.id.lb_on);
        wifi = (Switch) findViewById(R.id.wifi);
        lfmState = (TextView) findViewById(R.id.lfm_state);
        lfmBtn = (TextView) findViewById(R.id.lfm_btn);
        lbState = (TextView) findViewById(R.id.lb_state);
        lbBtn = (TextView) findViewById(R.id.lb_btn);
        pendingText = (TextView) findViewById(R.id.pending);
        sendBtn = (TextView) findViewById(R.id.send);

        lfmOn.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                if (binding) return;
                if (on && p.getString(Scrobbler.P_LFM_KEY, "").isEmpty()) { bind(); signInLastFm(); return; }
                p.edit().putBoolean(Scrobbler.P_LFM_ON, on).apply();
                changed();
            }
        });
        lbOn.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                if (binding) return;
                if (on && p.getString(Scrobbler.P_LB_TOKEN, "").isEmpty()) { bind(); signInListenBrainz(); return; }
                p.edit().putBoolean(Scrobbler.P_LB_ON, on).apply();
                changed();
            }
        });
        wifi.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                if (binding) return;
                p.edit().putBoolean(Scrobbler.P_WIFI, on).apply();
                changed(); // switched off on mobile data: waiting listens can go now
            }
        });
        lfmBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (p.getString(Scrobbler.P_LFM_KEY, "").isEmpty()) signInLastFm();
                else confirmSignOut(ScrobbleQueue.LASTFM);
            }
        });
        lbBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (p.getString(Scrobbler.P_LB_TOKEN, "").isEmpty()) signInListenBrainz();
                else confirmSignOut(ScrobbleQueue.LISTENBRAINZ);
            }
        });
        sendBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!Tools.online(ScrobbleSettingsActivity.this, Scrobbler.wifiOnly(ScrobbleSettingsActivity.this))) {
                    pendingText.setText(Scrobbler.wifiOnly(ScrobbleSettingsActivity.this) ? R.string.tools_no_wifi : R.string.tools_offline);
                    return;
                }
                sendBtn.setEnabled(false);
                pendingText.setText(R.string.tools_sending_now);
                Scrobbler.sendNow(ScrobbleSettingsActivity.this, refresh);
            }
        });
        bind();
    }

    private final Runnable refresh = new Runnable() {
        @Override public void run() { if (visible) bind(); }
    };

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        Scrobbler.refresh(this, refresh);
    }

    @Override
    protected void onPause() {
        visible = false;
        super.onPause();
    }

    /** settings changed: make the network receiver follow, then redraw */
    private void changed() {
        Scrobbler.sendNow(this, refresh);
        bind();
    }

    private void bind() {
        binding = true;
        boolean keys = ScrobbleKeys.haveLastFm();
        String lfmUser = p.getString(Scrobbler.P_LFM_USER, "");
        boolean lfmSigned = !p.getString(Scrobbler.P_LFM_KEY, "").isEmpty();
        lfmOn.setEnabled(keys);
        lfmOn.setChecked(keys && lfmSigned && p.getBoolean(Scrobbler.P_LFM_ON, false));
        lfmState.setText(!keys ? getString(R.string.tools_lastfm_no_keys)
                : lfmSigned ? getString(R.string.tools_signed_in_as, lfmUser) : getString(R.string.tools_lastfm_signed_out));
        lfmBtn.setText(lfmSigned ? R.string.tools_sign_out : R.string.tools_sign_in);
        lfmBtn.setVisibility(keys ? View.VISIBLE : View.GONE);

        String lbUser = p.getString(Scrobbler.P_LB_USER, "");
        boolean lbSigned = !p.getString(Scrobbler.P_LB_TOKEN, "").isEmpty();
        lbOn.setChecked(lbSigned && p.getBoolean(Scrobbler.P_LB_ON, false));
        lbState.setText(lbSigned ? getString(R.string.tools_signed_in_as, lbUser) : getString(R.string.tools_listenbrainz_signed_out));
        lbBtn.setText(lbSigned ? R.string.tools_sign_out : R.string.tools_sign_in);

        wifi.setChecked(Scrobbler.wifiOnly(this));
        int n = Scrobbler.pending();
        pendingText.setText(n <= 0 ? getString(R.string.tools_nothing_waiting)
                : getResources().getQuantityString(R.plurals.tools_waiting, n, n));
        sendBtn.setEnabled(n > 0);
        sendBtn.setAlpha(n > 0 ? 1f : 0.4f);
        binding = false;
    }

    // ---- sign in / out ----

    private EditText addField(LinearLayout box, int label, int inputType) {
        View row = LayoutInflater.from(this).inflate(R.layout.tools_field, box, false);
        ((TextView) row.findViewById(R.id.label)).setText(label);
        EditText e = (EditText) row.findViewById(R.id.field);
        e.setInputType(inputType);
        e.setContentDescription(getString(label));
        box.addView(row);
        return e;
    }

    private LinearLayout dialogBox(int note) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(8 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, 0);
        TextView t = new TextView(this);
        t.setText(note);
        t.setTextColor(getColor(R.color.text_dim));
        t.setTextSize(13);
        t.setPadding(pad * 2, 0, pad * 2, 0);
        box.addView(t);
        return box;
    }

    private void signInLastFm() {
        LinearLayout box = dialogBox(R.string.tools_lastfm_note);
        final EditText user = addField(box, R.string.tools_username, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        final EditText pass = addField(box, R.string.tools_password, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        user.setText(p.getString(Scrobbler.P_LFM_USER, ""));
        signInDialog(R.string.tools_lastfm, box, new Login() {
            @Override public String run() throws Exception {
                String u = user.getText().toString().trim(), pw = pass.getText().toString();
                if (u.isEmpty() || pw.isEmpty()) return getString(R.string.tools_fill_both);
                try {
                    String[] s = ScrobbleLastFm.signIn(u, pw);
                    p.edit().putString(Scrobbler.P_LFM_USER, s[0]).putString(Scrobbler.P_LFM_KEY, s[1]).putBoolean(Scrobbler.P_LFM_ON, true).apply();
                    return null;
                } catch (ScrobbleLastFm.AuthException e) {
                    return getString(R.string.tools_sign_in_refused, e.getMessage());
                }
            }
        });
    }

    private void signInListenBrainz() {
        LinearLayout box = dialogBox(R.string.tools_listenbrainz_note);
        final EditText token = addField(box, R.string.tools_user_token, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        signInDialog(R.string.tools_listenbrainz, box, new Login() {
            @Override public String run() throws Exception {
                String t = token.getText().toString().trim();
                if (t.isEmpty()) return getString(R.string.tools_fill_token);
                String user = ScrobbleListenBrainz.validate(t);
                if (user == null) return getString(R.string.tools_token_refused);
                p.edit().putString(Scrobbler.P_LB_USER, user).putString(Scrobbler.P_LB_TOKEN, t).putBoolean(Scrobbler.P_LB_ON, true).apply();
                return null;
            }
        });
    }

    /** returns null when signed in, else what to tell the user */
    private interface Login { String run() throws Exception; }

    private void signInDialog(int title, LinearLayout box, final Login login) {
        final TextView error = new TextView(this);
        error.setTextColor(getColor(R.color.accent));
        error.setTextSize(13);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        error.setPadding(pad, pad / 2, pad, 0);
        box.addView(error);
        final AlertDialog d = new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setTitle(title)
                .setView(box)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.tools_sign_in, null)
                .create();
        d.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override public void onShow(DialogInterface di) {
                final Button ok = d.getButton(AlertDialog.BUTTON_POSITIVE);
                ok.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (!Tools.online(ScrobbleSettingsActivity.this, false)) {
                            error.setText(R.string.tools_offline);
                            return;
                        }
                        ok.setEnabled(false);
                        error.setText(R.string.tools_signing_in);
                        new Thread(new Runnable() {
                            @Override public void run() {
                                String msg;
                                try {
                                    msg = login.run();
                                } catch (IOException e) {
                                    msg = getString(R.string.tools_network_error, String.valueOf(e.getMessage()));
                                } catch (Exception e) {
                                    msg = String.valueOf(e.getMessage());
                                }
                                final String m = msg;
                                runOnUiThread(new Runnable() {
                                    @Override public void run() {
                                        if (isFinishing()) return;
                                        if (m == null) {
                                            d.dismiss();
                                            changed();
                                        } else {
                                            ok.setEnabled(true);
                                            error.setText(m);
                                        }
                                    }
                                });
                            }
                        }, "scrobble-sign-in").start();
                    }
                });
            }
        });
        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface di) { bind(); }
        });
        d.setCanceledOnTouchOutside(true);
        d.show();
    }

    private void confirmSignOut(final String service) {
        Tools.show(new AlertDialog.Builder(this, R.style.Theme_Player_Dialog)
                .setMessage(R.string.tools_sign_out_q)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.tools_sign_out, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface di, int w) {
                        Scrobbler.signOut(ScrobbleSettingsActivity.this, service);
                        Scrobbler.refresh(ScrobbleSettingsActivity.this, refresh);
                        bind();
                    }
                }));
    }
}
