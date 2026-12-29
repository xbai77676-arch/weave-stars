package com.weavestars.app;

import android.content.Context;
import android.graphics.Canvas;
import android.widget.FrameLayout;

/**
 * The sliding drawer's layer, able to sit out a blur capture.
 *
 * <p>The shell's blurs sample the real screen, and this layer is part of it.
 * It is an overlay, though: the bars belong to the page underneath, so their
 * blur must sample the page, not the drawer passing over it.
 */
final class SkipFrame extends FrameLayout implements SkipDraw {

    private boolean skipping;

    SkipFrame(Context c) {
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
