package com.weavestars.app;

import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Level-2 page on the Moments tab: two balance cards (chat model / voice). */
public final class BalancePage {
    private final Context c;
    private final Theme t;
    private final TextView mainNum, voiceNum, mainOut, voiceOut, mainInfo, voiceInfo;
    private final EditText eCustom;

    public BalancePage(final Context c, Theme t) {
        this.c = c; this.t = t;
        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, 0, 0, 0);

        // Card 1: main chat model
        LinearLayout main = card();
        main.addView(title("主对话模型余额"));
        mainNum = Ui.text(c, "正在查询…", 22, t.primary, true);
        mainNum.setPadding(0, Ui.dp(c, 2), 0, Ui.dp(c, 4));
        main.addView(mainNum);
        mainInfo = Ui.text(c, "", 11, t.subText, false);
        main.addView(mainInfo);
        mainOut = Ui.text(c, "", 11, t.subText, false);
        mainOut.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 6));
        main.addView(mainOut);
        main.addView(btn("刷新主模型余额", new View.OnClickListener() {
            @Override public void onClick(View v) { queryMain(); }
        }));
        main.addView(Ui.text(c, "自定义余额查询地址（可选，留空自动识别厂商）", 11, t.subText, false),
                lp(Ui.dp(c, 10), Ui.dp(c, 4)));
        eCustom = new EditText(c);
        eCustom.setText(Store.p(c).getString("local_balance_url", ""));
        eCustom.setHint("https://.../user/balance");
        eCustom.setTextSize(12);
        eCustom.setTextColor(t.text);
        eCustom.setSingleLine(true);
        eCustom.setBackground(Ui.round(Ui.withAlpha(t.subText, 0x0c), Ui.dp(c, 14)));
        eCustom.setPadding(Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8));
        main.addView(eCustom);
        root.addView(main, lp(0, Ui.dp(c, 12)));

        // Card 2: voice service
        LinearLayout voice = card();
        voice.addView(title("语音服务余额"));
        voiceNum = Ui.text(c, "正在查询…", 22, t.primary, true);
        voiceNum.setPadding(0, Ui.dp(c, 2), 0, Ui.dp(c, 4));
        voice.addView(voiceNum);
        voiceInfo = Ui.text(c, "", 11, t.subText, false);
        voice.addView(voiceInfo);
        voiceOut = Ui.text(c, "", 11, t.subText, false);
        voiceOut.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 6));
        voice.addView(voiceOut);
        voice.addView(btn("刷新语音服务余额", new View.OnClickListener() {
            @Override public void onClick(View v) { queryVoice(); }
        }));
        root.addView(voice, lp(0, Ui.dp(c, 12)));

        root.addView(Ui.text(c,
                "已按填写的接口地址自动识别厂商并查询；余额接口各家私有，没有统一标准，"
                + "未开放余额查询的厂商会明确提示，可到对应控制台查看。",
                11, t.subText, false), lp(0, 0));
        scroll.addView(root);
        view = scroll;
        refreshInfo();
    }

    public final View view;

    /** Refresh the endpoint summary and auto-query both services. */
    public void refreshInfo() {
        String base = LocalBrain.baseUrl(c);
        String key = LocalBrain.apiKey(c);
        mainInfo.setText("接口 " + (base.length() > 0 ? base : "未填")
                + "\n模型 " + LocalBrain.model(c)
                + " · Key " + prefix(key));
        String vb = LocalVoice.voiceBase(c);
        String vk = LocalVoice.voiceKey(c);
        voiceInfo.setText("接口 " + (vb.length() > 0 ? vb : "未填")
                + "\nTTS " + LocalVoice.ttsModel(c)
                + " · ASR " + LocalVoice.asrModel(c)
                + " · Key " + prefix(vk));
        queryMain();
        queryVoice();
    }

    private static String prefix(String k) {
        String s = k == null ? "" : k;
        return s.length() > 0 ? s.substring(0, Math.min(6, s.length())) + "***" : "未填";
    }

    private void queryMain() {
        Store.p(c).edit().putString("local_balance_url",
                eCustom.getText().toString().trim()).apply();
        final String url = eCustom.getText().toString().trim();
        mainNum.setText("正在查询…");
        mainNum.setTextSize(22);
        mainNum.setTextColor(t.primary);
        mainOut.setText("");
        run(new Runnable() {
            @Override public void run() {
                final LocalBalance.Result r = url.length() > 0
                        ? LocalBalance.queryUrlResult(c, url, LocalBrain.apiKey(c))
                        : LocalBalance.queryResult(c, LocalBrain.baseUrl(c), LocalBrain.apiKey(c));
                post(mainNum, mainOut, r);
            }
        });
    }

    private void queryVoice() {
        voiceNum.setText("正在查询…");
        voiceNum.setTextSize(22);
        voiceNum.setTextColor(t.primary);
        voiceOut.setText("");
        run(new Runnable() {
            @Override public void run() {
                final LocalBalance.Result r = LocalBalance.queryResult(c,
                        LocalVoice.voiceBase(c), LocalVoice.voiceKey(c));
                post(voiceNum, voiceOut, r);
            }
        });
    }

    private void run(Runnable r) { new Thread(r).start(); }

    private void post(final TextView num, final TextView out, final LocalBalance.Result r) {
        view.post(new Runnable() {
            @Override public void run() {
                num.setText(r.headline);
                if (r.hasAmount) {
                    num.setTextSize(26);
                    num.setTextColor(t.primary);
                } else {
                    num.setTextSize(14);
                    num.setTextColor(t.text);
                }
                out.setText(r.detail);
            }
        });
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(Glass.liquid(c, t, Ui.dp(c, 20)));
        l.setPadding(Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14));
        return l;
    }

    private TextView title(String s) {
        TextView tv = Ui.text(c, s, 14, t.text, true);
        tv.setPadding(0, 0, 0, Ui.dp(c, 6));
        return tv;
    }

    private Button btn(String s, View.OnClickListener o) {
        Button b = new Button(c);
        b.setText(s);
        b.setTextSize(12);
        b.setTextColor(t.primary);
        b.setBackground(Ui.round(Ui.withAlpha(t.primary, 0x18), Ui.dp(c, 14)));
        b.setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 10), Ui.dp(c, 6));
        Ui.press(b);
        b.setOnClickListener(o);
        return b;
    }

    private LinearLayout.LayoutParams lp(int top, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = top; p.bottomMargin = bottom;
        return p;
    }
}
