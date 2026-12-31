package com.weavestars.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Locale;

/**
 * Level-2 page on the Moments tab: rewritten API / local-brain settings.
 * Replaces the old block in SettingsPage; one global OpenAI-compatible
 * endpoint for all persona cards.
 */
public final class ApiPage {
    private final Context c;
    private final Theme t;
    private final EditText eBase, eKey, eModel, eVoiceBase, eVoiceKey, eAsr, eTtsModel, eVoice;
    private final Button vendorBtn, modelBtn, ttsModelBtn, protocolBtn, voicePickBtn;
    private final TextView result, voiceStatus, sampleStatus, sampleClear;
    private final LinearLayout sampleBlock;
    private static final String[] TTS_MODELS_MIMO = {
            "mimo-v2.5-tts-voiceclone", "mimo-v2.5-tts",
            "mimo-v2.5-tts-voicedesign"
    };
    private static final String[] TTS_MODELS_BREEZE = {"breeze-tts-2.5"};
    private static final String[] TTS_MODELS_VOLC2 = {"seed-tts-2.0"};
    private static final String[] TTS_MODELS_VOLC3 = {"doubao-seed-tts-3.0"};
    private static final String[] TTS_MODELS_OPENAI = {
            "gpt-4o-mini-tts", "tts-1", "tts-1-hd"
    };

    private static String[] ttsModels(String proto) {
        if (VoiceProtocol.MIMO.equals(proto)) return TTS_MODELS_MIMO;
        if (VoiceProtocol.BREEZE.equals(proto)) return TTS_MODELS_BREEZE;
        if (VoiceProtocol.VOLC2.equals(proto)) return TTS_MODELS_VOLC2;
        if (VoiceProtocol.VOLC3.equals(proto)) return TTS_MODELS_VOLC3;
        return TTS_MODELS_OPENAI;
    }

    public ApiPage(Context c, Theme t) {
        this.c = c; this.t = t;
        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, 0, 0, 0);

        root.addView(Ui.text(c,
                "纯 Java 手机本地运行，不需要虚拟环境。"
                + "所有角色共用这一套模型接口，人格由「角色人格卡」决定。",
                12, t.subText, false), lp(0, Ui.dp(c, 12)));

        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Glass.liquid(c, t, Ui.dp(c, 20)));
        card.setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 12));

        card.addView(label("服务商预设（点一下选择，自动填地址与推荐模型）", 4));
        vendorBtn = btn("服务商预设：点选 ▾", Ui.withAlpha(t.primary, 0x14), t.primary);
        vendorBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showVendorPicker(); }
        });
        card.addView(vendorBtn);

        card.addView(label("接口地址（OpenAI 兼容，一般到 /v1）"));
        eBase = field(LocalBrain.baseUrl(c), "https://api.example.com/v1", false);
        card.addView(eBase);
        card.addView(label("API Key"));
        eKey = field(LocalBrain.apiKey(c), "sk- 你的密钥", true);
        card.addView(eKey);
        card.addView(label("模型名"));
        eModel = field(LocalBrain.model(c), "如 deepseek-chat / gpt-4o-mini", false);
        card.addView(eModel);
        modelBtn = btn("推荐模型：点选 ▾", Ui.withAlpha(t.primary, 0x14), t.primary);
        modelBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showModelPicker(); }
        });
        card.addView(modelBtn, lp(Ui.dp(c, 4), 0));

        Button importBtn = btn("导入订阅（链接 / 配置 / 任意格式 Key）",
                Ui.withAlpha(t.primary, 0x14), t.primary);
        importBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (c instanceof android.app.Activity) {
                    SubImportDialog.open((android.app.Activity) c, t, "订阅导入",
                            new EditText[] { eBase, eKey, eModel }, null);
                }
            }
        });
        card.addView(importBtn, lp(Ui.dp(c, 4), 0));

        result = Ui.text(c, "", 12, t.text, true);
        result.setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 6));
        card.addView(result);

        LinearLayout tools = new LinearLayout(c);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setGravity(Gravity.END);
        Button test = actionBtn("测试连接", Ui.withAlpha(t.primary, 0x18), t.primary);
        test.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { test(); }
        });
        tools.addView(test, rowLp());
        Button save = actionBtn("保存设置", t.primary, Color.WHITE);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { save(); }
        });
        LinearLayout.LayoutParams sp = rowLp();
        sp.leftMargin = Ui.dp(c, 8);
        tools.addView(save, sp);
        card.addView(tools, lp(Ui.dp(c, 6), 0));
        root.addView(card, lp(Ui.dp(c, 10), 0));

        LinearLayout voiceCard = new LinearLayout(c);
        voiceCard.setOrientation(LinearLayout.VERTICAL);
        voiceCard.setBackground(Glass.liquid(c, t, Ui.dp(c, 20)));
        voiceCard.setPadding(Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14));
        voiceCard.addView(Ui.text(c, "多模态语音（可单独配接口）", 14, t.text, true));
        voiceCard.addView(Ui.text(c, "主对话模型没有语音功能也没关系：这里可以单独填"
                + "语音服务的地址和 Key，留空才继承上面的主接口。填好地址会自动识别协议"
                + "（MiMo / Breeze 微风蓝 / 火山豆包 2.0·3.0 / OpenAI 兼容），"
                + "也可以手动选；音色按协议分别保存，角色可在「角色人格卡」里单独指定。",
                11, t.subText, false));
        voiceStatus = Ui.text(c, "", 11, t.text, true);
        voiceStatus.setPadding(0, Ui.dp(c, 6), 0, 0);
        voiceCard.addView(voiceStatus);
        voiceCard.addView(label("语音协议（填地址自动识别，也可手动指定）"));
        protocolBtn = btn("语音协议：自动识别 ▾", Ui.withAlpha(t.primary, 0x14), t.primary);
        protocolBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showProtocolPicker(); }
        });
        voiceCard.addView(protocolBtn);
        voiceCard.addView(label("语音接口地址（留空同主接口）"));
        eVoiceBase = field(Store.p(c).getString("local_voice_base_url", ""),
                "如 https://api.breezeblue.cn 或 https://openspeech.bytedance.com", false);
        eVoiceBase.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                refreshVoiceStatus();
            }
        });
        voiceCard.addView(eVoiceBase);
        voiceCard.addView(label("语音 API Key（留空同主接口）"));
        eVoiceKey = field(Secrets.get(c, "local_voice_api_key"),
                "语音服务专用 Key，如 sk-xxxxx / brz_xxxxx，订阅 Key 原样填", true);
        voiceCard.addView(eVoiceKey);
        voiceCard.addView(label("ASR 模型名"));
        eAsr = field(LocalVoice.asrModel(c), "MiMo: mimo-v2.5-asr / 其他: whisper-1", false);
        voiceCard.addView(eAsr);
        voiceCard.addView(label("TTS 模型名（点右侧按钮选常用模型）"));
        LinearLayout ttsRow = new LinearLayout(c);
        ttsRow.setOrientation(LinearLayout.HORIZONTAL);
        ttsRow.setGravity(Gravity.CENTER_VERTICAL);
        eTtsModel = field(Store.p(c).getString("local_tts_model", ""),
                "留空自动按当前协议选；仅 MiMo 的 voiceclone 模型会使用上传的克隆样本", false);
        ttsRow.addView(eTtsModel, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        ttsModelBtn = actionBtn("选模型 ▾", Ui.withAlpha(t.primary, 0x18), t.primary);
        ttsModelBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showTtsModelPicker(); }
        });
        LinearLayout.LayoutParams mb = rowLp();
        mb.leftMargin = Ui.dp(c, 6);
        ttsRow.addView(ttsModelBtn, mb);
        voiceCard.addView(ttsRow);
        voiceCard.addView(label("全局默认音色（按当前语音协议，角色可单独覆盖）"));
        LinearLayout voiceRow = new LinearLayout(c);
        voiceRow.setOrientation(LinearLayout.HORIZONTAL);
        voiceRow.setGravity(Gravity.CENTER_VERTICAL);
        eVoice = field(LocalVoice.globalVoiceId(c, VoiceProtocol.resolve(c)),
                "如 voc_xxx / zh_female_vv_uranus_bigtts / nova，留空用该协议默认", false);
        voiceRow.addView(eVoice, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        voicePickBtn = actionBtn("选音色 ▾", Ui.withAlpha(t.primary, 0x18), t.primary);
        voicePickBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showVoicePicker(); }
        });
        LinearLayout.LayoutParams vp = rowLp();
        vp.leftMargin = Ui.dp(c, 6);
        voiceRow.addView(voicePickBtn, vp);
        voiceCard.addView(voiceRow);
        sampleBlock = new LinearLayout(c);
        sampleBlock.setOrientation(LinearLayout.VERTICAL);
        sampleBlock.addView(label("克隆音频样本（全局默认，仅 MiMo voiceclone · wav ≤7MB）"));
        sampleStatus = Ui.text(c, "", 11, t.subText, false);
        sampleBlock.addView(sampleStatus);
        LinearLayout sampleRow = new LinearLayout(c);
        sampleRow.setOrientation(LinearLayout.HORIZONTAL);
        sampleRow.setGravity(Gravity.END);
        Button uploadSample = actionBtn("上传音频", Ui.withAlpha(t.primary, 0x18), t.primary);
        uploadSample.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                VoiceClone.pick((android.app.Activity) c, "");
            }
        });
        sampleRow.addView(uploadSample, rowLp());
        sampleClear = actionBtn("清除", Ui.withAlpha(0xFFE2534D, 0x18), 0xFFE2534D);
        sampleClear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                VoiceClone.clear(c, "");
                refreshVoiceUi();
                toast("已清除全局克隆样本");
            }
        });
        LinearLayout.LayoutParams sc = rowLp();
        sc.leftMargin = Ui.dp(c, 8);
        sampleRow.addView(sampleClear, sc);
        sampleBlock.addView(sampleRow, lp(Ui.dp(c, 6), 0));
        voiceCard.addView(sampleBlock);
        LinearLayout voiceTools = new LinearLayout(c);
        voiceTools.setOrientation(LinearLayout.HORIZONTAL);
        voiceTools.setGravity(Gravity.END);
        Button testTts = actionBtn("试听一句", Ui.withAlpha(t.primary, 0x18), t.primary);
        testTts.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { testTts(); }
        });
        voiceTools.addView(testTts, rowLp());
        Button voiceSave = actionBtn("保存设置", t.primary, Color.WHITE);
        voiceSave.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { save(); }
        });
        LinearLayout.LayoutParams vsp = rowLp();
        vsp.leftMargin = Ui.dp(c, 8);
        voiceTools.addView(voiceSave, vsp);
        voiceCard.addView(voiceTools, lp(Ui.dp(c, 10), 0));
        root.addView(voiceCard, lp(Ui.dp(c, 12), 0));

        scroll.addView(root);
        view = scroll;
        syncPresetLabels();
        refreshVoiceStatus();
    }

    public final View view;

    private void syncPresetLabels() {
        ModelPresets.Vendor v = ModelPresets.match(eBase.getText().toString());
        vendorBtn.setText(v == null ? "服务商预设：点选 ▾"
                : "服务商预设：" + v.name + " ▾");
        String m = eModel.getText().toString().trim();
        if (v != null && v.models.length > 0) {
            boolean inList = false;
            for (int i = 0; i < v.models.length; i++)
                if (v.models[i].equals(m)) { inList = true; break; }
            modelBtn.setText(inList ? "推荐模型：" + m + " ▾"
                    : "推荐模型：" + v.models[0] + " ▾");
        } else {
            modelBtn.setText("推荐模型：点选 ▾");
        }
    }

    private void showVendorPicker() {
        final String[] names = new String[ModelPresets.ALL.length];
        ModelPresets.Vendor cur = ModelPresets.match(eBase.getText().toString());
        int sel = -1;
        for (int i = 0; i < ModelPresets.ALL.length; i++) {
            names[i] = ModelPresets.ALL[i].name;
            if (cur != null && cur.name.equals(names[i])) sel = i;
        }
        Dialogs.pickList((android.app.Activity) c, t, "选择服务商", names, sel,
                new Dialogs.PickIndex() {
                    @Override public void onPick(int which) {
                        ModelPresets.Vendor v = ModelPresets.ALL[which];
                        eBase.setText(v.baseUrl);
                        if (v.models.length > 0) eModel.setText(v.models[0]);
                        syncPresetLabels();
                        result.setText("已填入「" + v.name + "」地址与模型，补上 API Key 即可保存");
                    }
                });
    }

    private void showModelPicker() {
        final ModelPresets.Vendor v = ModelPresets.match(eBase.getText().toString());
        if (v == null || v.models.length == 0) {
            result.setText("请先选择服务商，或填好接口地址再选推荐模型");
            return;
        }
        String cur = eModel.getText().toString().trim();
        int sel = -1;
        for (int i = 0; i < v.models.length; i++)
            if (v.models[i].equals(cur)) { sel = i; break; }
        Dialogs.pickList((android.app.Activity) c, t,
                v.name + " · 推荐模型", v.models, sel,
                new Dialogs.PickIndex() {
                    @Override public void onPick(int which) {
                        eModel.setText(v.models[which]);
                        syncPresetLabels();
                        result.setText("已选模型：" + v.models[which]);
                    }
                });
    }

    private static boolean isOtherProtocolPreset(String val, String proto) {
        for (int i = 0; i < VoiceProtocol.VALUES.length; i++) {
            String p = VoiceProtocol.VALUES[i];
            if (p.equals(proto) || VoiceProtocol.AUTO.equals(p)) continue;
            String[] ms = ttsModels(p);
            for (int j = 0; j < ms.length; j++)
                if (ms[j].equals(val)) return true;
        }
        return false;
    }

    private void showTtsModelPicker() {
        final String[] models = ttsModels(VoiceProtocol.resolve(c));
        String cur = eTtsModel.getText().toString().trim();
        int sel = -1;
        for (int i = 0; i < models.length; i++)
            if (models[i].equals(cur)) { sel = i; break; }
        Dialogs.pickList((android.app.Activity) c, t,
                VoiceProtocol.label(VoiceProtocol.resolve(c)) + " · TTS 模型",
                models, sel, new Dialogs.PickIndex() {
            @Override public void onPick(int which) {
                eTtsModel.setText(models[which]);
                result.setText("已选 TTS 模型：" + models[which]);
            }
        });
    }

    private void showProtocolPicker() {
        Dialogs.pickList((android.app.Activity) c, t, "语音协议",
                VoiceProtocol.OPTIONS, VoiceProtocol.indexOf(VoiceProtocol.selected(c)),
                new Dialogs.PickIndex() {
                    @Override public void onPick(int which) {
                        String proto = VoiceProtocol.VALUES[which];
                        Store.p(c).edit().putString("local_voice_protocol", proto).apply();
                        eVoice.setText(LocalVoice.globalVoiceId(c, proto));
                        if (isOtherProtocolPreset(eTtsModel.getText().toString().trim(), proto))
                            eTtsModel.setText("");
                        refreshVoiceStatus();
                        result.setText("语音协议：" + VoiceProtocol.OPTIONS[which]
                                + "；音色按协议分别保存，角色可在角色卡单独指定");
                    }
                });
    }

    private void showVoicePicker() {
        final String proto = VoiceProtocol.resolve(c);
        if (VoiceProtocol.BREEZE.equals(proto)) {
            save();
            result.setText("正在从 " + VoiceProtocol.breezeHost(c) + " 拉取音色…");
            new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        final JSONArray arr = BreezeVoice.voices(c);
                        final String[] names = new String[arr.length() + 1];
                        names[0] = "（留空 · 用协议默认）";
                        for (int i = 0; i < arr.length(); i++)
                            names[i + 1] = BreezeVoice.voiceName(arr.optJSONObject(i));
                        ((android.app.Activity) c).runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (arr.length() == 0) {
                                    result.setText("这个 Breeze 账号还没有已保存的音色，请先在网页设计/克隆并保存");
                                    return;
                                }
                                Dialogs.pickList((android.app.Activity) c, t, "选择 Breeze 音色",
                                        names, -1, new Dialogs.PickIndex() {
                                    @Override public void onPick(int which) {
                                        String id = which == 0 ? ""
                                                : arr.optJSONObject(which - 1)
                                                        .optString("voice_id", "");
                                        eVoice.setText(id);
                                        LocalVoice.saveGlobalVoiceId(c, VoiceProtocol.BREEZE, id);
                                        refreshVoiceStatus();
                                        result.setText("已选音色：" + names[which]);
                                    }
                                });
                            }
                        });
                    } catch (final Exception e) {
                        ((android.app.Activity) c).runOnUiThread(new Runnable() {
                            @Override public void run() {
                                result.setText("拉取音色失败：" + e.getMessage());
                                toast("拉取音色失败：" + e.getMessage());
                            }
                        });
                    }
                }
            }).start();
            return;
        }
        final String[] common;
        if (VoiceProtocol.VOLC3.equals(proto)) common = VolcVoice.VOICES_3;
        else if (VoiceProtocol.VOLC2.equals(proto)) common = VolcVoice.SPEAKERS_2;
        else if (VoiceProtocol.MIMO.equals(proto)) common = new String[]{"mimo_default"};
        else common = new String[]{"alloy", "ash", "ballad", "coral", "echo",
                "fable", "onyx", "nova", "sage", "shimmer"};
        final String[] choices = new String[common.length + 1];
        choices[0] = "（留空 · 用协议默认）";
        System.arraycopy(common, 0, choices, 1, common.length);
        Dialogs.pickList((android.app.Activity) c, t,
                VoiceProtocol.label(proto) + " 常用音色", choices, -1,
                new Dialogs.PickIndex() {
                    @Override public void onPick(int which) {
                        String id = which == 0 ? "" : choices[which];
                        eVoice.setText(id);
                        LocalVoice.saveGlobalVoiceId(c, proto, id);
                        refreshVoiceStatus();
                        result.setText("已填音色：" + (which == 0 ? "协议默认" : id));
                    }
                });
    }

    /** Repaint the effective voice/sample summary after a sample upload. */
    public void refreshVoiceUi() {
        refreshVoiceStatus();
    }

    private void save() {
        String voice = eVoice.getText().toString().trim();
        SharedPreferences.Editor ed = Store.p(c).edit();
        ed.putBoolean("local_mode", true)
          .putString("local_base_url", eBase.getText().toString().trim().replaceAll("/+$", ""))
          .putString("local_api_key", Secrets.encrypt(eKey.getText().toString().trim()))
          .putString("local_model", eModel.getText().toString().trim())
          .putString("local_asr_model", eAsr.getText().toString().trim())
          .putString("local_tts_model", eTtsModel.getText().toString().trim())
          .putString("local_tts_voice", voice)
          .putString("local_voice_base_url", eVoiceBase.getText().toString().trim()
                  .replaceAll("/+$", ""))
          .putString("local_voice_api_key", Secrets.encrypt(eVoiceKey.getText().toString().trim()))
          .apply();
        String proto = VoiceProtocol.resolve(c);
        String tm = eTtsModel.getText().toString().trim().toLowerCase(Locale.ROOT);
        String mode = VoiceProtocol.MIMO.equals(proto)
                ? (tm.contains("voicedesign") ? "voicedesign"
                    : (tm.contains("voiceclone") || tm.length() == 0) ? "voiceclone" : "preset")
                : "preset";
        Store.p(c).edit().putString("local_tts_mode", mode).apply();
        LocalVoice.saveGlobalVoiceId(c, proto, voice);
        toast("织星本地设置已保存");
    }

    private void test() {
        final String b = eBase.getText().toString().trim().replaceAll("/+$", "");
        final String k = eKey.getText().toString().trim();
        final String m = eModel.getText().toString().trim();
        result.setText("正在测试连接…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String url = b.endsWith("/chat/completions") ? b : b + "/chat/completions";
                    JSONObject req = new JSONObject();
                    req.put("model", m);
                    req.put("max_tokens", 30);
                    req.put("messages", new JSONArray()
                            .put(new JSONObject().put("role", "user")
                                    .put("content", "只回三个字：我还在")));
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                            new java.net.URL(url).openConnection();
                    conn.setRequestMethod("POST");
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(30000);
                    conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                    conn.setRequestProperty("Authorization", "Bearer " + k);
                    conn.setDoOutput(true);
                    java.io.OutputStream os = conn.getOutputStream();
                    os.write(req.toString().getBytes("UTF-8"));
                    os.close();
                    int code = conn.getResponseCode();
                    java.io.InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
                    java.io.BufferedReader rd = new java.io.BufferedReader(
                            new java.io.InputStreamReader(is, "UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = rd.readLine()) != null) sb.append(line);
                    rd.close();
                    conn.disconnect();
                    final String msg;
                    if (code >= 200 && code < 300) {
                        String ans = new JSONObject(sb.toString()).optJSONArray("choices")
                                .optJSONObject(0).optJSONObject("message")
                                .optString("content", "").trim();
                        msg = "对话可用，模型回：「" + ans + "」";
                    } else {
                        msg = "接口返回 " + code + "：" + sb.substring(0, Math.min(90, sb.length()));
                    }
                    ((android.app.Activity) c).runOnUiThread(new Runnable() {
                        @Override public void run() { result.setText(msg); }
                    });
                } catch (Exception e) {
                    final String msg = "连不上：" + e.getClass().getSimpleName()
                            + (e.getMessage() == null ? "" : " " + e.getMessage());
                    ((android.app.Activity) c).runOnUiThread(new Runnable() {
                        @Override public void run() { result.setText(msg); }
                    });
                }
            }
        }).start();
    }

    private void refreshVoiceStatus() {
        String base = LocalVoice.voiceBase(c);
        String key = LocalVoice.voiceKey(c);
        String kk = key.length() > 6 ? key.substring(0, 6) + "***" : (key.length() > 0 ? "***" : "未填");
        String sel = VoiceProtocol.selected(c);
        String typedBase = eVoiceBase.getText().toString().trim();
        String typedKey = eVoiceKey.getText().toString().trim();
        String detected = VoiceProtocol.detect(
                typedBase.length() > 0 ? typedBase : base,
                typedKey.length() > 0 ? typedKey : key);
        String eff = VoiceProtocol.AUTO.equals(sel) ? detected : sel;
        protocolBtn.setText("语音协议：" + (VoiceProtocol.AUTO.equals(sel)
                ? "自动 → " + VoiceProtocol.label(eff)
                : VoiceProtocol.label(eff) + "（手动）") + " ▾");
        String site = "";
        if (VoiceProtocol.BREEZE.equals(eff))
            site = "\n站点：" + VoiceProtocol.breezeHostFor(
                    typedBase.length() > 0 ? typedBase : base)
                    + "（国内站与国际站 Key / 音色不通用）";
        boolean clone = VoiceProtocol.MIMO.equals(eff)
                && LocalVoice.ttsModel(c).toLowerCase(Locale.ROOT).contains("voiceclone");
        String globalVoice = LocalVoice.globalVoiceId(c, eff);
        String defVoice = LocalVoice.defaultVoiceFor(eff);
        voiceStatus.setText("当前生效： " + (base.length() > 0 ? base : "未填地址")
                + " | Key " + kk + site + "\nTTS " + LocalVoice.ttsModel(c)
                + " | ASR " + LocalVoice.asrModel(c)
                + "\n全局音色 " + (globalVoice.length() > 0 ? globalVoice : "协议默认")
                + (defVoice.length() > 0 ? "（默认 " + defVoice + "）" : "（需先选音色）")
                + "；角色可在人格卡单独指定");
        sampleBlock.setVisibility(clone ? View.VISIBLE : View.GONE);
        String label = VoiceClone.sampleLabel(c, "");
        sampleStatus.setText(label.length() > 0
                ? "当前全局样本：" + label + "（试听与对话输出该音色）"
                : "未上传全局样本：voiceclone 暂用预置音色");
        sampleClear.setVisibility(label.length() > 0 ? View.VISIBLE : View.GONE);
    }

    private void testTts() {
        save();
        refreshVoiceStatus();
        result.setText("正在合成试听…");
        toast("正在合成试听…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final byte[] audio = LocalVoice.tts(c, "你好，我在手机里醒过来啦");
                    if (audio == null || audio.length == 0) throw new IllegalStateException("空音频");
                    final java.io.File f = new java.io.File(c.getFilesDir(), "tts/test.wav");
                    f.getParentFile().mkdirs();
                    java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                    fo.write(audio); fo.close();
                    ((android.app.Activity) c).runOnUiThread(new Runnable() {
                        @Override public void run() {
                            try {
                                android.media.MediaPlayer mp = new android.media.MediaPlayer();
                                mp.setDataSource(f.getAbsolutePath());
                                mp.prepare(); mp.start();
                                result.setText("试听已播放（" + audio.length + " 字节音频）");
                                toast("试听已播放");
                            } catch (Exception e) {
                                result.setText("音频已收到，但播放失败：" + e.getMessage());
                                toast("播放失败：" + e.getMessage());
                            }
                        }
                    });
                } catch (Exception e) {
                    LocalLog.error(c, "TTS", e);
                    final String msg = e.getMessage();
                    ((android.app.Activity) c).runOnUiThread(new Runnable() {
                        @Override public void run() {
                            result.setText("TTS 失败：" + msg);
                            toast("TTS 失败：" + msg);
                        }
                    });
                }
            }
        }).start();
    }

    private void toast(String s) {
        android.widget.Toast.makeText(c, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    private TextView label(String s) {
        return label(s, 10);
    }

    private TextView label(String s, int topDp) {
        TextView v = Ui.text(c, s, 12, t.subText, true);
        v.setPadding(0, Ui.dp(c, topDp), 0, Ui.dp(c, 4));
        return v;
    }

    private EditText field(String val, String hint, boolean secret) {
        EditText e = new EditText(c);
        e.setText(val == null ? "" : val);
        e.setHint(hint);
        e.setTextColor(t.text);
        e.setHintTextColor(Ui.withAlpha(t.subText, 0x99));
        e.setTextSize(13);
        e.setSingleLine(true);
        e.setInputType(secret
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT);
        e.setBackground(Ui.outlineChip(Ui.withAlpha(t.subText, 0x0c),
                Ui.withAlpha(t.subText, 0x22), Ui.dp(c, 14)));
        e.setPadding(Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8));
        return e;
    }

    private Button btn(String s, int bg, int fg) {
        Button b = new Button(c);
        b.setText(s);
        b.setTextSize(12);
        b.setTextColor(fg);
        b.setBackground(Ui.round(bg, Ui.dp(c, 14)));
        b.setPadding(Ui.dp(c, 10), Ui.dp(c, 4), Ui.dp(c, 10), Ui.dp(c, 4));
        b.setMinHeight(Ui.dp(c, 34));
        Ui.press(b);
        return b;
    }

    /** Compact bottom-right action bubble. */
    private Button actionBtn(String s, int bg, int fg) {
        Button b = new Button(c);
        b.setText(s);
        b.setTextSize(13);
        b.setTextColor(fg);
        b.setBackground(Ui.round(bg, Ui.dp(c, 10)));
        b.setMinWidth(0);
        b.setPadding(Ui.dp(c, 6), Ui.dp(c, 2), Ui.dp(c, 6), Ui.dp(c, 2));
        b.setMinHeight(Ui.dp(c, 22));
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
