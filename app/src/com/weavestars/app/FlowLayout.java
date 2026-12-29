package com.weavestars.app;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * Wraps children onto as many rows as they need — Android has no flow layout,
 * and chips of different widths cannot be laid out in a plain LinearLayout.
 */
public class FlowLayout extends ViewGroup {

    private final int gapX;
    private final int gapY;

    public FlowLayout(Context c, int gapX, int gapY) {
        super(c);
        this.gapX = gapX;
        this.gapY = gapY;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED) {
            width = getResources().getDisplayMetrics().widthPixels;
        }
        int childWidth = MeasureSpec.makeMeasureSpec(width,
                MeasureSpec.AT_MOST);

        int x = 0, y = 0, rowHeight = 0, used = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            measureChild(child, childWidth, heightSpec);
            int cw = child.getMeasuredWidth();
            int ch = child.getMeasuredHeight();
            if (x > 0 && x + cw > width) {
                y += rowHeight + gapY;
                x = 0;
                rowHeight = 0;
            }
            x += cw + gapX;
            rowHeight = Math.max(rowHeight, ch);
            used = Math.max(used, x - gapX);
        }
        int h = y + rowHeight;
        setMeasuredDimension(resolveSize(Math.max(used, width), widthSpec),
                resolveSize(h, heightSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int width = r - l;
        int x = 0, y = 0, rowHeight = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            int cw = child.getMeasuredWidth();
            int ch = child.getMeasuredHeight();
            if (x > 0 && x + cw > width) {
                y += rowHeight + gapY;
                x = 0;
                rowHeight = 0;
            }
            child.layout(x, y, x + cw, y + ch);
            x += cw + gapX;
            rowHeight = Math.max(rowHeight, ch);
        }
    }
}
