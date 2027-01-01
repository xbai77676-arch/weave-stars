package com.weavestars.app;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Level-3 page under 织星bot: scan-to-bind QQ official bots, bind each bot to
 * an existing or new persona, and push local replies / proactive tasks back to
 * the owner's QQ private chat. Credentials never leave the phone.
 */
public final class QQBotPage {
    private final Context c;
    private final Theme t;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LinearLayout botsBox;
    private final TextView statusText, envText, qrStatus;
    private final Switch onSwitch;
    private final LinearLayout qrBox;
    private final ImageView qrImage;
    private final Map<String, TextView> stateViews = new HashMap<String, TextView>();
    private final Runnable onNewRole;
    private String qrUrl;
    private Bitmap qrBitmap;
    String pendingNewRoleAppId = "";
    private String pendingNewRoleSecret = "";
    private String pendingNewRoleOwner = "";
    private java.util.Set<String> roleSnapshot = new java.util.HashSet<String>();
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            statusText.setText("连接状态：" + QQBotBridge.status());
            for (Map.Entry<String, TextView> e : stateViews.entrySet()) {
                e.getValue().setText("状态：" + QQBotBridge.stateOf(e.getKey()));
            }
            main.postDelayed(this, 3000L);
        }
    };

    public QQBotPage(final Context c, Theme t) {
        this(c, t, null);
    }

    public QQBotPage(final Context c, Theme t, Runnable onNewRole) {
        this.c = c; this.t = t; this.onNewRole = onNewRole;
        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        final LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, 0, 0, 0);

        // 1. Master switch
        LinearLayout swCard = card();
        swCard.addView(title("QQbot 本地连接"));
        onSwitch = new Switch(c);
        onSwitch.setText("开启 QQbot（前台服务保活）");
        onSwitch.setTextSize(15);
        onSwitch.setTextColor(t.text);
        onSwitch.setChecked(QQBotBridge.isOn(c));
        swCard.addView(onSwitch);
        statusText = Ui.text(c, "连接状态：" + QQBotBridge.status(), 13, t.subText, false);
        statusText.setPadding(0, Ui.dp(c, 2), 0, 0);
        swCard.addView(statusText);
        onSwitch.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                QQBotBridge.setOn(c, on);
                QQBotService.sync(c);
                refreshBots();
                toast(on ? "已开启 QQbot" : "已关闭 QQbot");
            }
        });
        root.addView(swCard, lp(0, Ui.dp(c, 8)));

        // 2. Scan to bind
        LinearLayout scan = card();
        scan.addView(title("扫码创建并绑定 QQ 机器人"));
        scan.addView(Ui.text(c,
                "手机 QQ 扫码或在 QQ 内打开绑定链接，即可一键创建官方机器人；"
                + "绑定成功自动获得 AppID、AppSecret 与你的 QQ 私聊 ID，无需手动申请资质。",
                13, t.subText, false));
        scan.addView(btnRow(
                btn("扫码绑定新机器人", new View.OnClickListener() {
                    @Override public void onClick(View v) { startScan(); }
                }),
                btn("手动填凭证", new View.OnClickListener() {
                    @Override public void onClick(View v) { showEdit(null, "", "", ""); }
                })), lp(0, Ui.dp(c, 8)));

        qrBox = new LinearLayout(c);
        qrBox.setOrientation(LinearLayout.VERTICAL);
        qrBox.setGravity(Gravity.CENTER_HORIZONTAL);
        qrBox.setVisibility(View.GONE);
        LinearLayout qrPlate = new LinearLayout(c);
        qrPlate.setBackground(Ui.round(0xFFFFFFFF, Ui.dp(c, 14)));
        qrPlate.setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8));
        qrPlate.setGravity(Gravity.CENTER);
        qrImage = new ImageView(c);
        qrImage.setAdjustViewBounds(true);
        qrImage.setMaxWidth(Ui.dp(c, 180));
        qrImage.setMaxHeight(Ui.dp(c, 180));
        qrPlate.addView(qrImage);
        LinearLayout.LayoutParams pp = lp(0, Ui.dp(c, 6));
        pp.gravity = Gravity.CENTER_HORIZONTAL;
        qrBox.addView(qrPlate, pp);
        qrStatus = Ui.text(c, "", 13, t.subText, false);
        qrStatus.setGravity(Gravity.CENTER);
        qrBox.addView(qrStatus, lp(0, Ui.dp(c, 8)));
        LinearLayout qrBtns = new LinearLayout(c);
        qrBtns.setOrientation(LinearLayout.VERTICAL);
        qrBtns.addView(btnRow(
                btn("在浏览器打开", new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (qrUrl == null) { toast("二维码还没生成"); return; }
                        if (!QQBotQrConnect.openInBrowser(c, qrUrl))
                            toast("无法打开浏览器，请点「复制链接」后手动打开");
                    }
                }),
                btn("复制链接", new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (qrUrl == null) { toast("二维码还没生成"); return; }
                        try {
                            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                                    c.getSystemService(Context.CLIPBOARD_SERVICE);
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("QQbot 绑定链接", qrUrl));
                            toast("绑定链接已复制，可粘贴到浏览器或 QQ 打开");
                        } catch (Exception e) { toast("复制失败：" + e.getMessage()); }
                    }
                })));
        qrBtns.addView(btnRow(
                btn("保存二维码", new View.OnClickListener() {
                    @Override public void onClick(View v) { saveQr(); }
                }),
                btn("取消", new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        QQBotQrConnect.cancel(); qrBox.setVisibility(View.GONE);
                    }
                })), lp(Ui.dp(c, 8), 0));
        qrBox.addView(qrBtns, lp(0, 0));
        scan.addView(qrBox, lp(0, Ui.dp(c, 8)));
        root.addView(scan, lp(0, Ui.dp(c, 8)));

        // 3. Environment
        LinearLayout envCard = card();
        envCard.addView(title("运行环境"));
        envText = Ui.text(c, "", 13, t.text, false);
        envCard.addView(envText);
        envCard.addView(btnRow(btn("切换正式 / 沙箱环境", new View.OnClickListener() {
            @Override public void onClick(View v) {
                String next = QQBotBridge.isSandbox(c) ? "prod" : "sandbox";
                Store.p(c).edit().putString(QQBotBridge.KEY_ENV, next).apply();
                updateEnv();
                toast(next.equals("sandbox") ? "已切到旧版沙箱环境" : "已切到统一正式环境");
            }
        }), null), lp(0, Ui.dp(c, 8)));
        envCard.addView(Ui.text(c,
                "2026-08 起 QQ 开放平台已统一接口域名，扫码快速创建的机器人支持手机直连，"
                + "默认使用正式地址；若管理端启用了 IP 白名单，需把手机当前公网 IP 加入白名单。"
                + "「沙箱环境」仅保留给旧版沙箱配置。",
                13, t.subText, false), lp(0, 0));
        root.addView(envCard, lp(0, Ui.dp(c, 8)));
        updateEnv();

        // 4. Bound bots
        LinearLayout listCard = card();
        listCard.addView(title("已绑定的机器人"));
        botsBox = new LinearLayout(c);
        botsBox.setOrientation(LinearLayout.VERTICAL);
        listCard.addView(botsBox);
        root.addView(listCard, lp(0, Ui.dp(c, 8)));

        // 5. Checklist
        LinearLayout prep = card();
        prep.addView(title("需要准备什么"));
        prep.addView(Ui.text(c,
                "1. 手机安装并登录 QQ，使用你想接收消息的 QQ 号。\n"
                + "2. 点上方「扫码绑定新机器人」，用手机 QQ 扫码，或点「在浏览器打开」完成授权；"
                + "每扫一次创建并绑定一个机器人，可重复添加多个。\n"
                + "3. 为每个机器人选择「绑定已有角色」或「为此 bot 新建角色」。\n"
                + "4. 在「织星bot › 模型接口」配置好织星本地 API 地址、Key 与模型。\n"
                + "5. 打开总开关并保持通知栏前台服务运行；首次绑定即自动关联号主私聊，"
                + "手动填凭证时，需用号主 QQ 给机器人发一条私聊消息完成关联。",
                13, t.text, false));
        root.addView(prep, lp(0, Ui.dp(c, 8)));

        // 6. Notes
        LinearLayout notes = card();
        notes.addView(title("注意事项"));
        notes.addView(Ui.text(c,
                "• 双向联动：QQ 消息进入绑定角色的本地会话并落记忆；本地对话回复、"
                + "主动消息、自动日记/说说会按角色回推到号主自己的 QQ 私聊，不会回环刷屏。\n"
                + "• 主动消息受平台约束：用户可在 QQ 关闭「允许主动发送」，单关系限 20 条/分钟；"
                + "被关闭或超频时 App 只暂停该 bot 回推并记录日志，不阻塞本地功能。\n"
                + "• 被动回复 60 分钟内有效，过期自动改走主动消息接口。\n"
                + "• 保活：需在系统里允许忽略电池优化，进程被杀会断线，重连后自动恢复。\n"
                + "• 凭证仅存本机，不写入备份；官方要求访问凭证勿放前端，"
                + "因此只适合自己体验的机器人，请勿填入高权限生产凭证。\n"
                + "• 群聊：把机器人拉进你是群主/管理员的群后，群主在手机 QQ 的群成员列表点机器人，"
                + "可单独开启「接收群内全部消息」与「允许主动在群聊内发言」。"
                + "全量模式下被 @、被叫角色名或提到「织星」时立即接话；其余聊天每群约 3 分钟冷却、"
                + "每 4 条最多接 1 句，不写入角色私聊记忆；"
                + "群主动消息受单群频控，群主关闭后自动停推。\n"
                + "• 不支持 Qzone（QQ 空间）说说发布：官方机器人 v2 没有说说接口，"
                + "自动说说与日记会以「【说说】」「【日记】」消息回推到号主 QQ 私聊。",
                13, t.subText, false));
        root.addView(notes, lp(0, 0));

        scroll.addView(root);
        view = scroll;
        refreshBots();
        tick.run();
    }

    public final View view;

    private void updateEnv() {
        envText.setText("当前：" + (QQBotBridge.isSandbox(c)
                ? "沙箱环境（旧版域名，可能不可用）" : "正式环境（手机直连）"));
    }

    private void startScan() {
        qrBox.setVisibility(View.VISIBLE);
        qrImage.setImageDrawable(null);
        qrStatus.setText("正在获取绑定二维码…");
        QQBotQrConnect.start(c, new QQBotQrConnect.Listener() {
            @Override public void onQr(String url, Bitmap bm) {
                qrUrl = url; qrBitmap = bm;
                qrImage.setImageBitmap(bm);
            }
            @Override public void onStatus(String s) { qrStatus.setText(s); }
            @Override public void onSuccess(QQBotQrConnect.Result r) {
                qrBox.setVisibility(View.GONE);
                toast("绑定成功：" + r.appId);
                showEdit(null, r.appId, r.appSecret, r.userOpenid);
            }
            @Override public void onFailure(String msg) {
                qrStatus.setText(msg);
                toast(msg);
            }
        });
    }

    private void saveQr() {
        if (qrBitmap == null) { toast("二维码还没生成"); return; }
        try {
            File f = new File(c.getFilesDir(), "qqbot_bind_qr.png");
            FileOutputStream out = new FileOutputStream(f);
            qrBitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
            out.close();
            MediaSave.saveImage(c, f, "qqbot_bind_qr.png");
            toast("二维码已保存到相册");
        } catch (Exception e) {
            toast("保存失败：" + e.getMessage());
        }
    }

    private void refreshBots() {
        stateViews.clear();
        botsBox.removeAllViews();
        JSONArray arr = QQBotBridge.bots(c);
        if (arr.length() == 0) {
            botsBox.addView(Ui.text(c, "还没有绑定机器人，点上方扫码开始。",
                    13, t.subText, false));
            return;
        }
        for (int i = 0; i < arr.length(); i++) {
            final JSONObject b = arr.optJSONObject(i);
            if (b == null) continue;
            final String appId = b.optString("appid", "");
            LinearLayout item = new LinearLayout(c);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setBackground(Ui.round(Ui.withAlpha(t.subText, 0x0a), Ui.dp(c, 14)));
            item.setPadding(Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8));
            String label = b.optString("label", "");
            if (label.length() == 0) label = "QQ 机器人";
            item.addView(Ui.text(c, label + "  (" + mask(appId) + ")", 13, t.text, true));
            String who = b.optString("who", "");
            String role = who.length() == 0 ? "默认角色"
                    : (PersonaCard.nameForWho(c, who) + "（" + who + "）");
            item.addView(Ui.text(c, "绑定角色：" + role, 13, t.subText, false),
                    lp(Ui.dp(c, 5), 0));
            boolean bound = b.optString("ownerOpenid", "").length() > 0;
            item.addView(Ui.text(c, "号主私聊：" + (bound ? "已绑定" : "等待号主发一条私聊"),
                    13, bound ? t.primary : t.subText, false), lp(Ui.dp(c, 4), 0));
            TextView st = Ui.text(c, "状态：" + QQBotBridge.stateOf(appId),
                    13, t.subText, false);
            st.setPadding(0, Ui.dp(c, 2), 0, 0);
            stateViews.put(appId, st);
            item.addView(st);
            item.addView(btnRow(
                    btn("编辑", new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            showEdit(b, "", "", "");
                        }
                    }),
                    btn("删除", new View.OnClickListener() {
                        @Override public void onClick(View v) { confirmDelete(appId); }
                    })), lp(Ui.dp(c, 8), 0));
            botsBox.addView(item, lp(0, Ui.dp(c, 8)));
        }
    }

    private static String mask(String id) {
        if (id == null || id.length() <= 6) return id == null ? "" : id;
        return id.substring(0, 4) + "***" + id.substring(id.length() - 3);
    }

    private void confirmDelete(final String appId) {
        glassDialog("删除机器人", "删除后该机器人将断开连接，本地聊天与角色卡保留。确定删除？",
                "删除", new Runnable() {
                    @Override public void run() {
                        JSONArray arr = QQBotBridge.bots(c);
                        JSONArray keep = new JSONArray();
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject b = arr.optJSONObject(i);
                            if (b != null && !appId.equals(b.optString("appid", "")))
                                keep.put(b);
                        }
                        QQBotBridge.saveBots(c, keep);
                        QQBotService.sync(c);
                        refreshBots();
                    }
                }, "取消");
    }

    /** Rounded glass card dialog consistent with the rest of the app. */
    private Dialog glassDialog(String title, Object body, String okText,
                               final Runnable onOk, String cancelText) {
        final Dialog[] box = new Dialog[1];
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Glass.menuGlass(c, t, Ui.dp(c, 20)));
        card.setPadding(Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 16));
        card.addView(Ui.text(c, title, 16, t.text, true), lp(0, Ui.dp(c, 10)));
        if (body instanceof View) {
            card.addView((View) body);
        } else if (body != null) {
            card.addView(Ui.text(c, body.toString(), 13, t.subText, false), lp(0, Ui.dp(c, 12)));
        }
        card.addView(btnRow(
                cancelText == null ? null : btn(cancelText, new View.OnClickListener() {
                    @Override public void onClick(View v) { box[0].dismiss(); }
                }),
                btn(okText, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        box[0].dismiss();
                        if (onOk != null) onOk.run();
                    }
                })), lp(Ui.dp(c, 14), 0));
        final Dialog d = new Dialog(c);
        box[0] = d;
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(card);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setDimAmount(0.55f);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            Ui.immersiveDialog(w, c);
            Glass.blurWindow(w, c);
        }
        d.show();
        if (w != null) {
            w.setLayout(Ui.dp(c, 330), WindowManager.LayoutParams.WRAP_CONTENT);
        }
        return d;
    }

    private void showEdit(final JSONObject existing, String preAppId,
                          String preSecret, String preOwner) {
        showEdit(existing, preAppId, preSecret, preOwner, "");
    }

    private void showEdit(final JSONObject existing, String preAppId,
                          String preSecret, String preOwner, String preWho) {
        LinearLayout form = new LinearLayout(c);
        form.setOrientation(LinearLayout.VERTICAL);
        final EditText eLabel = field("备注名（可选）",
                existing == null ? "" : existing.optString("label", ""));
        final EditText eAppId = field("AppID",
                existing != null ? existing.optString("appid", "") : preAppId);
        final EditText eSecret = field("AppSecret",
                existing != null ? existing.optString("secret", "") : preSecret);
        form.addView(Ui.text(c, "备注名（可选）", 13, t.subText, false));
        form.addView(eLabel, lp(0, Ui.dp(c, 6)));
        form.addView(Ui.text(c, "AppID", 13, t.subText, false));
        form.addView(eAppId, lp(0, Ui.dp(c, 6)));
        form.addView(Ui.text(c, "AppSecret", 13, t.subText, false));
        form.addView(eSecret, lp(0, Ui.dp(c, 6)));

        final List<String> whos = new ArrayList<String>();
        final List<String> names = new ArrayList<String>();
        whos.add(""); names.add("默认角色");
        JSONArray cards = PersonaCard.all(c);
        int selected = 0;
        String whoNow = preWho.length() > 0 ? preWho
                : (existing == null ? "" : existing.optString("who", ""));
        for (int i = 0; i < cards.length(); i++) {
            JSONObject o = cards.optJSONObject(i);
            if (o == null) continue;
            String w = o.optString("who", "");
            String n = o.optString("name", "新角色");
            whos.add(w); names.add(n + "（已有角色）");
            if (w.equals(whoNow)) selected = whos.size() - 1;
        }
        whos.add("__NEW__"); names.add("＋ 为此 bot 新建角色");
        form.addView(Ui.text(c, "绑定角色", 13, t.subText, false));
        final Spinner spin = new Spinner(c);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(c,
                android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spin.setAdapter(adapter);
        spin.setSelection(selected);
        form.addView(spin, lp(0, Ui.dp(c, 6)));
        final Dialog[] dlgBox = new Dialog[1];
        spin.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                if (!"__NEW__".equals(whos.get(pos))) return;
                roleSnapshot = new java.util.HashSet<String>();
                JSONArray all = PersonaCard.all(c);
                for (int i = 0; i < all.length(); i++) {
                    JSONObject o = all.optJSONObject(i);
                    if (o != null) roleSnapshot.add(o.optString("who", ""));
                }
                pendingNewRoleAppId = existing == null
                        ? eAppId.getText().toString().trim()
                        : existing.optString("appid", "");
                pendingNewRoleSecret = existing == null
                        ? eSecret.getText().toString().trim()
                        : existing.optString("secret", "");
                pendingNewRoleOwner = existing == null ? preOwner
                        : existing.optString("ownerOpenid", "");
                if (dlgBox[0] != null) dlgBox[0].dismiss();
                if (onNewRole != null) onNewRole.run();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) {}
        });

        final String owner = existing == null ? preOwner : existing.optString("ownerOpenid", "");
        final String oldAppId = existing == null ? "" : existing.optString("appid", "");
        final Button[] testBtnBox = new Button[1];
        testBtnBox[0] = btn("测试凭证与网关", new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String appid = eAppId.getText().toString().trim();
                final String sec = eSecret.getText().toString().trim();
                if (appid.length() == 0 || sec.length() == 0) {
                    toast("请先填写 AppID 与 AppSecret");
                    return;
                }
                testBtnBox[0].setEnabled(false);
                testBtnBox[0].setText("正在测试…");
                new Thread(new Runnable() {
                    @Override public void run() {
                        final String msg = QQBotBridge.test(c, appid, sec);
                        main.post(new Runnable() {
                            @Override public void run() {
                                testBtnBox[0].setEnabled(true);
                                testBtnBox[0].setText("测试凭证与网关");
                                toast(msg);
                            }
                        });
                    }
                }).start();
            }
        });
        form.addView(testBtnBox[0], lp(0, 0));

        dlgBox[0] = glassDialog(existing == null ? "添加 QQ 机器人" : "编辑 QQ 机器人",
                form, "保存", new Runnable() {
                    @Override public void run() {
                        String appid = eAppId.getText().toString().trim();
                        String sec = eSecret.getText().toString().trim();
                        if (appid.length() == 0 || sec.length() == 0) {
                            toast("AppID 与 AppSecret 不能为空");
                            return;
                        }
                        String roleWho = whos.get(spin.getSelectedItemPosition());
                        if ("__NEW__".equals(roleWho)) roleWho = "";
                        JSONObject item = existing == null ? new JSONObject() : existing;
                        try {
                            item.put("label", eLabel.getText().toString().trim());
                            item.put("appid", appid);
                            item.put("secret", sec);
                            item.put("who", roleWho);
                            if (owner.length() > 0) item.put("ownerOpenid", owner);
                        } catch (Exception ignored) {}
                        saveBot(item, oldAppId);
                    }
                }, "取消");
    }

    /** Reopen the bot editor after a new role card was saved in the persona page. */
    public void openEditAfterRoleCreated(String appId) {
        JSONObject existing = null;
        JSONArray arr = QQBotBridge.bots(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject b = arr.optJSONObject(i);
            if (b != null && appId.length() > 0 && appId.equals(b.optString("appid", ""))) {
                existing = b; break;
            }
        }
        String newWho = "";
        JSONArray cards = PersonaCard.all(c);
        for (int i = 0; i < cards.length(); i++) {
            JSONObject o = cards.optJSONObject(i);
            if (o == null) continue;
            String w = o.optString("who", "");
            if (w.length() > 0 && !roleSnapshot.contains(w)) { newWho = w; break; }
        }
        showEdit(existing, pendingNewRoleAppId, pendingNewRoleSecret,
                pendingNewRoleOwner, newWho);
    }

    private void saveBot(JSONObject item, String oldAppId) {
        JSONArray arr = QQBotBridge.bots(c);
        JSONArray out = new JSONArray();
        boolean found = false;
        String appId = item.optString("appid", "");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject b = arr.optJSONObject(i);
            if (b == null) continue;
            String old = b.optString("appid", "");
            if (oldAppId.length() > 0 && old.equals(oldAppId)) {
                out.put(item); found = true;
            } else if (!old.equals(appId)) {
                out.put(b);
            }
        }
        if (!found) out.put(item);
        QQBotBridge.saveBots(c, out);
        if (!QQBotBridge.isOn(c)) {
            QQBotBridge.setOn(c, true);
            onSwitch.setChecked(true);
        }
        QQBotService.sync(c);
        refreshBots();
        toast("已保存并同步 QQbot");
    }

    private EditText field(String hint, String value) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setText(value);
        e.setTextSize(13);
        e.setTextColor(t.text);
        e.setSingleLine(true);
        e.setBackground(Ui.round(Ui.withAlpha(t.subText, 0x0c), Ui.dp(c, 14)));
        e.setPadding(Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8));
        return e;
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(Glass.liquid(c, t, Ui.dp(c, 18)));
        l.setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 12));
        return l;
    }

    /** Uniform two-column pill row (or one full-width pill when b is null). */
    private LinearLayout btnRow(Button a, Button b) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        int gap = Ui.dp(c, 8);
        int h = Ui.dp(c, 34);
        if (a != null) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, h, 1f);
            p.rightMargin = b == null ? 0 : gap / 2;
            a.setLayoutParams(p);
            r.addView(a);
        }
        if (b != null) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, h, 1f);
            p.leftMargin = a == null ? 0 : gap / 2;
            b.setLayoutParams(p);
            r.addView(b);
        }
        return r;
    }

    private TextView title(String s) {
        TextView tv = Ui.text(c, s, 15, t.text, true);
        tv.setPadding(0, 0, 0, Ui.dp(c, 6));
        return tv;
    }

    private Button btn(String s, View.OnClickListener o) {
        Button b = new Button(c);
        b.setText(s);
        b.setTextSize(13);
        b.setTextColor(t.primary);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setBackground(Ui.round(Ui.withAlpha(t.primary, 0x18), Ui.dp(c, 14)));
        b.setPadding(Ui.dp(c, 10), 0, Ui.dp(c, 10), 0);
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

    private void toast(String s) {
        Toast.makeText(c, s, Toast.LENGTH_SHORT).show();
    }
}
