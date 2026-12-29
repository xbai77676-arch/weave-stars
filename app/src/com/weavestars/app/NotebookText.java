package com.weavestars.app;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.text.Layout;

/**
 * A diary body laid out like a real notebook page: a red margin rule down the
 * left and one horizontal rule under every line of text.
 *
 * The writing starts at the top of the page, indented by two full-width
 * characters at the head of each paragraph — the way a hand-written entry
 * begins. No blank lines are reserved above the text: the indent is what marks
 * the opening, not an empty band.
 *
 * The rules are drawn from {@link Layout} baselines rather than from a fixed
 * grid, which is why the text sits exactly on them no matter how many lines
 * the entry runs to.
 */
public class NotebookText extends android.widget.TextView {

    /** The indent a paragraph opens with: two ideographic spaces. */
    private static final String INDENT = "\u3000\u3000";

    private final Paint rule = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint margin = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int marginColor;
    private final int gap;

    public NotebookText(Activity a, Theme t) {
        super(a);
        setTextColor(t.text);
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
        setLineSpacing(Ui.dp(a, 10), 1f);
        setIncludeFontPadding(false);
        gap = Ui.dp(a, 5);

        rule.setStrokeWidth(Math.max(1f, Ui.dp(a, 1) * 0.75f));
        rule.setColor(t.isDark ? 0x26FFFFFF : 0x1F6E93B8);

        margin.setStrokeWidth(Math.max(1f, Ui.dp(a, 1)));
        // Opaque white here on purpose: the paint alpha would otherwise be
        // multiplied into the shader and wash the margin rule out entirely.
        margin.setColor(0xFFFFFFFF);
        marginColor = t.isDark ? 0x42FF9A8A : 0x40D2695E;

        setPadding(Ui.dp(a, 32), Ui.dp(a, 9), Ui.dp(a, 13), Ui.dp(a, 18));
    }

    /**
     * Writes the body the way it would be written by hand: every paragraph
     * opens with a two-character indent. Full-width ideographic spaces are
     * used rather than "\t" or margins so the gap is exactly two Chinese
     * characters wide and the indent lands on the ruled lines like the rest of
     * the text.
     */
    public void setNotebookText(String raw) {
        String text = raw == null ? "" : raw.replace("\r\n", "\n").trim();
        String[] paras = text.split("\n", -1);
        StringBuilder sb = new StringBuilder(text.length() + paras.length * 2);
        for (int i = 0; i < paras.length; i++) {
            if (i > 0) sb.append('\n');
            String para = paras[i];
            int k = 0;
            while (k < para.length()
                    && (para.charAt(k) == ' ' || para.charAt(k) == '\u3000')) {
                k++;
            }
            if (k >= para.length()) continue;   // blank line: leave it empty
            sb.append(INDENT).append(para.substring(k));
        }
        setText(sb.toString());
    }

    @Override
    protected void onDraw(Canvas canvas) {
        drawRules(canvas);
        super.onDraw(canvas);
    }

    private void drawRules(Canvas canvas) {
        int h = getHeight();
        int w = getWidth();
        if (h <= 0 || w <= 0) return;

        Layout l = getLayout();
        int step;
        int firstBaseline;
        if (l != null && l.getLineCount() > 0) {
            step = l.getLineCount() > 1
                    ? l.getLineBaseline(1) - l.getLineBaseline(0)
                    : getLineHeight();
            firstBaseline = l.getLineBaseline(0);
        } else {
            step = getLineHeight();
            firstBaseline = getPaddingTop() + step;
        }
        if (step <= 0) return;

        float desc = getPaint().getFontMetrics().descent;
        float first = firstBaseline + desc + gap;
        int left = Ui.dp(getContext(), 12);
        int right = w - Ui.dp(getContext(), 12);

        // From the first line down to the foot of the card…
        for (float y = first; y <= h - Ui.dp(getContext(), 2); y += step) {
            canvas.drawLine(left, y, right, y, rule);
        }
        // …and one rule above the first line, so the page reads as ruled
        // paper rather than text floating on a card.
        float above = first - step;
        if (above >= Ui.dp(getContext(), 2)) {
            canvas.drawLine(left, above, right, above, rule);
        }

        // The binding rule fades in and out instead of starting and stopping
        // at two hard endpoints — it should feel printed into the paper.
        float mx = getPaddingLeft() - Ui.dp(getContext(), 10);
        float top = Ui.dp(getContext(), 8);
        float bottom = h - Ui.dp(getContext(), 8);
        if (bottom > top) {
            int clear = marginColor & 0x00FFFFFF;
            margin.setShader(new LinearGradient(0, top, 0, bottom,
                    new int[] { clear, marginColor, marginColor, clear },
                    new float[] { 0f, 0.14f, 0.86f, 1f },
                    Shader.TileMode.CLAMP));
            canvas.drawLine(mx, top, mx, bottom, margin);
        }
    }
}
