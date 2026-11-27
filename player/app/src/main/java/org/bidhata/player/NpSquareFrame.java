package org.bidhata.player;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.FrameLayout;

/** The cover stage on Now playing: the largest square that fits, children sized to it. */
public class NpSquareFrame extends FrameLayout {
    public NpSquareFrame(Context c, AttributeSet a) { super(c, a); }

    @Override
    protected void onMeasure(int w, int h) {
        int side = Math.min(MeasureSpec.getSize(w), MeasureSpec.getSize(h));
        int exact = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY);
        super.onMeasure(exact, exact);
    }
}
