package org.bidhata.player;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ImageView;

/** The Now playing cover: the largest square that fits the space it is given. */
public class FitSquareImageView extends ImageView {
    public FitSquareImageView(Context c, AttributeSet a) { super(c, a); }

    @Override
    protected void onMeasure(int w, int h) {
        super.onMeasure(w, h);
        int side = Math.min(getMeasuredWidth(), getMeasuredHeight());
        setMeasuredDimension(side, side);
    }
}
