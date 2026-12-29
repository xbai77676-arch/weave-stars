package com.weavestars.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Locale;

/**
 * Level-2 page on the Moments tab: toggle and tune the brain's plugins
 * (memory / diary / moments / mood) and the proactive message rules.
 */
public final class PluginsPage {
    private final Context c;
    private final Theme t;
    private CheckBox mOn, dOn, sOn, moodOn, vOn, wOn, rOn, pOn, gpOn;
    private CheckBox imgOn, vidOn;
    private CheckBox stOn, stRoleOn;
    private TextView stCount;
    private final Runnable onOpenStickers;
    private EditText[] imgFields = new EditText[3];
    private EditText[] vidFields = new EditText[3];
    private EditText mLimit, dLimit, dDays, sLimit;
    private EditText pStart, pEnd, pInterval, pCool, pWave;
    private SeekBar vRatio;
    private TextView vRatioLabel;
    private AutoFields dAuto, sAuto;
    private CheckBox sStickerOn;

    /** Auto-publish controls shared by the diary and moments plugin cards. */
    private static final class AutoFields {
        CheckBox on;
        TextView modeBtn;
        EditText hour, from, to, max;
        LinearLayout fixedRow, rangeRow;
        String mode = "fixed";

        void setMode(String m) {
            mode = "random".equals(m) ? "random" : "fixed";
            modeBtn.setText("random".equals(mode) ? "随机时段" : "定时");
            fixedRow.setVisibility("fixed".equals(mode) ? View.VISIBLE : View.GONE);
            rangeRow.setVisibility("random".equals(mode) ? View.VISIBLE : View.GONE);
        }
    }

    public PluginsPage(Context c, Theme t) {
        this(c, t, null);
    }

    public PluginsPage(Context c, Theme t, Runnable onOpenStickers) {
        this.c = c; this.t = t; this.onOpenStickers = onOpenStickers;
        JSONObject cfg = LocalPlugins.config(c);
        JSONObject mem = cfg.optJSONObject("memory");
        JSONObject dia = cfg.optJSONObject("diary");
        JSONObject mom = cfg.optJSONObject("moments");
        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, 0, 0, 0);

        root.addView(Ui.text(c, "插件决定她每轮对话能想起什么、查到什么，以及日记和说说怎么自动发布。",
                12, t.subText, false), lp(0, Ui.dp(c, 10)));

        // 记忆插件：对话注入总开关 + 日记/说说的注入说明与条数
        LinearLayout mCard = card();
        mOn = check("记忆插件", mem != null && mem.optBoolean("on", true));
        mCard.addView(mOn);
        mCard.addView(Ui.text(c, "总开关：关闭后记忆、日记、说说的对话注入和自动发布都会停用。",
                11, t.subText, false));
        LinearLayout mr = row();
        mr.addView(Ui.text(c, "最多带几条", 12, t.text, false), rowLp());
        mLimit = num(mem != null ? mem.optInt("limit", 24) : 24);
        mr.addView(mLimit, bubbleLp(10));
        mCard.addView(mr, lp(Ui.dp(c, 6), 0));
        mCard.addView(Ui.text(c, "带出她最近写进本子的私密日记；下方可单独设置自动写日记。",
                11, t.subText, false), lp(Ui.dp(c, 10), 0));
        LinearLayout dr = row();
        dr.addView(Ui.text(c, "最近几天", 12, t.text, false), rowLp());
        dDays = num(dia != null ? dia.optInt("days", 7) : 7);
        dr.addView(dDays, bubbleLp(10));
        dr.addView(Ui.text(c, "注入条数", 12, t.text, false), bubbleLp(10));
        dLimit = num(dia != null ? dia.optInt("limit", 8) : 8);
        dr.addView(dLimit, bubbleLp(10));
        mCard.addView(dr, lp(Ui.dp(c, 6), 0));
        mCard.addView(Ui.text(c, "记得自己最近发过哪些说说；下方可单独设置自动发说说。",
                11, t.subText, false), lp(Ui.dp(c, 10), 0));
        LinearLayout sr = row();
        sr.addView(Ui.text(c, "最近几条", 12, t.text, false), rowLp());
        sLimit = num(mom != null ? mom.optInt("limit", 6) : 6);
        sr.addView(sLimit, bubbleLp(10));
        mCard.addView(sr, lp(Ui.dp(c, 6), 0));
        root.addView(mCard, lp(Ui.dp(c, 8), 0));

        // 日记插件：自动发布开关与时段
        LinearLayout dCard = card();
        dOn = check("日记插件", dia != null && dia.optBoolean("on", true));
        dCard.addView(dOn);
        dAuto = autoBlock(dCard, dia, "自动写日记", true, "fixed", 22, 9, 22, 1);
        root.addView(dCard, lp(Ui.dp(c, 8), 0));

        // 说说插件：自动发布开关与时段
        LinearLayout sCard = card();
        sOn = check("说说插件", mom != null && mom.optBoolean("on", true));
        sCard.addView(sOn);
        sAuto = autoBlock(sCard, mom, "自动发说说", false, "random", 15, 9, 22, 1);
        sStickerOn = check("发说说自带表情包",
                mom != null && mom.optBoolean("sticker_on", false));
        sCard.addView(sStickerOn);
        sCard.addView(Ui.text(c, "角色发说说时按文字匹配表情包标签，匹配不到就随机附一张；"
                + "表情包库为空则不附加。", 11, t.subText, false));
        root.addView(sCard, lp(Ui.dp(c, 8), 0));

        // 心情插件
        JSONObject mood = cfg.optJSONObject("mood");
        LinearLayout moodCard = card();
        moodOn = check("心情插件", mood == null || mood.optBoolean("on", true));
        moodCard.addView(moodOn);
        moodCard.addView(Ui.text(c, "注入此刻心情、原因和隔了多久没说话。",
                11, t.subText, false));
        root.addView(moodCard, lp(Ui.dp(c, 8), 0));

        // 语音插件：角色文字回复被画成语音条的占比（0 不发，1 每条都发）
        JSONObject voice = cfg.optJSONObject("voice");
        LinearLayout vCard = card();
        vOn = check("语音插件", voice == null || voice.optBoolean("on", true));
        vCard.addView(vOn);
        vCard.addView(Ui.text(c, "按占比把角色的文字回复变成可播放的语音条；"
                + "0 不发语音，1 每条都发。", 11, t.subText, false));
        double initRatio = Math.max(0, Math.min(1,
                voice == null ? 0.30 : voice.optDouble("ratio", 0.30)));
        vRatioLabel = Ui.text(c, ratioLabel(initRatio), 12, t.primary, true);
        vCard.addView(vRatioLabel, lp(Ui.dp(c, 8), 0));
        vRatio = new SeekBar(c);
        vRatio.setMax(100);
        vRatio.setProgress((int) Math.round(initRatio * 100));
        ColorStateList tint = ColorStateList.valueOf(t.primary);
        vRatio.setProgressTintList(tint);
        vRatio.setThumbTintList(tint);
        vRatio.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                vRatioLabel.setText(ratioLabel(p / 100.0));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        vCard.addView(vRatio, lp(Ui.dp(c, 4), 0));
        vOn.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                vRatio.setEnabled(on);
                vRatioLabel.setEnabled(on);
            }
        });
        vRatio.setEnabled(vOn.isChecked());
        vRatioLabel.setEnabled(vOn.isChecked());
        root.addView(vCard, lp(Ui.dp(c, 8), 0));

        // 联网搜索插件
        JSONObject web = cfg.optJSONObject("web_search");
        LinearLayout wCard = card();
        wOn = check("联网搜索", web == null || web.optBoolean("on", true));
        wCard.addView(wOn);
        wCard.addView(Ui.text(c, "问到今天的新闻、天气、价格时先联网查再回答。",
                11, t.subText, false));
        root.addView(wCard, lp(Ui.dp(c, 8), 0));

        // 说说互动回应插件
        LinearLayout rCard = card();
        rOn = check("说说互动 AI 回应", LocalPlugins.momentsReplyOn(c));
        rCard.addView(rOn);
        rCard.addView(Ui.text(c, "点赞、留言后由这条说说的作者现场回应。",
                11, t.subText, false));
        root.addView(rCard, lp(Ui.dp(c, 8), 0));

        // 表情包插件：用户导入管理，角色调用单独开关（默认开，可随时关）
        JSONObject st = cfg.optJSONObject("stickers");
        LinearLayout stCard = card();
        stOn = check("表情包插件", st == null || st.optBoolean("on", true));
        stCard.addView(stOn);
        stCard.addView(Ui.text(c, "导入 PNG / JPG / WEBP / BMP / GIF 图片或 ZIP 包，"
                + "聊天输入栏可直接发；表情包纯本地保存，可用「打包备份」单独导出。", 11, t.subText, false));
        stCount = Ui.text(c, "", 11, t.primary, false);
        stCard.addView(stCount, lp(Ui.dp(c, 6), 0));
        stRoleOn = check("允许角色调用表情包", st == null || st.optBoolean("role_on", true));
        stRoleOn.setEnabled(stOn.isChecked());
        stOn.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                stRoleOn.setEnabled(on);
            }
        });
        stCard.addView(stRoleOn, lp(Ui.dp(c, 4), 0));
        LinearLayout stRow = row();
        TextView stImport = btn("导入图片 / ZIP", Ui.withAlpha(t.primary, 0x18), t.primary);
        stImport.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                ((android.app.Activity) c).startActivityForResult(
                        StickerStore.pickIntent(), MainActivity.REQ_STICKER_IMPORT);
            }
        });
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        stRow.addView(stImport, stLp);
        TextView stManage = btn("管理表情包", Ui.withAlpha(t.primary, 0x18), t.primary);
        stManage.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (onOpenStickers != null) onOpenStickers.run();
            }
        });
        LinearLayout.LayoutParams stRp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        stRp.leftMargin = Ui.dp(c, 8);
        stRow.addView(stManage, stRp);
        stCard.addView(stRow, lp(Ui.dp(c, 8), 0));
        root.addView(stCard, lp(Ui.dp(c, 8), 0));
        refreshStickerCount();

        // 主动消息规则
        JSONObject pro = LocalPlugins.proactive(c);
        LinearLayout pCard = card();
        pOn = check("主动消息", pro.optBoolean("on", true));
        pCard.addView(pOn);
        pCard.addView(Ui.text(c, "按规则定时主动找主人。", 11, t.subText, false));
        pCard.addView(labelRow("开始时间", pStart = num(pro.optInt("startHour", 8))),
                lp(Ui.dp(c, 6), 0));
        pCard.addView(labelRow("结束时间", pEnd = num(pro.optInt("endHour", 24))),
                lp(Ui.dp(c, 6), 0));
        pCard.addView(labelRow("间隔分钟", pInterval = num(pro.optInt("intervalMin", 30))),
                lp(Ui.dp(c, 6), 0));
        pCard.addView(labelRow("冷却时间", pCool = num(pro.optInt("cooldownHours", 2))),
                lp(Ui.dp(c, 6), 0));
        pCard.addView(labelRow("每波最多", pWave = num(pro.optInt("maxPerWave", 5))),
                lp(Ui.dp(c, 6), 0));
        Button tryOne = btn("试发一条主动消息", Ui.withAlpha(t.primary, 0x18), t.primary);
        tryOne.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { tryProactive(); }
        });
        pCard.addView(tryOne, lp(Ui.dp(c, 10), 0));
        root.addView(pCard, lp(Ui.dp(c, 8), 0));

        LinearLayout gpCard = card();
        gpOn = check("群聊主动消息", LocalPlugins.groupProactiveOn(c));
        gpCard.addView(gpOn);
        gpCard.addView(Ui.text(c, "定时在群里主动开口。", 11, t.subText, false));
        Button tryGroup = btn("试发一条群聊主动消息", Ui.withAlpha(t.primary, 0x18), t.primary);
        tryGroup.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { tryGroupProactive(); }
        });
        gpCard.addView(tryGroup, lp(Ui.dp(c, 10), 0));
        root.addView(gpCard, lp(Ui.dp(c, 8), 0));

        // 图片生成插件：独立开关 + 独立接口/Key/模型，预设只做快捷填充
        JSONObject img = cfg.optJSONObject("image_gen");
        imgOn = check("图片生成插件", img != null && img.optBoolean("on", false));
        root.addView(genCard(imgOn, imgFields, img,
                "打开后角色可调用生图工具，图片在后台画，画好自动发到对话里，不会弹超时。"
                + "地址、Key、模型留空则继承主对话接口；接口地址可原样填中转站给的完整路径。"
                + "★ 模型名要填平台上的「完整模型 ID」（带「组织/」前缀），"
                + "例如 OpenMOSS-Team/MOSS-Image、Qwen/Qwen-Image；不知道就去平台模型广场点「复制模型 ID」，"
                + "只填 MOSS-Image 会提示模型不存在。订阅 Key 不限格式。",
                IMAGE_PRESETS), lp(Ui.dp(c, 8), 0));

        // 视频生成插件：独立开关 + 独立接口/Key/模型，后台生成后发到对话
        JSONObject vid = cfg.optJSONObject("video_gen");
        vidOn = check("视频生成插件", vid != null && vid.optBoolean("on", false));
        root.addView(genCard(vidOn, vidFields, vid,
                "打开后角色可调用视频生成工具，后台做好后直接发到对话里，一般要几分钟，不会弹超时。"
                + "地址、Key、模型留空则继承主对话接口；支持完整接口地址原样填写。"
                + "★ 模型名同样要填平台上的「完整模型 ID」（带「组织/」前缀），"
                + "不知道就去平台模型广场点「复制模型 ID」。订阅 Key 不限格式。",
                VIDEO_PRESETS), lp(Ui.dp(c, 8), 0));

        Button save = btn("保存插件设置", t.primary, Color.WHITE);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { save(); }
        });
        root.addView(save, lp(Ui.dp(c, 14), 0));

        scroll.addView(root);
        view = scroll;
    }

    public final View view;

    /** Quick-fill presets only; any OpenAI-compatible or local model also works. */
    private static final String[][] IMAGE_PRESETS = {
        { "腾讯混元 3.5", "https://tokenhub.tencentmaas.com/v1/wand/hunyuan-image/generation", "", "hy-image-v3.5" },
        { "硅基流动 MOSS-Image", "https://api.siliconflow.cn/v1/images/generations", "", "OpenMOSS-Team/MOSS-Image" },
        { "硅基流动 Qwen-Image", "https://api.siliconflow.cn/v1/images/generations", "", "Qwen/Qwen-Image" },
        { "Gemini 生图", "https://generativelanguage.googleapis.com/v1beta", "", "gemini-2.5-flash-image" },
        { "OpenAI 生图", "https://api.openai.com/v1", "", "gpt-image-1" },
        { "MiniMax 生图", "https://api.minimax.chat/v1", "", "image-01" },
        { "本地 / 自定义（清空地址与模型）", "", "", "" }
    };
    private static final String[][] VIDEO_PRESETS = {
        { "Seedance 2.6", "https://ark.cn-beijing.volces.com/api/v3", "", "seedance-2.6" },
        { "MiniMax H3", "https://api.minimax.chat/v1", "", "MiniMax-H3" },
        { "OpenAI 视频", "https://api.openai.com/v1", "", "sora-2" },
        { "本地 / 自定义（清空地址与模型）", "", "", "" }
    };

    /** One generation plugin card: toggle + independent endpoint / key / model. */
    private LinearLayout genCard(CheckBox on, final EditText[] fields,
                                 JSONObject sec, String desc,
                                 final String[][] presets) {
        LinearLayout card = card();
        card.addView(on);
        card.addView(Ui.text(c, desc, 11, t.subText, false), lp(Ui.dp(c, 6), 0));
        fields[0] = genField(sec == null ? "" : sec.optString("baseUrl", ""),
                "接口地址（留空同主接口）", false);
        fields[1] = genField(sec == null ? "" : sec.optString("apiKey", ""),
                "API Key / 订阅 Key（任意格式，留空同主接口）", true);
        fields[2] = genField(sec == null ? "" : sec.optString("model", ""),
                "模型名（留空同主接口）", false);
        card.addView(Ui.text(c, "接口地址（留空同主接口，可填完整路径）",
                11, t.text, false), lp(Ui.dp(c, 8), 0));
        card.addView(fields[0], lp(Ui.dp(c, 3), 0));
        card.addView(Ui.text(c, "API Key / 订阅 Key（任意格式，留空同主接口）",
                11, t.text, false), lp(Ui.dp(c, 6), 0));
        card.addView(fields[1], lp(Ui.dp(c, 3), 0));
        card.addView(Ui.text(c, "模型名（填完整 ID，带「组织/」前缀；留空同主接口）",
                11, t.text, false), lp(Ui.dp(c, 6), 0));
        card.addView(fields[2], lp(Ui.dp(c, 3), 0));

        LinearLayout tools = row();
        TextView imp = miniBtn("导入订阅 / 模型预设 ▾");
        imp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (c instanceof android.app.Activity) {
                    SubImportDialog.open((android.app.Activity) c, t,
                            "订阅导入与模型预设", fields, presets);
                }
            }
        });
        tools.addView(imp);
        card.addView(tools, lp(Ui.dp(c, 8), 0));

        on.setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                for (int i = 0; i < fields.length; i++) fields[i].setEnabled(on);
            }
        });
        for (int i = 0; i < fields.length; i++) fields[i].setEnabled(on.isChecked());
        return card;
    }

    private EditText genField(String val, String hint, boolean secret) {
        EditText e = new EditText(c);
        e.setText(val == null ? "" : val);
        e.setHint(hint);
        e.setTextColor(t.text);
        e.setHintTextColor(Ui.withAlpha(t.subText, 0x99));
        e.setTextSize(12);
        e.setSingleLine(true);
        e.setInputType(secret
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT);
        e.setBackground(Ui.outlineChip(Ui.withAlpha(t.subText, 0x0c),
                Ui.withAlpha(t.subText, 0x22), Ui.dp(c, 12)));
        e.setPadding(Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8));
        return e;
    }

    /** Build the shared auto-publish setting block inside a plugin card. */
    private AutoFields autoBlock(LinearLayout parent, JSONObject sec, String title,
            boolean defOn, String defMode, int defHour,
            int defFrom, int defTo, int defMax) {
        final AutoFields f = new AutoFields();
        parent.addView(Ui.text(c, "自动发布", 12, t.primary, true), lp(Ui.dp(c, 10), 0));
        f.on = check(title, sec == null ? defOn : sec.optBoolean("auto_on", defOn));
        f.on.setTextSize(13);
        parent.addView(f.on, lp(Ui.dp(c, 2), 0));

        LinearLayout modeRow = row();
        modeRow.addView(Ui.text(c, "发布方式", 12, t.text, false), rowLp());
        f.modeBtn = miniBtn("定时");
        f.modeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                f.setMode("fixed".equals(f.mode) ? "random" : "fixed");
            }
        });
        modeRow.addView(f.modeBtn, bubbleLp(10));
        parent.addView(modeRow, lp(Ui.dp(c, 8), 0));

        f.fixedRow = row();
        f.fixedRow.addView(Ui.text(c, "定时小时", 12, t.text, false), rowLp());
        f.hour = num(sec == null ? defHour : sec.optInt("auto_hour", defHour));
        f.fixedRow.addView(f.hour, bubbleLp(10));
        parent.addView(f.fixedRow, lp(Ui.dp(c, 6), 0));

        f.rangeRow = row();
        f.rangeRow.addView(Ui.text(c, "随机时段", 12, t.text, false), rowLp());
        f.from = num(sec == null ? defFrom : sec.optInt("auto_from", defFrom));
        f.rangeRow.addView(f.from, bubbleLp(10));
        f.rangeRow.addView(Ui.text(c, "时至", 12, t.text, false), bubbleLp(10));
        f.to = num(sec == null ? defTo : sec.optInt("auto_to", defTo));
        f.rangeRow.addView(f.to, bubbleLp(10));
        parent.addView(f.rangeRow, lp(Ui.dp(c, 6), 0));

        LinearLayout maxRow = row();
        maxRow.addView(Ui.text(c, "每天最多条数", 12, t.text, false), rowLp());
        f.max = num(sec == null ? defMax : sec.optInt("auto_max", defMax));
        maxRow.addView(f.max, bubbleLp(10));
        parent.addView(maxRow, lp(Ui.dp(c, 6), 0));

        parent.addView(Ui.text(c, "随机时段每天挑一个时刻自动发布，到条数上限当天不再发。",
                11, t.subText, false), lp(Ui.dp(c, 6), 0));
        f.setMode(sec == null ? defMode : sec.optString("auto_mode", defMode));
        return f;
    }

    private void save() {
        try {
            JSONObject cfg = new JSONObject();
            cfg.put("memory", new JSONObject().put("on", mOn.isChecked())
                    .put("limit", clamp(mLimit, 0, 60, 24)));
            cfg.put("diary", new JSONObject().put("on", dOn.isChecked())
                    .put("days", clamp(dDays, 1, 90, 7))
                    .put("limit", clamp(dLimit, 0, 30, 8))
                    .put("auto_on", dAuto.on.isChecked())
                    .put("auto_mode", dAuto.mode)
                    .put("auto_hour", clamp(dAuto.hour, 0, 23, 22))
                    .put("auto_from", clamp(dAuto.from, 0, 23, 9))
                    .put("auto_to", clamp(dAuto.to, 0, 23, 22))
                    .put("auto_max", clamp(dAuto.max, 1, 20, 2)));
            cfg.put("moments", new JSONObject().put("on", sOn.isChecked())
                    .put("limit", clamp(sLimit, 0, 20, 6))
                    .put("auto_on", sAuto.on.isChecked())
                    .put("auto_mode", sAuto.mode)
                    .put("auto_hour", clamp(sAuto.hour, 0, 23, 15))
                    .put("auto_from", clamp(sAuto.from, 0, 23, 9))
                    .put("auto_to", clamp(sAuto.to, 0, 23, 22))
                    .put("auto_max", clamp(sAuto.max, 1, 20, 2))
                    .put("sticker_on", sStickerOn.isChecked()));
            cfg.put("mood", new JSONObject().put("on", moodOn.isChecked()));
            cfg.put("voice", new JSONObject().put("on", vOn.isChecked())
                    .put("ratio", vRatio.getProgress() / 100.0));
            cfg.put("web_search", new JSONObject().put("on", wOn.isChecked()));
            cfg.put("moments_reply", new JSONObject().put("on", rOn.isChecked()));
            cfg.put("proactive", new JSONObject().put("on", pOn.isChecked())
                    .put("startHour", clamp(pStart, 0, 23, 8))
                    .put("endHour", clamp(pEnd, 1, 24, 24))
                    .put("intervalMin", clamp(pInterval, 15, 720, 30))
                    .put("cooldownHours", clamp(pCool, 1, 48, 2))
                    .put("maxPerWave", clamp(pWave, 1, 6, 5)));
            cfg.put("group_proactive", new JSONObject().put("on", gpOn.isChecked()));
            cfg.put("image_gen", genSection(imgOn, imgFields));
            cfg.put("video_gen", genSection(vidOn, vidFields));
            cfg.put("stickers", new JSONObject().put("on", stOn.isChecked())
                    .put("role_on", stRoleOn.isChecked()));
            LocalPlugins.save(c, cfg);
            Store.p(c).edit().putBoolean("local_proactive", pOn.isChecked()).apply();
            LocalScheduler.schedule(c);
            toast("插件设置已保存");
        } catch (Exception e) {
            toast("保存失败：" + e.getMessage());
        }
    }

    private JSONObject genSection(CheckBox on, EditText[] f) throws Exception {
        return new JSONObject()
                .put("on", on.isChecked())
                .put("baseUrl", f[0].getText().toString().trim())
                .put("apiKey", f[1].getText().toString().trim())
                .put("model", f[2].getText().toString().trim());
    }

    /** 按 next_role 轮换试发一条真实主动消息，并计入未读。 */
    private void tryProactive() {
        if (!LocalBrain.enabled(c)) return;
        final JSONArray cards = PersonaCard.all(c);
        if (cards.length() == 0) { toast("还没有角色人格卡"); return; }
        final int idx = Math.floorMod(
                LocalData.proactive(c).optInt("next_role", 0), cards.length());
        final JSONObject card = cards.optJSONObject(idx);
        if (card == null) { toast("还没有角色人格卡"); return; }
        toast("正在生成一条主动消息…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String who = card.optString("who", "role");
                    String text = LocalBrain.proactive(c, who, "");
                    final String cid = LocalScheduler.resolveConv(c, card);
                    final String nm = card.optString("name", "角色");
                    Store.appendMessage(c, cid, false, text, "", null);
                    Store.touchConversation(c, cid,
                            LocalScheduler.proactiveSnippet(c, text));
                    boolean bg = !ChatBus.isForeground(cid);
                    if (bg) Store.markUnread(c, cid, 1);
                    if (bg) Notifier.reply(c, cid, nm, text, Store.unread(c, cid));
                    else Notifier.reply(c, cid, nm, text);
                    ChatBus.inboxLanded(cid);
                    JSONObject s = LocalData.proactive(c);
                    s.put("next_role", (idx + 1) % cards.length());
                    LocalData.proactivePut(c, s);
                    ((android.app.Activity) c).runOnUiThread(new Runnable() {
                        @Override public void run() { toast("已发一条来自" + nm + "的主动消息"); }
                    });
                } catch (Exception e) {
                    final String msg = e.getMessage();
                    ((android.app.Activity) c).runOnUiThread(new Runnable() {
                        @Override public void run() { toast("生成失败：" + msg); }
                    });
                }
            }
        }).start();
    }

    /** Generate and deliver one real proactive line in the first group room. */
    private void tryGroupProactive() {
        JSONArray groups = Store.groups(c);
        if (groups.length() == 0) { toast("还没有群聊"); return; }
        final JSONObject g = groups.optJSONObject(0);
        final String gid = g.optString("id", "");
        JSONArray cards = PersonaCard.all(c);
        final JSONObject card = cards.length() > 0 ? cards.optJSONObject(0) : null;
        if (card == null) { toast("还没有角色人格卡"); return; }
        toast("正在生成一条群聊主动消息…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String who = card.optString("who", "role");
                    String name = card.optString("name", "角色");
                    String text = LocalBrain.groupProactive(c, gid, who, "");
                    LocalScheduler.deliverGroup(c, gid, who, name, text);
                    final String gname = g.optString("name", "群聊");
                    ((android.app.Activity) c).runOnUiThread(new Runnable() {
                        @Override public void run() {
                            toast("已在「" + gname + "」发一条主动消息");
                        }
                    });
                } catch (Exception e) {
                    final String msg = e.getMessage();
                    ((android.app.Activity) c).runOnUiThread(new Runnable() {
                        @Override public void run() { toast("生成失败：" + msg); }
                    });
                }
            }
        }).start();
    }

    /** Refresh the sticker count shown on the plugin card after an import. */
    public void refreshStickerCount() {
        if (stCount != null)
            stCount.setText("已导入 " + StickerStore.all(c).length() + " 张表情包");
    }

    private static String ratioLabel(double r) {
        return String.format(Locale.ROOT, "生成占比 %.2f · %d%%",
                r, (int) Math.round(r * 100));
    }

    private int clamp(EditText e, int lo, int hi, int def) {
        try {
            int v = Integer.parseInt(e.getText().toString().trim());
            return Math.max(lo, Math.min(hi, v));
        } catch (Exception ex) { return def; }
    }

    private void toast(String s) {
        android.widget.Toast.makeText(c, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(Glass.liquid(c, t, Ui.dp(c, 18)));
        l.setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 12));
        return l;
    }

    private CheckBox check(String title, boolean checked) {
        CheckBox box = new CheckBox(c);
        box.setText(title);
        box.setTextSize(14);
        box.setTextColor(t.text);
        box.setChecked(checked);
        return box;
    }

    /** Compact "定时 / 随机时段" pill: hugs the text, no Button minimum sizing. */
    private TextView miniBtn(String s) {
        TextView b = new TextView(c);
        b.setText(s);
        b.setTextSize(10);
        b.setTextColor(t.primary);
        b.setGravity(android.view.Gravity.CENTER);
        b.setBackground(Ui.round(Ui.withAlpha(t.primary, 0x18), Ui.dp(c, 12)));
        b.setPadding(Ui.dp(c, 6), Ui.dp(c, 4), Ui.dp(c, 6), Ui.dp(c, 4));
        b.setClickable(true);
        Ui.press(b);
        return b;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(android.view.Gravity.CENTER_VERTICAL);
        return r;
    }

    private LinearLayout labelRow(String label, EditText e) {
        LinearLayout r = row();
        r.addView(Ui.text(c, label, 12, t.text, false), rowLp());
        r.addView(e, bubbleLp(12));
        return r;
    }

    /** Small bubble (digit box / mode button) with breathing room on its left. */
    private LinearLayout.LayoutParams bubbleLp(int leftDp) {
        LinearLayout.LayoutParams p = rowLp();
        p.leftMargin = Ui.dp(c, leftDp);
        return p;
    }

    private EditText num(int val) {
        EditText e = new EditText(c);
        e.setText(String.valueOf(val));
        e.setTextColor(t.primary);
        e.setTextSize(12);
        e.setGravity(android.view.Gravity.CENTER);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setSingleLine(true);
        e.setWidth(Ui.dp(c, 52));
        e.setBackground(Ui.outlineChip(Ui.withAlpha(t.primary, 0x14),
                Ui.withAlpha(t.primary, 0x33), Ui.dp(c, 12)));
        e.setPadding(Ui.dp(c, 6), Ui.dp(c, 4), Ui.dp(c, 6), Ui.dp(c, 4));
        return e;
    }

    private Button btn(String s, int bg, int fg) {
        Button b = new Button(c);
        b.setText(s);
        b.setTextSize(13);
        b.setTextColor(fg);
        b.setBackground(Ui.round(bg, Ui.dp(c, 12)));
        b.setGravity(android.view.Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setMinHeight(Ui.dp(c, 34));
        Ui.press(b);
        return b;
    }

    private LinearLayout.LayoutParams lp(int top, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = top;
        p.bottomMargin = bottom;
        return p;
    }

    private LinearLayout.LayoutParams rowLp() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }
}
