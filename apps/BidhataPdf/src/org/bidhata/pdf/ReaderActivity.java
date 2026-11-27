package org.bidhata.pdf;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import fi.harism.curl.CurlPage;
import fi.harism.curl.CurlView;

/**
 * The reader. Fit page with the curl on: the GL curl view shows the page. Otherwise (curl off,
 * fit width, zoomed) a plain view does. Taps on the left / right third turn pages at once,
 * the middle third shows the bars (and a double tap there zooms), drags curl or pan.
 */
public class ReaderActivity extends Activity implements PdfDoc.Listener {

    private static final int REQ_STORAGE = 1;

    // night: paper #1C1C1C, ink #D0D0D0 instead of white / black
    private static final ColorMatrixColorFilter NIGHT = new ColorMatrixColorFilter(new ColorMatrix(new float[] {
            -0.706f, 0, 0, 0, 208,
            0, -0.706f, 0, 0, 208,
            0, 0, -0.706f, 0, 208,
            0, 0, 0, 1, 0}));
    // the back of a turning page: the page mirrored and faded into the paper
    private static final int BACK_DAY = Color.argb(100, 236, 236, 232);
    private static final int BACK_NIGHT = Color.argb(100, 44, 44, 44);

    private PdfDoc doc;
    private Uri uri;
    private String key, title, reopen;
    private volatile int count;
    private int current;
    private boolean opened;

    private volatile boolean night;
    private boolean crop;
    private int zoomPct;
    private static final int[] ZOOMS = {125, 150, 175, 200};
    private TextView cropBtn, zoomBtn;
    private boolean curlOn, fitWidth, zoomed;
    private int pendingTurn;
    private volatile boolean blankServed;
    private int viewW, viewH;

    private FrameLayout root;
    private CurlView curl;
    private PageView pageView;
    private View topBar, bottomBar;
    private TextView titleView, pageLabel, nightBtn, fitBtn, curlBtn;
    private SeekBar seek;
    private LinearLayout errorBox;
    private TextView errorText;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        night = Store.flag(this, Store.NIGHT, false);
        curlOn = Store.flag(this, Store.CURL, true);
        fitWidth = Store.flag(this, Store.FIT_WIDTH, false);
        crop = Store.flag(this, Store.CROP, true);
        zoomPct = Store.number(this, Store.ZOOM, 150);
        buildUi();

        uri = getIntent().getData();
        if (uri == null) {
            showError(R.string.err_no_file);
            return;
        }
        if ("file".equals(uri.getScheme())
                && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_STORAGE);
            return;
        }
        openDoc();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        if (req != REQ_STORAGE) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) openDoc();
        else showError(R.string.err_storage);
    }

    private void openDoc() {
        pageView.setMessage(getString(R.string.loading));
        doc = new PdfDoc(this, this);
        doc.setCrop(crop);
        doc.setZoomLevel(zoomPct / 100f);
        doc.resume();
        doc.open(uri);
    }

    @Override
    protected void onResume() {
        super.onResume();
        curl.onResume();
        if (doc != null) doc.resume();
        if (blankServed) refreshCurl();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override
    protected void onPause() {
        super.onPause();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        curl.onPause();
        if (doc != null) doc.pause();
        root.removeCallbacks(singleTap);
        root.removeCallbacks(retryRefresh);
        savePosition();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (doc != null) doc.close();
    }

    @Override
    public void onBackPressed() {
        if (zoomed) unzoom();
        else super.onBackPressed();
    }

    // ---- PdfDoc.Listener (UI thread) ----

    @Override
    public void onOpened(int pageCount, int startPage, String t, String k, String r, boolean copied) {
        if (isDestroyed()) return;
        count = pageCount;
        current = startPage;
        title = t;
        key = k;
        reopen = r;
        opened = true;
        titleView.setText(title);
        seek.setMax(Math.max(0, count - 1));
        if (copied) Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show();
        curl.setPageProvider(provider);
        applyLayout();
        updatePageUi();
        savePosition();
        showBars(true);
    }

    @Override
    public void onFailed(int messageRes) {
        if (!isDestroyed()) showError(messageRes);
    }

    @Override
    public void onPageReady(int index) {
        if (!opened) return;
        if (pendingTurn != 0 && index == current + pendingTurn) {
            int d = pendingTurn;
            pendingTurn = 0;
            turn(d);
        }
        if (index == current) {
            if (pageView.page() == null) pageView.setPage(doc.get(current), false);
            else if (pageView.page() != doc.get(current)) pageView.replacePage(doc.get(current));
            pageView.setMessage(null);
        }
        if (blankServed && Math.abs(index - current) <= 1) refreshCurl();
    }

    @Override
    public void onZoomReady(int index, Bitmap b) {
        if (zoomed && index == current) pageView.setZoomPage(b);
    }

    // ---- layout and modes ----

    private boolean curlActive() {
        return curlOn && !fitWidth;
    }

    /** Called when the document is open and whenever the view size, fit or curl changes. */
    private void applyLayout() {
        if (!opened || viewW <= 0 || viewH <= 0) return;
        doc.setLayout(fitWidth ? PdfDoc.FIT_WIDTH : PdfDoc.FIT_PAGE, viewW, viewH);
        if (curlActive()) {
            // the curl page is exactly the fitted page, centred; the rest is background
            int[] s = doc.fitPageSize(viewW, viewH);
            float mx = (viewW - s[0]) / 2f / viewW, my = (viewH - s[1]) / 2f / viewH;
            curl.setMargins(mx, my, mx, my);
            curl.setCurrentIndex(current);
        }
        doc.setCenter(current);
        Bitmap b = doc.get(current);
        pageView.setPage(b, false);
        pageView.setMessage(b == null ? getString(R.string.loading) : null);
        updateModeViews();
    }

    private void updateModeViews() {
        boolean c = opened && curlActive();
        curl.setVisibility(c ? View.VISIBLE : View.GONE);
        // INVISIBLE, not GONE: it keeps its size, so a first zoom lands where the finger was
        pageView.setVisibility(!c || zoomed ? View.VISIBLE : View.INVISIBLE);
        nightBtn.setText(night ? R.string.day : R.string.night);
        fitBtn.setText(fitWidth ? R.string.fit_page : R.string.fit_width);
        curlBtn.setText(curlOn ? R.string.curl_off : R.string.curl_on);
        if (cropBtn != null) cropBtn.setText(crop ? R.string.margins_keep : R.string.margins_crop);
        if (zoomBtn != null) zoomBtn.setText(getString(R.string.zoom_level, zoomPct));
    }

    private final CurlView.PageProvider provider = new CurlView.PageProvider() {
        @Override public int getPageCount() {
            return count;
        }

        // UI or GL thread, under the curl lock: only a cache lookup, never a render
        @Override public void updatePage(CurlPage page, int width, int height, int index) {
            Bitmap b = doc == null ? null : doc.get(index);
            boolean n = night;
            page.setColorFilter(n ? NIGHT : null);
            // front colour multiplies the texture: white keeps the page as rendered
            page.setColor(Color.WHITE, CurlPage.SIDE_FRONT);
            if (b != null) {
                page.setTexture(b, CurlPage.SIDE_BOTH);
            } else {
                // not rendered yet: blank paper now (white, or the night paper after the
                // filter), the real page once it arrives. A texture must be set, or the
                // mesh keeps showing whatever page it had before.
                blankServed = true;
                page.setTexture(null, CurlPage.SIDE_BOTH);
            }
            page.setColor(n ? BACK_NIGHT : BACK_DAY, CurlPage.SIDE_BACK);
        }
    };

    private final Runnable retryRefresh = new Runnable() {
        @Override public void run() { refreshCurl(); }
    };

    private void refreshCurl() {
        if (!curlActive()) return;
        root.removeCallbacks(retryRefresh);
        blankServed = false;
        if (!curl.refresh()) {
            blankServed = true;
            root.postDelayed(retryRefresh, 150);
        }
    }

    private final CurlView.PageChangedObserver pageChanged = new CurlView.PageChangedObserver() {
        @Override public void onPageChanged(int index) {
            if (index == current || !opened) return;
            current = Math.max(0, Math.min(count - 1, index));
            pageView.setPage(doc.get(current), false);
            onCurrentChanged();
        }
    };

    private void onCurrentChanged() {
        doc.setCenter(current);
        updatePageUi();
        savePosition();
    }

    private void updatePageUi() {
        pageLabel.setText(getString(R.string.page_of, current + 1, count));
        seek.setProgress(current);
    }

    private void savePosition() {
        if (opened && key != null) Store.save(this, key, title, reopen, current, count);
    }

    // ---- turning ----

    private void turn(int dir) {
        if (!opened || zoomed) return;
        int target = current + dir;
        if (target < 0 || target >= count) {
            Toast.makeText(this, dir > 0 ? R.string.last_page : R.string.first_page, Toast.LENGTH_SHORT).show();
            return;
        }
        if (doc.get(target) == null) {
            // still rendering: turn as soon as it's there
            pendingTurn = dir;
            return;
        }
        pendingTurn = 0;
        if (curlActive()) {
            curl.turnPage(dir > 0); // the page index follows when the curl settles
        } else {
            current = target;
            pageView.setPage(doc.get(current), dir < 0);
            onCurrentChanged();
        }
    }

    private void jumpTo(int page) {
        if (!opened) return;
        page = Math.max(0, Math.min(count - 1, page));
        if (zoomed) unzoom();
        pendingTurn = 0;
        current = page;
        if (curlActive()) curl.setCurrentIndex(current);
        onCurrentChanged();
        Bitmap b = doc.get(current);
        pageView.setPage(b, false);
        if (b == null) pageView.setMessage(getString(R.string.loading));
    }

    // ---- zoom ----

    private void zoomIn(float x, float y) {
        if (!opened || doc.get(current) == null) return;
        pageView.setPage(doc.get(current), false);
        pageView.zoomAt(x, y);
        zoomed = true;
        updateModeViews();
        doc.requestZoom(current);
    }

    private void unzoom() {
        zoomed = false;
        doc.cancelZoom();
        pageView.unzoom();
        updateModeViews();
    }

    // ---- touch ----

    private final Runnable singleTap = new Runnable() {
        @Override public void run() { showBars(topBar.getVisibility() != View.VISIBLE); }
    };

    /** Sits over the page and decides what each touch is: tap, curl drag or pan. */
    private final class TouchLayer extends View {
        private final int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        private final int dtSlop = ViewConfiguration.get(getContext()).getScaledDoubleTapSlop();
        private final int flingMin = ViewConfiguration.get(getContext()).getScaledMinimumFlingVelocity() * 4;
        private float downX, downY, lastX, lastY, tapX, tapY;
        private long downTime, lastTap;
        private boolean dragging, curling;
        private VelocityTracker vt;

        TouchLayer() {
            super(ReaderActivity.this);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            viewW = w;
            viewH = h;
            applyLayout();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (!opened) return true;
            float x = e.getX(), y = e.getY();
            if (vt == null) vt = VelocityTracker.obtain();
            vt.addMovement(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = lastX = x;
                    downY = lastY = y;
                    downTime = e.getDownTime();
                    dragging = curling = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!dragging && Math.hypot(x - downX, y - downY) > slop) {
                        dragging = true;
                        if (curlActive() && !zoomed && Math.abs(x - downX) >= Math.abs(y - downY)) {
                            // start the curl from the edge the finger is pulling from
                            boolean next = x < downX;
                            curling = sendCurl(MotionEvent.ACTION_DOWN, next ? getWidth() - 1 : 1, downY);
                        }
                    }
                    if (curling) {
                        sendCurl(MotionEvent.ACTION_MOVE, x, y);
                    } else if (dragging && (zoomed || pageView.canScroll())) {
                        pageView.panBy(x - lastX, y - lastY);
                    }
                    lastX = x;
                    lastY = y;
                    break;
                case MotionEvent.ACTION_UP:
                    vt.computeCurrentVelocity(1000);
                    float vx = vt.getXVelocity();
                    if (curling) {
                        // a quick flick finishes the turn even if the finger stopped short
                        curl.setReleaseBias(vx < -flingMin ? -1 : vx > flingMin ? 1 : 0);
                        sendCurl(MotionEvent.ACTION_UP, x, y);
                    } else if (dragging) {
                        float dx = x - downX, dy = y - downY;
                        if (!zoomed && Math.abs(dx) > slop * 3 && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                            turn(dx < 0 ? 1 : -1);
                        }
                    } else {
                        tap(x, y);
                    }
                    recycleVt();
                    break;
                case MotionEvent.ACTION_CANCEL:
                    if (curling) sendCurl(MotionEvent.ACTION_CANCEL, x, y);
                    recycleVt();
                    break;
            }
            return true;
        }

        private void recycleVt() {
            if (vt != null) {
                vt.recycle();
                vt = null;
            }
            curling = false;
        }

        private boolean sendCurl(int action, float x, float y) {
            MotionEvent m = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0);
            try {
                return curl.onTouch(curl, m);
            } finally {
                m.recycle();
            }
        }

        private void tap(float x, float y) {
            int third = x < getWidth() / 3f ? -1 : x > getWidth() * 2f / 3f ? 1 : 0;
            if (third != 0 && !zoomed) {
                if (topBar.getVisibility() == View.VISIBLE) showBars(false);
                else turn(third);
                return;
            }
            // middle third (or anywhere when zoomed): wait a moment for a second tap
            long now = SystemClock.uptimeMillis();
            if (now - lastTap < ViewConfiguration.getDoubleTapTimeout()
                    && Math.hypot(x - tapX, y - tapY) < dtSlop) {
                lastTap = 0;
                root.removeCallbacks(singleTap);
                if (zoomed) unzoom();
                else zoomIn(x, y);
                return;
            }
            lastTap = now;
            tapX = x;
            tapY = y;
            root.removeCallbacks(singleTap);
            root.postDelayed(singleTap, ViewConfiguration.getDoubleTapTimeout());
        }
    }

    // ---- bars, dialogs, errors ----

    private void showBars(boolean show) {
        int v = show ? View.VISIBLE : View.GONE;
        topBar.setVisibility(v);
        bottomBar.setVisibility(v);
    }

    private void goToDialog() {
        if (!opened) return;
        final NumberPicker np = new NumberPicker(this);
        np.setMinValue(1);
        np.setMaxValue(count);
        np.setValue(current + 1);
        np.setWrapSelectorWheel(false);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(0, dp(8), 0, 0);
        box.addView(np, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle(R.string.go_to)
                .setView(box)
                .setPositiveButton(R.string.go, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface di, int w) {
                        np.clearFocus(); // take a typed number too
                        jumpTo(np.getValue() - 1);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .create();
        d.setCanceledOnTouchOutside(true);
        d.show();
    }

    private void showError(int res) {
        opened = false;
        pageView.setMessage(null);
        pageView.setVisibility(View.VISIBLE);
        curl.setVisibility(View.GONE);
        showBars(false);
        errorText.setText(res);
        errorBox.setVisibility(View.VISIBLE);
    }

    // ---- building the screen ----

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void buildUi() {
        root = new FrameLayout(this);
        int match = ViewGroup.LayoutParams.MATCH_PARENT, wrap = ViewGroup.LayoutParams.WRAP_CONTENT;

        curl = new CurlView(this);
        curl.setViewMode(CurlView.SHOW_ONE_PAGE);
        curl.setRenderLeftPage(false);
        curl.setAllowLastPageCurl(false);
        curl.setBackgroundColor(getColor(R.color.reader_bg));
        curl.setPageChangedObserver(pageChanged);
        root.addView(curl, new FrameLayout.LayoutParams(match, match));

        pageView = new PageView(this);
        pageView.setFilter(night ? NIGHT : null);
        pageView.zoom = zoomPct / 100f;
        root.addView(pageView, new FrameLayout.LayoutParams(match, match));

        root.addView(new TouchLayer(), new FrameLayout.LayoutParams(match, match));

        // top: back, title, page number
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(getColor(R.color.bar_bg));
        top.setPadding(dp(4), dp(4), dp(14), dp(4));
        top.setClickable(true);
        ImageButton back = new ImageButton(this);
        back.setImageResource(R.drawable.ic_back);
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true);
        back.setBackgroundResource(tv.resourceId);
        back.setContentDescription(getString(R.string.back));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        top.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        titleView = new TextView(this);
        titleView.setTextColor(getColor(R.color.text));
        titleView.setTextSize(19);
        titleView.setTypeface(Typeface.SERIF);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setPadding(dp(4), 0, dp(8), 0);
        top.addView(titleView, new LinearLayout.LayoutParams(0, wrap, 1));
        pageLabel = new TextView(this);
        pageLabel.setTextColor(getColor(R.color.accent));
        pageLabel.setTextSize(14);
        top.addView(pageLabel);
        topBar = top;
        root.addView(top, new FrameLayout.LayoutParams(match, wrap, Gravity.TOP));

        // bottom: seek bar, then the switches
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setBackgroundColor(getColor(R.color.bar_bg));
        bottom.setPadding(dp(8), dp(10), dp(8), dp(8));
        bottom.setClickable(true);
        seek = new SeekBar(this);
        seek.setPadding(dp(16), dp(10), dp(16), dp(10));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (user) pageLabel.setText(getString(R.string.page_of, p + 1, count));
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { jumpTo(s.getProgress()); }
        });
        bottom.addView(seek, new LinearLayout.LayoutParams(match, wrap));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(barButton(R.string.go_to, new View.OnClickListener() {
            @Override public void onClick(View v) { goToDialog(); }
        }));
        nightBtn = barButton(R.string.night, new View.OnClickListener() {
            @Override public void onClick(View v) { toggleNight(); }
        });
        row.addView(nightBtn);
        fitBtn = barButton(R.string.fit_width, new View.OnClickListener() {
            @Override public void onClick(View v) { toggleFit(); }
        });
        row.addView(fitBtn);
        curlBtn = barButton(R.string.curl_off, new View.OnClickListener() {
            @Override public void onClick(View v) { toggleCurl(); }
        });
        row.addView(curlBtn);
        bottom.addView(row, new LinearLayout.LayoutParams(match, wrap));
        // scanned books can't change their font: bigger text comes from cutting the margins
        // and from zooming
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, dp(6), 0, 0);
        cropBtn = barButton(R.string.margins_keep, new View.OnClickListener() {
            @Override public void onClick(View v) { toggleCrop(); }
        });
        row2.addView(cropBtn);
        zoomBtn = barButton(R.string.zoom_level, new View.OnClickListener() {
            @Override public void onClick(View v) { nextZoom(); }
        });
        row2.addView(zoomBtn);
        bottom.addView(row2, new LinearLayout.LayoutParams(match, wrap));
        bottomBar = bottom;
        root.addView(bottom, new FrameLayout.LayoutParams(match, wrap, Gravity.BOTTOM));

        // a friendly message with a way out instead of a crash
        errorBox = new LinearLayout(this);
        errorBox.setOrientation(LinearLayout.VERTICAL);
        errorBox.setGravity(Gravity.CENTER);
        errorBox.setPadding(dp(28), 0, dp(28), 0);
        errorBox.setBackgroundColor(getColor(R.color.bg));
        errorBox.setClickable(true);
        errorText = new TextView(this);
        errorText.setTextColor(getColor(R.color.text));
        errorText.setTextSize(17);
        errorText.setTypeface(Typeface.SERIF);
        errorText.setGravity(Gravity.CENTER);
        errorBox.addView(errorText);
        TextView close = barButton(R.string.close, new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(160), dp(48));
        clp.topMargin = dp(24);
        errorBox.addView(close, clp);
        errorBox.setVisibility(View.GONE);
        root.addView(errorBox, new FrameLayout.LayoutParams(match, match));

        // until the document is open only the top bar shows: the way back while loading
        bottomBar.setVisibility(View.GONE);
        updateModeViews();
        setContentView(root);
    }

    private TextView barButton(int label, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(getColor(R.color.text));
        t.setTextSize(13);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setBackgroundResource(R.drawable.tile_bg);
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1);
        lp.leftMargin = lp.rightMargin = dp(3);
        t.setLayoutParams(lp);
        return t;
    }

    private void toggleNight() {
        night = !night;
        Store.setFlag(this, Store.NIGHT, night);
        pageView.setFilter(night ? NIGHT : null);
        updateModeViews();
        refreshCurl();
    }

    private void toggleFit() {
        if (zoomed) unzoom();
        fitWidth = !fitWidth;
        Store.setFlag(this, Store.FIT_WIDTH, fitWidth);
        pendingTurn = 0;
        pageView.setMessage(getString(R.string.loading));
        applyLayout();
    }

    private void toggleCrop() {
        if (zoomed) unzoom();
        crop = !crop;
        Store.setFlag(this, Store.CROP, crop);
        doc.setCrop(crop);
        updateModeViews();
        applyLayout();
    }

    /** Double-tap zoom: 125 → 150 → 175 → 200 → 125 %. */
    private void nextZoom() {
        if (zoomed) unzoom();
        int i = 0;
        while (i < ZOOMS.length && ZOOMS[i] != zoomPct) i++;
        zoomPct = ZOOMS[(i + 1) % ZOOMS.length];
        Store.setNumber(this, Store.ZOOM, zoomPct);
        doc.setZoomLevel(zoomPct / 100f);
        pageView.zoom = zoomPct / 100f;
        updateModeViews();
    }

    private void toggleCurl() {
        curlOn = !curlOn;
        Store.setFlag(this, Store.CURL, curlOn);
        applyLayout();
    }

    /** Opens a document in the reader. */
    static Intent intent(android.content.Context c, Uri u) {
        return new Intent(Intent.ACTION_VIEW, u, c, ReaderActivity.class);
    }
}
