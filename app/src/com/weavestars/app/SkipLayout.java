package com.weavestars.app;

import android.content.Context;
import android.graphics.Canvas;
import android.widget.LinearLayout;

/**
 * The shell's top bar, able to sit out a blur capture.
 *
 * <p>See {@link SkipDraw}: the bar floats on top of the content root that the
 * frost layer samples, so it must not paint itself into that sample.
 */
final class SkipLayout extends LinearLayout implements SkipDraw {

    private boolean skipping;

    SkipLayout(Context c) {
        super(c);
    }

    @Override
    public void setSkipDraw(boolean skip) {
        skipping = skip;
    }

    @Override
    public boolean isSkipping() {
        return skipping;
    }

    @Override
    public void draw(Canvas canvas) {
        if (skipping) return;
        super.draw(canvas);
    }
}
