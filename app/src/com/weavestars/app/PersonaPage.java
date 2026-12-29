package com.weavestars.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * Level-2 page on the Moments tab: create and edit persona cards.
 * Every save is mirrored into a Messages-page conversation by PersonaCard.
 */
public final class PersonaPage {
    private final Context c;
    private final Theme t;
    private final Runnable onChanged;
    private final LinearLayout list, form, editLayer;
    private final ScrollView cardScroll, formScroll;
    private static final int TRANS_MS = 260;
    private final TextView sampleSection, sampleStatus, sampleClear,
            sampleListen, sampleNote, roleVoiceTitle, roleVoicePick;
    private final TextView expandVoice, eGender;
    private boolean voiceExpanded = false;
    private String editGender = "";
    private final LinearLayout sampleRow;
    private final EditText eName, eSign, eTrait, eCall, ePrompt,
            eVoice, eRoleVoice;
    private final ImageView avatarPreview;
    private String editAvatarPath = "";
    private final TextView expandPrompt;
    private String editWho = "";
    private boolean promptExpanded = false;
    private String editId = "";
    private long avatarVer = -1L;

    public PersonaPage(Context c, Theme t, Runnable onChanged) {
        this.c = c; this.t = t; this.onChanged = onChanged;
        FrameLayout shell = new FrameLayout(c);
        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, 0, 0, 0);

        TextView intro = Ui.text(c, "在这里添加或修改角色人格卡。新角色会自动出现在消息页，"
                + "并用这张卡的人设参与织星本地对话。", 12, t.subText, false);
        intro.setPadding(Ui.dp(c, 4), 0, Ui.dp(c, 4), Ui.dp(c, 12));
        root.addView(intro);

        Button add = btn("＋ 新增角色", t.primary, Color.WHITE);
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openEdit(null); }
        });
        root.addView(add, lp(0));

        list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list, lp(Ui.dp(c, 12)));

        cardScroll = scroll;
        scroll.addView(root);
        shell.addView(scroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Dedicated edit screen layered over the card list: a long roster no
        // longer gets pushed off screen whenever a card is being edited.
        editLayer = new LinearLayout(c);
        editLayer.setOrientation(LinearLayout.VERTICAL);
        editLayer.setBackground(Glass.glassBackdrop(c, t));
        editLayer.setVisibility(View.GONE);

        formScroll = new ScrollView(c);
        formScroll.setFillViewport(true);
        form = new LinearLayout(c);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setBackground(Glass.liquid(c, t, Ui.dp(c, 20)));
        form.setPadding(Ui.dp(c, 14),
                Ui.statusBarHeight(c) + Ui.dp(c, 70) + Ui.dp(c, 8),
                Ui.dp(c, 14), Ui.dp(c, 14));
        formScroll.addView(form, lp(0));
        editLayer.addView(formScroll, new LinearLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        shell.addView(editLayer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Circular preset avatar above the name; tapping it picks a photo.
        FrameLayout avatarSlot = new FrameLayout(c);
        avatarSlot.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 12));
        avatarPreview = new ImageView(c);
        avatarPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        avatarSlot.addView(avatarPreview, new FrameLayout.LayoutParams(
                Ui.dp(c, 64), Ui.dp(c, 64), Gravity.CENTER_HORIZONTAL));
        avatarSlot.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                GalleryDialog.offer((Activity) c, t,
                        new GalleryDialog.Pick() {
                            @Override public void onPick(final Uri uri) {
                                new Thread(new Runnable() {
                                    @Override public void run() {
                                        final byte[] bytes = readUri(uri);
                                        if (bytes == null) return;
                                        try {
                                            final String who = editId.length() > 0
                                                    ? editId : "new";
                                            final String path = Avatar.saveLocalFor(
                                                    c, who, bytes);
                                            editAvatarPath = path;
                                            ((Activity) c).runOnUiThread(
                                                    new Runnable() {
                                                @Override public void run() {
                                                    refreshAvatarPreview();
                                                }
                                            });
                                        } catch (Exception ignored) {}
                                    }
                                }).start();
                            }
                        }, null);
            }
        });
        form.addView(avatarSlot, lp(0));
        form.addView(label("角色名字"));
        eName = field("比如：小星");
        form.addView(eName);
        eGender = new TextView(c);
        eGender.setTextSize(13);
        eGender.setTextColor(t.text);
        eGender.setBackground(Ui.outlineChip(Ui.withAlpha(t.subText, 0x0c),
                Ui.withAlpha(t.subText, 0x22), Ui.dp(c, 14)));
        eGender.setPadding(Ui.dp(c, 10), Ui.dp(c, 8),
                Ui.dp(c, 10), Ui.dp(c, 8));
        eGender.setSingleLine(true);
        Ui.press(eGender);
        eGender.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Dialogs.choose((Activity) c, t, "她的性别",
                        SettingsPage.GENDERS, editGender,
                        new Dialogs.Pick() {
                            @Override public void onPick(String s) {
                                editGender = s;
                                eGender.setText(s);
                            }
                        });
            }
        });
        form.addView(label("性别"));
        form.addView(eGender, lp(Ui.dp(c, 4)));
        form.addView(label("简单介绍"));
        eSign = field("显示在资料卡上的介绍");
        form.addView(eSign);
        form.addView(label("性格设定"));
        eTrait = field("温柔黏人、傲娇、清冷…");
        form.addView(eTrait);
        form.addView(label("称呼你为"));
        eCall = field("主人或你 / 主人 / 你");
        form.addView(eCall);
        form.addView(label("高级：补充人格设定（叠加在表单设定之后）"));
        ePrompt = field("可补充语气、习惯、边界等设定");
        ePrompt.setSingleLine(false);
        ePrompt.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        ePrompt.setMinLines(3);
        ePrompt.setMaxLines(3);
        ePrompt.setGravity(Gravity.TOP);
        form.addView(ePrompt);
        expandPrompt = smallBtn("展开显示全部提示词",
                Ui.withAlpha(t.primary, 0x12), t.primary);
        LinearLayout.LayoutParams ep = lp(Ui.dp(c, 4));
        ep.gravity = Gravity.END;
        expandPrompt.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                promptExpanded = !promptExpanded;
                ePrompt.setMaxLines(promptExpanded ? Integer.MAX_VALUE : 3);
                expandPrompt.setText(promptExpanded ? "收起" : "展开显示全部提示词");
            }
        });
        form.addView(expandPrompt, ep);
        form.addView(label("音色提示词（语音专用，与当前心情合并）"));
        eVoice = field("比如：声音偏软、语速慢、尾音带点鼻音");
        eVoice.setSingleLine(false);
        eVoice.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        eVoice.setMinLines(3);
        eVoice.setMaxLines(3);
        eVoice.setGravity(Gravity.TOP);
        form.addView(eVoice);
        expandVoice = smallBtn("展开显示全部提示词",
                Ui.withAlpha(t.primary, 0x12), t.primary);
        LinearLayout.LayoutParams evp = lp(Ui.dp(c, 4));
        evp.gravity = Gravity.END;
        expandVoice.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                voiceExpanded = !voiceExpanded;
                eVoice.setMaxLines(voiceExpanded ? Integer.MAX_VALUE : 3);
                expandVoice.setText(voiceExpanded ? "收起" : "展开显示全部提示词");
            }
        });
        form.addView(expandVoice, evp);
        roleVoiceTitle = label("角色音色（按当前语音协议，留空用全局默认）");
        form.addView(roleVoiceTitle);
        LinearLayout roleVoiceRow = new LinearLayout(c);
        roleVoiceRow.setOrientation(LinearLayout.HORIZONTAL);
        roleVoiceRow.setGravity(Gravity.CENTER_VERTICAL);
        eRoleVoice = field("如 voc_xxx / zh_female_... / nova，留空继承全局");
        roleVoiceRow.addView(eRoleVoice, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        roleVoicePick = new TextView(c);
        roleVoicePick.setText("选音色 ▾");
        roleVoicePick.setTextSize(13);
        roleVoicePick.setTextColor(t.primary);
        roleVoicePick.setBackground(Ui.outlineChip(
                Ui.withAlpha(t.subText, 0x0c),
                Ui.withAlpha(t.subText, 0x22), Ui.dp(c, 14)));
        roleVoicePick.setPadding(Ui.dp(c, 10), Ui.dp(c, 8),
                Ui.dp(c, 10), Ui.dp(c, 8));
        roleVoicePick.setSingleLine(true);
        Ui.press(roleVoicePick);
        roleVoicePick.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showRoleVoicePicker(); }
        });
        LinearLayout.LayoutParams rvp = rowLp();
        rvp.leftMargin = Ui.dp(c, 6);
        roleVoiceRow.addView(roleVoicePick, rvp);
        form.addView(roleVoiceRow);
        sampleNote = Ui.text(c, "", 11, t.subText, false);
        sampleNote.setPadding(0, Ui.dp(c, 4), 0, 0);
        form.addView(sampleNote);

        sampleSection = label("克隆音色样本（仅 wav ≤7MB，优先于全局样本）");
        form.addView(sampleSection);
        sampleStatus = Ui.text(c, "", 11, t.subText, false);
        form.addView(sampleStatus);
        sampleRow = new LinearLayout(c);
        sampleRow.setOrientation(LinearLayout.HORIZONTAL);
        sampleRow.setGravity(Gravity.END);
        TextView sampleUpload = smallBtn("上传音频",
                Ui.withAlpha(t.primary, 0x18), t.primary);
        sampleUpload.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (editWho.length() == 0) {
                    toast("请先保存角色，再上传专属音色样本");
                    return;
                }
                VoiceClone.pick((android.app.Activity) c, editWho);
            }
        });
        sampleRow.addView(sampleUpload, rowLp());
        sampleClear = smallBtn("用全局默认", Ui.withAlpha(t.subText, 0x22), t.text);
        sampleClear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (editWho.length() == 0) return;
                VoiceClone.clear(c, editWho);
                refreshSampleStatus();
                toast("已切回全局默认音色");
            }
        });
        LinearLayout.LayoutParams clp = rowLp();
        clp.leftMargin = Ui.dp(c, 6);
        sampleRow.addView(sampleClear, clp);
        sampleListen = smallBtn("试听音色",
                Ui.withAlpha(t.primary, 0x18), t.primary);
        sampleListen.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { listenVoice(); }
        });
        LinearLayout.LayoutParams lsp = rowLp();
        lsp.leftMargin = Ui.dp(c, 6);
        sampleRow.addView(sampleListen, lsp);
        form.addView(sampleRow, lp(Ui.dp(c, 6)));

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        TextView cancel = bigChip("取消", Ui.withAlpha(t.subText, 0x22), t.text);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeEdit(); }
        });
        TextView save = bigChip("保存并同步", t.primary, Color.WHITE);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doSave(); }
        });
        row.addView(cancel, rowLp());
        LinearLayout.LayoutParams sp = rowLp();
        sp.leftMargin = Ui.dp(c, 10);
        row.addView(save, sp);
        form.addView(row, lp(Ui.dp(c, 32)));

        view = shell;
        refresh();
    }

    public final View view;

    /** Keep the edit form below the shared top bar, like every other list. */
    public void setFormTopPadding(int px) {
        form.setPadding(Ui.dp(c, 14), px, Ui.dp(c, 14), Ui.dp(c, 14));
    }

    private void refresh() {
        list.removeAllViews();
        JSONArray arr = PersonaCard.all(c);
        for (int i = 0; i < arr.length(); i++) {
            final JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            final String id = o.optString("id", "");
            LinearLayout card = new LinearLayout(c);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(Glass.liquid(c, t, Ui.dp(c, 18)));
            card.setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 10), Ui.dp(c, 10));
            card.setMinimumHeight(Ui.dp(c, 62));

            View av = Avatar.makeFor(c, t, 38,
                    Avatar.glyphOf(o.optString("name", "她"), "星"),
                    t.primary, o.optString("convId", ""));
            card.addView(av, new LinearLayout.LayoutParams(Ui.dp(c, 38), Ui.dp(c, 38)));

            LinearLayout words = new LinearLayout(c);
            words.setOrientation(LinearLayout.VERTICAL);
            words.setPadding(Ui.dp(c, 10), 0, 0, 0);
            words.addView(Ui.text(c, o.optString("name", "未命名"), 14, t.text, true));
            String sub = o.optString("sign", "");
            if (sub.length() == 0) sub = o.optString("trait", "点右侧编辑人格");
            words.addView(Ui.text(c, sub, 11, t.subText, false));
            card.addView(words, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView edit = bigChip("编辑", Ui.withAlpha(t.primary, 0x18), t.primary);
            edit.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { openEdit(o); }
            });
            LinearLayout.LayoutParams ep = rowLp();
            ep.leftMargin = Ui.dp(c, 4);
            card.addView(edit, ep);
            TextView del = bigChip("删除", Ui.withAlpha(0xFFE2534D, 0x18), 0xFFE2534D);
            del.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Dialogs.confirm((android.app.Activity) c, t, "删除角色",
                            "确定删除「" + o.optString("name", "") + "」？消息页的对话会保留。",
                            "删除", new Runnable() {
                        @Override public void run() {
                            PersonaCard.remove(c, id);
                            refresh();
                            if (onChanged != null) onChanged.run();
                        }
                    });
                }
            });
            LinearLayout.LayoutParams p = rowLp();
            p.leftMargin = Ui.dp(c, 6);
            card.addView(del, p);
            list.addView(card, lp(Ui.dp(c, 8)));
        }
    }

    /** Open the edit screen from the 新建 entry. */
    public void openNewRole() {
        openEdit(null);
    }

    private void openEdit(JSONObject o) {
        editId = o == null ? "" : o.optString("id", "");
        eName.setText(o == null ? "" : o.optString("name", ""));
        eSign.setText(o == null ? "" : o.optString("sign", ""));
        eTrait.setText(o == null ? "" : o.optString("trait", ""));
        eCall.setText(o == null ? "" : o.optString("call", ""));
        editGender = o == null ? "" : o.optString("gender", "");
        eGender.setText(editGender.length() > 0 ? editGender : "暂不展示");
        voiceExpanded = false;
        eVoice.setMaxLines(3);
        expandVoice.setText("展开显示全部提示词");
        editAvatarPath = "";
        refreshAvatarPreview();
        ePrompt.setText(o == null ? "" : o.optString("prompt", ""));
        eVoice.setText(o == null ? "" : o.optString("voice_prompt", ""));
        editWho = "";
        if (o != null) {
            try {
                JSONObject saved = PersonaCard.get(c, editId);
                if (saved != null) editWho = saved.optString("who", "");
            } catch (Exception ignored) {}
        }
        refreshSampleStatus();
        String existing = o == null ? "" : o.optString("prompt", "");
        int breaks = 0;
        for (int i = 0; i < existing.length(); i++)
            if (existing.charAt(i) == '\n') breaks++;
        promptExpanded = breaks >= 3 || existing.length() > 120;
        ePrompt.setMaxLines(promptExpanded ? Integer.MAX_VALUE : 3);
        expandPrompt.setText(promptExpanded ? "收起" : "展开显示全部提示词");
        // Same level-1 → level-2 slide as the diary / moments pages, so
        // tapping 编辑 on a persona card visibly enters the edit screen.
        if (editLayer.getVisibility() == View.VISIBLE) {
            editLayer.setTranslationX(0f);
            editLayer.setAlpha(1f);
            formScroll.scrollTo(0, 0);
            eName.requestFocus();
            return;
        }
        final int w = Math.max(1, cardScroll.getWidth());
        cardScroll.animate().cancel();
        editLayer.animate().cancel();
        editLayer.setVisibility(View.VISIBLE);
        editLayer.setAlpha(1f);
        editLayer.setTranslationX(w);
        cardScroll.setTranslationX(0f);
        cardScroll.setAlpha(1f);
        android.view.animation.DecelerateInterpolator decel =
                new android.view.animation.DecelerateInterpolator();
        cardScroll.animate().translationX(-w * 0.24f).alpha(0.55f)
                .setDuration(TRANS_MS).setInterpolator(decel).start();
        editLayer.animate().translationX(0f).setDuration(TRANS_MS)
                .setInterpolator(decel).withEndAction(new Runnable() {
            @Override public void run() {
                cardScroll.setVisibility(View.GONE);
                cardScroll.setTranslationX(0f);
                cardScroll.setAlpha(1f);
                formScroll.scrollTo(0, 0);
                eName.requestFocus();
            }
        }).start();
    }

    private void closeEdit() {
        final int w = Math.max(1, cardScroll.getWidth());
        cardScroll.animate().cancel();
        editLayer.animate().cancel();
        cardScroll.setVisibility(View.VISIBLE);
        cardScroll.setTranslationX(-w * 0.24f);
        cardScroll.setAlpha(0.55f);
        editLayer.setTranslationX(0f);
        editLayer.setAlpha(1f);
        android.view.animation.DecelerateInterpolator decel =
                new android.view.animation.DecelerateInterpolator();
        editLayer.animate().translationX(w).alpha(0.7f)
                .setDuration(TRANS_MS).setInterpolator(decel).start();
        cardScroll.animate().translationX(0f).alpha(1f)
                .setDuration(TRANS_MS).setInterpolator(decel)
                .withEndAction(new Runnable() {
            @Override public void run() {
                editLayer.setVisibility(View.GONE);
                editLayer.setTranslationX(0f);
                editLayer.setAlpha(1f);
                cardScroll.setTranslationX(0f);
                cardScroll.setAlpha(1f);
            }
        }).start();
    }

    /** Repaint voice controls for the active protocol after a sample upload. */
    public void refreshSampleStatus() {
        if (sampleStatus == null) return;
        String proto = VoiceProtocol.resolve(c);
        boolean clone = LocalVoice.isCloneAvailable(c);
        roleVoiceTitle.setText("角色音色（" + VoiceProtocol.label(proto)
                + "，留空用全局默认）");
        eRoleVoice.setText(editWho.length() == 0 ? ""
                : PersonaCard.voiceId(c, editWho, proto));
        sampleNote.setText(clone
                ? "当前为 MiMo 克隆模式：角色专属 wav 样本优先于全局样本，也可在上方选预置音色。"
                : "当前协议不支持上传克隆样本，请在上方「角色音色」选择音色 ID"
                        + "（仅 MiMo 的 voiceclone 模型需要上传 wav）。");
        sampleSection.setVisibility(clone ? View.VISIBLE : View.GONE);
        sampleStatus.setVisibility(clone ? View.VISIBLE : View.GONE);
        sampleRow.setVisibility(clone ? View.VISIBLE : View.GONE);
        String label = editWho.length() == 0 ? "" : VoiceClone.sampleLabel(c, editWho);
        String global = VoiceClone.sampleLabel(c, "");
        sampleStatus.setText(label.length() > 0
                ? "当前专属样本：" + label
                : "未设专属样本，使用全局默认："
                        + (global.length() > 0 ? global : "未上传"));
        sampleClear.setVisibility(label.length() > 0 ? View.VISIBLE : View.GONE);
    }

    /** Pick a voice id for this role under the currently active voice protocol. */
    private void showRoleVoicePicker() {
        final String proto = VoiceProtocol.resolve(c);
        if (VoiceProtocol.BREEZE.equals(proto)) {
            toast("正在拉取 Breeze 音色…");
            new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        final JSONArray arr = BreezeVoice.voices(c);
                        final String[] names = new String[arr.length() + 1];
                        names[0] = "（留空 · 用全局默认）";
                        for (int i = 0; i < arr.length(); i++)
                            names[i + 1] = BreezeVoice.voiceName(arr.optJSONObject(i));
                        ((android.app.Activity) c).runOnUiThread(new Runnable() {
                            @Override public void run() {
                                Dialogs.pickList((android.app.Activity) c, t,
                                        "角色音色 · Breeze 微风蓝", names, -1,
                                        new Dialogs.PickIndex() {
                                    @Override public void onPick(int which) {
                                        eRoleVoice.setText(which == 0 ? ""
                                                : arr.optJSONObject(which - 1)
                                                        .optString("voice_id", ""));
                                    }
                                });
                            }
                        });
                    } catch (final Exception e) {
                        ((android.app.Activity) c).runOnUiThread(new Runnable() {
                            @Override public void run() {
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
        choices[0] = "（留空 · 用全局默认）";
        System.arraycopy(common, 0, choices, 1, common.length);
        Dialogs.pickList((android.app.Activity) c, t,
                "角色音色 · " + VoiceProtocol.label(proto), choices, -1,
                new Dialogs.PickIndex() {
                    @Override public void onPick(int which) {
                        eRoleVoice.setText(which == 0 ? "" : choices[which]);
                    }
                });
    }

    /** Play one sentence with this role's effective voice sample. */
    private void listenVoice() {
        JSONObject o = null;
        try { o = PersonaCard.get(c, editId); } catch (Exception ignored) {}
        if (o == null) { toast("请先保存角色再试听"); return; }
        String savedVoice = PersonaCard.voiceId(c, editWho, VoiceProtocol.resolve(c));
        if (!savedVoice.equals(eRoleVoice.getText().toString().trim())) {
            toast("角色音色改动请先点「保存并同步」再试听");
            return;
        }
        final String conv = o.optString("convId", "");
        final String nm = eName.getText().toString().trim();
        final String text = "你好，我是" + (nm.length() > 0 ? nm : o.optString("name", "她"))
                + "，这是属于我的声音。";
        toast("正在合成试听…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final byte[] audio = LocalVoice.tts(c, text, conv);
                    if (audio == null || audio.length == 0)
                        throw new IllegalStateException("空音频");
                    final java.io.File f = new java.io.File(c.getFilesDir(),
                            "tts/persona_test.wav");
                    f.getParentFile().mkdirs();
                    java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                    fo.write(audio); fo.close();
                    ((android.app.Activity) c).runOnUiThread(new Runnable() {
                        @Override public void run() {
                            try {
                                android.media.MediaPlayer mp = new android.media.MediaPlayer();
                                mp.setDataSource(f.getAbsolutePath());
                                mp.prepare(); mp.start();
                                toast("试听已播放");
                            } catch (Exception e) {
                                toast("播放失败：" + e.getMessage());
                            }
                        }
                    });
                } catch (Exception e) {
                    LocalLog.error(c, "TTS", e);
                    final String msg = e.getMessage();
                    ((android.app.Activity) c).runOnUiThread(new Runnable() {
                        @Override public void run() { toast("试听失败：" + msg); }
                    });
                }
            }
        }).start();
    }

    /** Repaint the roster when any avatar was swapped elsewhere. */
    public void syncAvatars() {
        long v = Store.p(c).getLong("avatar_ver", 0L);
        if (v == avatarVer) return;
        avatarVer = v;
        refresh();
    }

    /** BACK from the edit screen returns to the card list first. */
    public boolean dismissEdit() {
        if (editLayer == null || editLayer.getVisibility() != View.VISIBLE)
            return false;
        closeEdit();
        return true;
    }

    private void doSave() {
        String name = eName.getText().toString().trim();
        if (name.length() == 0) {
            toast("给角色起个名字吧");
            return;
        }
        try {
            JSONObject o = editId.length() == 0 ? new JSONObject()
                    : PersonaCard.get(c, editId);
            if (o == null) o = new JSONObject();
            o.put("name", name);
            o.put("sign", eSign.getText().toString().trim());
            o.put("trait", eTrait.getText().toString().trim());
            o.put("call", eCall.getText().toString().trim());
            o.put("gender", editGender);
            if (editAvatarPath.length() > 0) o.put("avatar", editAvatarPath);
            o.put("prompt", ePrompt.getText().toString().trim());
            o.put("voice_prompt", eVoice.getText().toString().trim());
            String proto = VoiceProtocol.resolve(c);
            JSONObject ids = o.optJSONObject("voice_ids");
            if (ids == null) ids = new JSONObject();
            String rv = eRoleVoice.getText().toString().trim();
            if (rv.length() > 0) ids.put(proto, rv);
            else ids.remove(proto);
            o.put("voice_ids", ids);
            PersonaCard.save(c, o);
            Avatar.invalidate();
            closeEdit();
            refresh();
            toast("已保存并同步到消息页");
            if (onChanged != null) onChanged.run();
        } catch (Exception e) {
            toast("保存失败：" + e.getMessage());
        }
    }

    /** Show the chosen circular photo, or the default round "星" preset. */
    private void refreshAvatarPreview() {
        if (avatarPreview == null) return;
        String path = editAvatarPath;
        if (path.length() == 0 && editId.length() > 0) {
            try {
                JSONObject card = PersonaCard.get(c, editId);
                if (card != null) {
                    path = card.optString("avatar", "");
                    if (path.length() == 0) {
                        String cid = card.optString("convId", "");
                        if (cid.length() > 0) path = Store.botAvatarPath(c, cid);
                    }
                }
            } catch (Exception ignored) {}
        }
        Bitmap bm = path.length() > 0
                ? Avatar.circular(path, Ui.dp(c, 64)) : null;
        if (bm != null) {
            avatarPreview.setImageBitmap(bm);
        } else {
            avatarPreview.setImageDrawable(
                    Ui.avatar(c, "星", t.primary, 64, 22).getBackground());
        }
    }

    private byte[] readUri(Uri uri) {
        try {
            InputStream in = c.getContentResolver().openInputStream(uri);
            if (in == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    private void toast(String s) {
        android.widget.Toast.makeText(c, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    private TextView label(String s) {
        TextView v = Ui.text(c, s, 12, t.subText, true);
        v.setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 4));
        return v;
    }

    private EditText field(String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setTextColor(t.text);
        e.setHintTextColor(Ui.withAlpha(t.subText, 0x99));
        e.setTextSize(13);
        e.setBackground(Ui.outlineChip(Ui.withAlpha(t.subText, 0x0c),
                Ui.withAlpha(t.subText, 0x22), Ui.dp(c, 14)));
        e.setPadding(Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8));
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        return e;
    }

    /** Compact chip: TextView avoids Button's 48dp minimum height/width. */
    private TextView smallBtn(String s, int bg, int fg) {
        TextView b = new TextView(c);
        b.setText(s);
        b.setTextSize(11);
        b.setTextColor(fg);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setBackground(Ui.round(bg, Ui.dp(c, 12)));
        b.setPadding(Ui.dp(c, 7), Ui.dp(c, 3), Ui.dp(c, 7), Ui.dp(c, 3));
        Ui.press(b);
        return b;
    }

    /** Proportionally enlarged chip for 编辑/删除/取消/保存并同步. */
    private TextView bigChip(String s, int bg, int fg) {
        TextView b = new TextView(c);
        b.setText(s);
        b.setTextSize(14);
        b.setTextColor(fg);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setBackground(Ui.round(bg, Ui.dp(c, 12)));
        b.setPadding(Ui.dp(c, 14), Ui.dp(c, 10),
                Ui.dp(c, 14), Ui.dp(c, 10));
        Ui.press(b);
        return b;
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

    private LinearLayout.LayoutParams lp(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = top;
        return p;
    }

    private LinearLayout.LayoutParams rowLp() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }
}
