package com.weavestars.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * The small glyphs used by the action menus.
 *
 * Drawn from paths rather than borrowed from a symbol font: an emoji or a
 * character like ⌕ lands as a hollow box on any ROM that ships a different
 * symbol set, and these are the only icons in the app that have to read
 * correctly on every device. Each one is described on a 24×24 grid and scaled
 * to whatever bounds the ImageView gives it.
 */
public final class Icons {

    public static final int RENAME = 1;
    public static final int PIN = 2;
    public static final int DELETE = 3;
    public static final int SEARCH = 4;
    public static final int SHARE = 5;
    public static final int CLEAR = 6;
    public static final int NEW = 7;
    public static final int COPY = 8;
    public static final int SELECT = 9;
    public static final int REPLY = 10;
    public static final int EMOJI = 11;
    public static final int PHOTO = 12;
    public static final int CMD = 13;
    /** Three horizontal dots: the overflow affordance on a 说说 card. */
    public static final int MORE = 14;
    /** Eye with a strike through it: 隐藏 / 取消隐藏. */
    public static final int HIDE = 15;
    public static final int EYE = 16;
    /** A speech bubble with a sparkle: 气泡装扮. */
    public static final int DECOR = 17;
    /** Circular arrow: the 日记 tab's 刷新 action. */
    public static final int REFRESH = 18;
    /** A page with a pencil: the 动态 tab's 发布 action. */
    public static final int PUBLISH = 19;
    /** Handset microphone: press-and-hold voice messages. */
    public static final int MIC = 20;
    /** A folded-corner document: send a file. */
    public static final int FILE = 21;
    /** Solid triangle: play a voice bubble. */
    public static final int PLAY = 22;
    /** Two bars: pause the voice bubble that is currently playing. */
    public static final int PAUSE = 30;
    /** Slim, text-free glyphs for the composer strip (QQ/WeChat look). */
    public static final int TOOL_EMOJI = 23;
    public static final int TOOL_PHOTO = 24;
    public static final int TOOL_CMD = 25;
    public static final int TOOL_FILE = 26;
    /** Cover sound: a speaker with waves, or with a slash through it. */
    public static final int VOLUME_ON = 27;
    public static final int VOLUME_OFF = 28;
    /** Top-bar 消息 button on the moments tab: her replies inbox. */
    public static final int MESSAGE = 29;

    /** Gear: the settings entry in the drawer corner. */
    public static final int GEAR = 31;
    /** The four profile-sheet marks. */
    public static final int CAKE = 32;
    public static final int LOCATION = 33;
    public static final int HEART = 34;
    public static final int STAR = 35;

    private Icons() {}

    /** Official Solar Bold Duotone icon name for one of the constants above. */
    public static String nameOf(int kind) {
        switch (kind) {
            case RENAME: return "pen-bold-duotone";
            case PIN: return "pin-bold-duotone";
            case DELETE: return "trash-bin-2-bold-duotone";
            case SEARCH: return "magnifier-bold-duotone";
            case SHARE: return "share-bold-duotone";
            case CLEAR: return "close-circle-bold-duotone";
            case NEW: return "add-circle-bold-duotone";
            case COPY: return "copy-bold-duotone";
            case SELECT: return "list-check-bold-duotone";
            case REPLY: return "reply-bold-duotone";
            case EMOJI: return "smile-circle-bold-duotone";
            case PHOTO: return "gallery-bold-duotone";
            case CMD: return "code-bold-duotone";
            case MORE: return "menu-dots-bold-duotone";
            case HIDE: return "eye-off-bold-duotone";
            case EYE: return "eye-bold-duotone";
            case DECOR: return "palette-bold-duotone";
            case REFRESH: return "refresh-bold-duotone";
            case PUBLISH: return "file-pen-bold-duotone";
            case MIC: return "microphone-bold-duotone";
            case FILE: return "paperclip-bold-duotone";
            case PLAY: return "play-bold-duotone";
            case PAUSE: return "pause-bold-duotone";
            case TOOL_EMOJI: return "smile-circle-bold-duotone";
            case TOOL_PHOTO: return "gallery-bold-duotone";
            case TOOL_CMD: return "code-bold-duotone";
            case TOOL_FILE: return "paperclip-bold-duotone";
            case VOLUME_ON: return "volume-bold-duotone";
            case VOLUME_OFF: return "volume-off-bold-duotone";
            case MESSAGE: return "chat-round-bold-duotone";
            case GEAR: return "settings-bold-duotone";
            case CAKE: return "cake-bold-duotone";
            case LOCATION: return "map-point-bold-duotone";
            case HEART: return "heart-bold-duotone";
            case STAR: return "star-bold-duotone";
            default: return "star-bold-duotone";
        }
    }

    public static Drawable of(Context c, int kind, int color) {
        return new Glyph(nameOf(kind), color);
    }

    /** Draw a Solar Bold Duotone icon directly by its official name. */
    public static Drawable named(Context c, String name, int color) {
        return new Glyph(name, color);
    }

    private static class Glyph extends Drawable {
        private static final int GHOST_ALPHA = 0x80;
        private final Paint solid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ghost = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final SolarPaths.Icon icon;

        Glyph(String name, int color) {
            solid.setStyle(Paint.Style.FILL);
            solid.setColor(color);
            ghost.setStyle(Paint.Style.FILL);
            ghost.setColor(color);
            ghost.setAlpha(GHOST_ALPHA);
            icon = SolarPaths.get(name);
        }

        @Override public void draw(Canvas canvas) {
            if (icon == null) return;
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height());
            if (s <= 0) return;
            canvas.save();
            canvas.translate(b.left + (b.width() - s) / 2f,
                    b.top + (b.height() - s) / 2f);
            float scale = s / 24f;
            canvas.scale(scale, scale);
            canvas.drawPath(icon.solid, solid);
            canvas.drawPath(icon.ghost, ghost);
            canvas.restore();
        }

        @Override public void setAlpha(int alpha) {
            solid.setAlpha(alpha);
            ghost.setAlpha((alpha * GHOST_ALPHA) / 255);
        }

        @Override public void setColorFilter(ColorFilter cf) {
            solid.setColorFilter(cf);
            ghost.setColorFilter(cf);
        }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
