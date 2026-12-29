package com.weavestars.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/**
 * Level-2 page on the Moments tab: 3D-styled memory star map rendered on a
 * plain Canvas (no WebGL, no external service). Star size = importance,
 * colour = category, distance from centre = importance; tap a star to read it.
 */
public final class StarMapPage {
    private final Context c;
    private final Theme t;
    private final TextView stats, cats, detail;
    private final StarCanvas canvas;
    private String who;
    private TextView[] pills;
    private String[] pillKeys = new String[0];
    private LinearLayout pillBar;

    private String[] dynamicWhos() {
        JSONArray cards = PersonaCard.all(c);
        String[] out = new String[cards.length()];
        for (int i = 0; i < cards.length(); i++) {
            JSONObject o = cards.optJSONObject(i);
            out[i] = o == null ? "" : o.optString("who", "");
        }
        return out;
    }

    public StarMapPage(Context c, Theme t) {
        this.c = c; this.t = t;
        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, 0, 0, 0);

        pillBar = new LinearLayout(c);
        pillBar.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(pillBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        rebuildPills();

        // Star map first, then the tapped-star detail right beneath it, so a
        // tap is visible without scrolling. Stats and actions go below.
        canvas = new StarCanvas(c);
        root.addView(canvas, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 320)));

        detail = Ui.text(c, "点一颗星，看她记住了什么", 13, t.text, false);
        detail.setPadding(Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12));
        detail.setBackground(Glass.liquid(c, t, Ui.dp(c, 18)));
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        dp.topMargin = Ui.dp(c, 10);
        root.addView(detail, dp);

        LinearLayout statRow = new LinearLayout(c);
        statRow.setOrientation(LinearLayout.HORIZONTAL);
        statRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        stats = Ui.text(c, "", 12, t.text, true);
        stats.setPadding(Ui.dp(c, 4), 0, Ui.dp(c, 4), 0);
        statRow.addView(stats, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView syncBtn = Ui.text(c, "提炼记忆", 12, t.primary, true);
        syncBtn.setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 10), Ui.dp(c, 6));
        syncBtn.setBackground(Ui.round(Ui.withAlpha(t.primary, 0x18), Ui.dp(c, 12)));
        syncBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { syncMemories(true); }
        });
        statRow.addView(syncBtn);
        LinearLayout.LayoutParams sr = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        sr.topMargin = Ui.dp(c, 12);
        root.addView(statRow, sr);

        cats = Ui.text(c, "", 11, t.subText, false);
        cats.setPadding(Ui.dp(c, 4), Ui.dp(c, 8), Ui.dp(c, 4), 0);
        root.addView(cats, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        scroll.addView(root);
        view = scroll;
        refresh();
        if (LocalMemoryGraph.all(c).length() == 0) syncMemories(false);
    }

    /** Extract memories from each role's own diary / 说说 on device. */
    private void syncMemories(final boolean manual) {
        new Thread(new Runnable() {
            @Override public void run() {
                int extracted = 0;
                String[] keys = dynamicWhos();
                for (int i = 0; i < keys.length; i++) {
                    if (keys[i].length() > 0)
                        extracted += LocalMemoryGraph.extractFromDiaryAndMoments(c, keys[i]);
                }
                final int ne = extracted;
                canvas.post(new Runnable() {
                    @Override public void run() {
                        refresh();
                        if (manual) android.widget.Toast.makeText(c,
                                "已提炼 " + ne + " 条记忆",
                                android.widget.Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }).start();
    }

    public final View view;

    /** (Re)build the role pills when persona cards change (e.g. after restore). */
    private void rebuildPills() {
        if (pillBar == null) return;
        pillBar.removeAllViews();
        String[] keys = dynamicWhos();
        pillKeys = keys;
        pills = new TextView[keys.length];
        if (keys.length > 0) {
            boolean found = false;
            for (String k : keys) if (k.equals(who)) { found = true; break; }
            if (!found) who = keys[0];
        } else who = "role";
        for (int i = 0; i < keys.length; i++) {
            final String wk = keys[i];
            TextView pill = Ui.text(c, LocalData.whoName(wk), 12, t.text, true);
            pill.setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 10), Ui.dp(c, 6));
            pill.setBackground(Ui.round(Ui.withAlpha(t.subText, 0x0e), Ui.dp(c, 12)));
            pill.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    who = wk;
                    paintPills();
                    refresh();
                    if (LocalMemoryGraph.countOwn(c, wk) == 0) {
                        syncMemories(false);
                    }
                }
            });
            pills[i] = pill;
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            pp.rightMargin = Ui.dp(c, 6);
            pillBar.addView(pill, pp);
        }
        paintPills();
    }

    private void syncPillsIfNeeded() {
        String[] keys = dynamicWhos();
        boolean changed = keys.length != pillKeys.length;
        for (int i = 0; !changed && i < keys.length; i++)
            if (!keys[i].equals(pillKeys[i])) changed = true;
        if (changed) rebuildPills();
    }

    private void paintPills() {
        String[] whoKeys = dynamicWhos();
        for (int i = 0; i < pills.length; i++) {
            boolean sel = whoKeys[i].equals(who);
            pills[i].setTextColor(sel ? Color.WHITE : t.text);
            pills[i].setBackground(Ui.round(sel ? t.primary
                    : Ui.withAlpha(t.subText, 0x0e), Ui.dp(c, 12)));
        }
    }

    public void refresh() {
        syncPillsIfNeeded();
        JSONArray all = LocalMemoryGraph.all(c);
        JSONArray arr = new JSONArray();
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.optJSONObject(i);
            if (o == null) continue;
            if (!LocalMemoryGraph.visibleTo(o, who)) continue;
            arr.put(o);
        }
        int n = arr.length();
        double sum = 0;
        int fading = 0;
        java.util.Map<String, Integer> byCat =
                new java.util.LinkedHashMap<String, Integer>();
        for (int i = 0; i < n; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            double imp = o.optDouble("importance", 0.5);
            sum += imp;
            if (imp < 0.3) fading++;
            String cat = o.optString("category", "记忆");
            byCat.put(cat, (byCat.containsKey(cat) ? byCat.get(cat) : 0) + 1);
        }
        StringBuilder sb = new StringBuilder();
        sb.append("共 ").append(n).append(" 颗星 · 平均重要度 ")
          .append(n > 0 ? Math.round(sum / n * 100) : 0).append("%");
        if (fading > 0) sb.append(" · 将淡忘 ").append(fading);
        if (n == 0) sb.append(" · 点右侧「提炼并导入记忆」");
        stats.setText(sb.toString());
        StringBuilder cb = new StringBuilder();
        for (java.util.Map.Entry<String, Integer> kv : byCat.entrySet())
            cb.append(kv.getKey()).append(" ").append(kv.getValue()).append("  ");
        cats.setText(cb.toString());
        canvas.setData(arr);
    }

    private final class StarCanvas extends View {
        private JSONArray data = new JSONArray();
        private final List<float[]> pts = new ArrayList<float[]>();
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        StarCanvas(Context c) { super(c); }

        void setData(JSONArray arr) {
            data = arr;
            invalidate();
        }

        @Override protected void onDraw(Canvas cv) {
            super.onDraw(cv);
            pts.clear();
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            p.setStyle(Paint.Style.FILL);
            p.setColor(Ui.withAlpha(t.subText, 0x14));
            cv.drawCircle(w / 2f, h / 2f, Math.min(w, h) * 0.44f, p);
            p.setColor(Ui.withAlpha(t.subText, 0x20));
            cv.drawCircle(w / 2f, h / 2f, Math.min(w, h) * 0.28f, p);

            int n = data.length();
            List<Integer> order = new ArrayList<Integer>();
            for (int i = 0; i < n; i++) order.add(i);
            // Draw faint stars first, bright important ones on top.
            java.util.Collections.sort(order, new java.util.Comparator<Integer>() {
                @Override public int compare(Integer a, Integer b) {
                    return Double.compare(data.optJSONObject(a).optDouble("importance", 0.5),
                            data.optJSONObject(b).optDouble("importance", 0.5));
                }
            });
            float cx = w / 2f, cy = h / 2f;
            float maxR = Math.min(w, h) * 0.42f;
            for (Integer idx : order) {
                JSONObject o = data.optJSONObject(idx);
                if (o == null) continue;
                double imp = o.optDouble("importance", 0.5);
                int hash = Math.abs(o.optString("id", String.valueOf(idx)).hashCode());
                double angle = (hash % 3600) / 1800.0 * Math.PI;
                double rad = maxR * (1.08 - Math.min(1.0, imp) * 0.85)
                        * (0.45 + (hash % 100) / 140.0);
                float x = (float) (cx + Math.cos(angle) * rad);
                float y = (float) (cy + Math.sin(angle) * rad * 0.85);
                float r = (3.2f + (float) imp * 6.0f) * c.getResources().getDisplayMetrics().density;
                int col = categoryColor(o.optString("category", "记忆"));
                p.setStyle(Paint.Style.FILL);
                p.setColor(Ui.withAlpha(col, (int) (38 + imp * 44)));
                cv.drawCircle(x, y, r * 1.9f, p);
                p.setColor(col);
                p.setAlpha((int) (180 + imp * 75));
                cv.drawCircle(x, y, r, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1f, c.getResources().getDisplayMetrics().density));
                p.setColor(Ui.withAlpha(0xFFFFFFFF, 0xBB));
                cv.drawCircle(x, y, r, p);
                pts.add(new float[]{x, y, r, idx});
            }
            p.setStyle(Paint.Style.FILL);
            p.setAlpha(255);
        }

        private int categoryColor(String cat) {
            if (cat == null || cat.length() == 0) cat = "记忆";
            if (cat.contains("偏好") || cat.contains("亲密") || cat.contains("撒娇") || cat.contains("告白"))
                return 0xFFE0528E;
            if (cat.contains("身份") || cat.contains("核对") || cat.contains("确认") || cat.contains("归属"))
                return 0xFF4B84EC;
            if (cat.contains("约定") || cat.contains("计划") || cat.contains("生日"))
                return 0xFF9B6BEA;
            if (cat.contains("吃饭") || cat.contains("做饭") || cat.contains("日常") || cat.contains("问候"))
                return 0xFF2BAE8F;
            if (cat.contains("危机") || cat.contains("情绪") || cat.contains("道歉"))
                return 0xFFE38B3C;
            int[] pal = {0xFF6C6FE0, 0xFFE0528E, 0xFF4B84EC,
                    0xFF2BAE8F, 0xFFE38B3C, 0xFF9B6BEA};
            return pal[Math.abs(cat.hashCode()) % pal.length];
        }

        @Override public boolean onTouchEvent(MotionEvent ev) {
            if (ev.getAction() == MotionEvent.ACTION_UP) {
                float x = ev.getX(), y = ev.getY();
                float best = 1e9f;
                int hit = -1;
                for (float[] pt : pts) {
                    float d = (pt[0] - x) * (pt[0] - x) + (pt[1] - y) * (pt[1] - y);
                    if (d < best && d <= (pt[2] + Ui.dp(c, 14)) * (pt[2] + Ui.dp(c, 14))) {
                        best = d; hit = (int) pt[3];
                    }
                }
                if (hit >= 0) {
                    JSONObject o = data.optJSONObject(hit);
                    if (o != null) {
                        String text = o.optString("text", "");
                        detail.setText("【" + o.optString("category", "记忆")
                                + " · 重要度 " + Math.round(o.optDouble("importance", 0.5) * 100)
                                + "%】\n" + text);
                    }
                }
            }
            return true;
        }
    }
}
