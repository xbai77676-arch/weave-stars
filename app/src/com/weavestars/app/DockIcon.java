package com.weavestars.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Solar Bold Duotone filled glyph for the floating dock (24x24 grid). */
public class DockIcon extends View {

    public static final int MESSAGE = 0;
    public static final int DIARY = 1;
    public static final int MOMENTS = 2;
    public static final int SETTINGS = 3;

    private final int type;
    private final Paint solid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ghost = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int color = Color.GRAY;
    private boolean active = false;

    public DockIcon(Context c, int type) {
        super(c);
        this.type = type;
        solid.setStyle(Paint.Style.FILL);
        ghost.setStyle(Paint.Style.FILL);
        ghost.setAlpha(0x80);
    }

    public void setState(boolean on, int activeColor, int idleColor) {
        active = on;
        color = on ? activeColor : idleColor;
        solid.setColor(color);
        ghost.setColor(color);
        invalidate();
    }

    public boolean isActive() { return active; }

    /** Kept for compatibility; artwork is no longer used on the dock. */
    public void setArt(Object light, Object dark) { invalidate(); }

    public void setDarkTheme(boolean dark) { invalidate(); }

    private String solarName() {
        switch (type) {
            case MESSAGE: return "chat-round-bold-duotone";
            case DIARY: return "book-bold-duotone";
            case MOMENTS: return "sparkles-bold-duotone";
            default: return "settings-bold-duotone";
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        SolarPaths.Icon icon = SolarPaths.get(solarName());
        if (icon == null) return;
        float s = Math.min(getWidth(), getHeight());
        if (s <= 0) return;
        canvas.save();
        canvas.translate((getWidth() - s) / 2f, (getHeight() - s) / 2f);
        float scale = s / 24f;
        canvas.scale(scale, scale);
        canvas.drawPath(icon.solid, solid);
        canvas.drawPath(icon.ghost, ghost);
        canvas.restore();
    }
}
