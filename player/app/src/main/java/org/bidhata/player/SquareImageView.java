package org.bidhata.player;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ImageView;

/** Album covers in the grid: as tall as they are wide. */
public class SquareImageView extends ImageView {
    public SquareImageView(Context c, AttributeSet a) { super(c, a); }

    @Override
    protected void onMeasure(int w, int h) {
        super.onMeasure(w, w);
        setMeasuredDimension(getMeasuredWidth(), getMeasuredWidth());
    }
}
