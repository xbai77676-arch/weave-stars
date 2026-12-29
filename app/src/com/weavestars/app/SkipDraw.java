package com.weavestars.app;

import android.graphics.Canvas;

/**
 * A view that can be told to draw nothing for one frame.
 *
 * <p>The blur layers sample the real screen by drawing the content root into
 * a small bitmap. That root contains the dock and the bar themselves, so they
 * have to be able to sit out a capture — otherwise the blur would sample its
 * own output and never change.
 */
interface SkipDraw {

    /** {@code true} = draw nothing until switched back. */
    void setSkipDraw(boolean skip);

    /** True while this view is sitting out captures. */
    boolean isSkipping();
}
