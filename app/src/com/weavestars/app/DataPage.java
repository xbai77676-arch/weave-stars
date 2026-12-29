package com.weavestars.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Level-3 page under 织星bot: export backup, import backup, view logs. */
public final class DataPage {
    private final Context c;
    private final Theme t;
    private final TextView stats, out, autoStatus;
    private final CheckBox autoSwitch;

    public DataPage(final Context c, Theme t) {
        this.c = c; this.t = t;
        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, 0, 0, 0);

        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Glass.liquid(c, t, Ui.dp(c, 20)));
        card.setPadding(Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14));

        card.addView(Ui.text(c, "数据", 16, t.text, true));
        stats = Ui.text(c, "", 11, t.subText, false);
        stats.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 12));
        card.addView(stats);

        autoSwitch = new CheckBox(c);
        autoSwitch.setText("自动备份（每天一次，覆盖 xlx_backup_auto.json）");
        autoSwitch.setTextColor(t.text);
        autoSwitch.setTextSize(13);
        autoSwitch.setChecked(Store.p(c).getBoolean(LocalBackup.AUTO_ON, true));
        autoStatus = Ui.text(c, "", 11, t.subText, false);
        autoStatus.setPadding(Ui.dp(c, 28), 0, 0, Ui.dp(c, 6));
        autoSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                Store.p(c).edit().putBoolean(LocalBackup.AUTO_ON, on).apply();
                autoStatus.setText(on ? LocalBackup.autoSummary(c) + "（开启后每 24 小时自动覆盖）"
                        : "自动备份已关闭，手动备份不受影响");
                if (on) {
                    new Thread(new Runnable() {
                        @Override public void run() { LocalBackup.autoTick(c); }
                    }).start();
                }
            }
        });
        card.addView(autoSwitch);
        card.addView(autoStatus);

        card.addView(btn("导出备份", new View.OnClickListener() {
            @Override public void onClick(View v) {
                out.setText("正在导出…");
                new Thread(new Runnable() {
                    @Override public void run() {
                        final String msg = exportMsg();
                        post(msg, !msg.startsWith("导出失败"));
                    }
                }).start();
            }
        }), lp(0, Ui.dp(c, 10)));

        card.addView(btn("导入备份", new View.OnClickListener() {
            @Override public void onClick(View v) { doRestore(); }
        }), lp(0, Ui.dp(c, 10)));

        card.addView(btn("查看日志", new View.OnClickListener() {
            @Override public void onClick(View v) { showLog(); }
        }), lp(0, Ui.dp(c, 10)));

        card.addView(btn("清除全部数据", new View.OnClickListener() {
            @Override public void onClick(View v) { confirmClear(); }
        }, true));

        out = Ui.text(c, "", 12, t.text, true);
        out.setPadding(0, Ui.dp(c, 10), 0, 0);
        card.addView(out);

        card.addView(Ui.text(c,
                "备份包保存在手机 Download，含聊天、日记、说说、心情、记忆、人格卡、"
                + "插件设置以及头像、封面、背景图片；不含聊天图片消息、视频和 API Key。"
                + "自动备份每天覆盖同一份 xlx_backup_auto.json，手动导出的时间戳备份保留不动。"
                + "换机时把备份包放进新手机 Download 再点「导入备份」。",
                11, t.subText, false), lp(Ui.dp(c, 14), 0));

        root.addView(card);
        scroll.addView(root);
        view = scroll;
        refreshStats();
    }

    public final View view;

    /** Count on a worker thread: exportAll parses every stored JSON array. */
    public void refreshStats() {
        stats.setText("统计中…");
        new Thread(new Runnable() {
            @Override public void run() {
                String text, auto;
                try {
                    JSONObject lb = LocalData.exportAll(c);
                    int moodRows = 0;
                    JSONObject md = lb.optJSONObject("mood_diary");
                    if (md != null && md.names() != null) {
                        JSONArray whos = md.names();
                        for (int i = 0; i < whos.length(); i++) {
                            JSONObject days = md.optJSONObject(whos.optString(i));
                            if (days == null || days.names() == null) continue;
                            JSONArray ds = days.names();
                            for (int j = 0; j < ds.length(); j++) {
                                JSONArray rows = days.optJSONArray(ds.optString(j));
                                if (rows != null) moodRows += rows.length();
                            }
                        }
                    }
                    int diaryN = len(lb.optJSONArray("diary"));
                    int momentN = len(lb.optJSONArray("moments"));
                    int memoryN = len(lb.optJSONArray("memories"));
                    text = "会话 " + Store.conversations(c).length()
                            + " 个 · 人格卡 " + PersonaCard.all(c).length()
                            + " 张\n日记 " + diaryN
                            + " 条 · 说说 " + momentN
                            + " 条 · 记忆 " + memoryN
                            + " 条 · 心情 " + moodRows + " 条"
                            + "\n本地媒体 " + LocalMedia.count(c) + " 个";
                    auto = Store.p(c).getBoolean(LocalBackup.AUTO_ON, true)
                            ? LocalBackup.autoSummary(c) + "（开启后每 24 小时自动覆盖）"
                            : "自动备份已关闭，手动备份不受影响";
                } catch (Exception e) {
                    text = "统计暂不可用";
                    auto = "";
                }
                final String st = text, au = auto;
                view.post(new Runnable() {
                    @Override public void run() {
                        stats.setText(st);
                        if (au.length() > 0) autoStatus.setText(au);
                    }
                });
            }
        }).start();
    }

    private String exportMsg() {
        try {
            return LocalBackup.write(c);
        } catch (Exception e) {
            LocalLog.error(c, "BACKUP", e);
            return "导出失败：" + e.getMessage();
        }
    }

    /** Let the user pick the backup file from Download (SAF document picker). */
    private void doRestore() {
        out.setText("请选择 Download 里的备份包…");
        try {
            android.content.Intent intent = new android.content.Intent(
                    android.content.Intent.ACTION_OPEN_DOCUMENT);
            intent.setType("application/json");
            intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);
            intent.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                    android.net.Uri.parse(
                            "content://com.android.externalstorage.documents/document/primary%3ADownload"));
            ((android.app.Activity) c).startActivityForResult(
                    intent, MainActivity.REQ_RESTORE_BACKUP);
        } catch (Exception e) {
            out.setText("打不开文件选择器：" + e.getMessage());
        }
    }

    /** Result delivered by MainActivity after the user picked a backup file. */
    public void showRestoreResult(final String msg) {
        post(msg, !msg.startsWith("导入失败") && !msg.startsWith("备份包")
                && !msg.startsWith("没找到"));
    }

    private static int len(JSONArray a) {
        return a == null ? 0 : a.length();
    }

    private void showLog() {
        final android.app.AlertDialog.Builder b =
                new android.app.AlertDialog.Builder(c);
        b.setTitle("织星本地运行日志");
        final TextView tv = Ui.text(c, "", 10, t.text, false);
        tv.setText(LocalLog.tail(c, 60));
        ScrollView sv = new ScrollView(c);
        sv.setBackgroundColor(t.solidPage);
        sv.addView(tv);
        sv.setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8));
        b.setView(sv);
        b.setPositiveButton("导出到 Download", new android.content.DialogInterface.OnClickListener() {
            @Override public void onClick(android.content.DialogInterface d, int w) {
                new Thread(new Runnable() {
                    @Override public void run() {
                        post(LocalLog.export(c), false);
                    }
                }).start();
            }
        });
        b.setNegativeButton("关闭", null);
        b.show();
    }

    /** API keys, endpoint configuration and appearance are kept on purpose. */
    private static final String[] KEEP_KEYS = {
            "local_api_key", "local_voice_api_key",
            "local_base_url", "local_voice_base_url", "local_balance_url",
            "local_model", "local_asr_model", "local_tts_model",
            "local_tts_voice", "local_tts_mode", "local_voice_ids", "local_mode",
            "theme", "night_mode", "font_size", "wallpaper_on",
            "tint_accent", "tint_dark", "tint_primary",
            "drawer_cover_path", "drawer_show_path", "stage_bg_path",
            "device_id", "lb_plugins", "local_voice_protocol"
    };

    private void confirmClear() {
        Dialogs.confirm((android.app.Activity) c, t, "清除全部数据",
                "将清空所有角色卡、会话、记忆星图、日记、说说、心情、群聊、"
                        + "插件设置与本地媒体缓存；API Key、接口地址和主题设置会保留。"
                        + "\n\n此操作不可恢复，建议先导出备份。",
                "确认清除", new Runnable() {
                    @Override public void run() { clearBusinessData(); }
                }, true);
    }

    /** Delete on a worker thread: media/tts may hold thousands of files. */
    private void clearBusinessData() {
        out.setText("正在清除数据…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    int keepNextRole = 0;
                    try { keepNextRole = LocalData.proactive(c).optInt("next_role", 0); }
                    catch (Exception ignored) {}
                    Set<String> keep = new HashSet<String>(Arrays.asList(KEEP_KEYS));
                    SharedPreferences pref = Store.p(c);
                    SharedPreferences.Editor ed = pref.edit();
                    Map<String, ?> all = pref.getAll();
                    int removed = 0;
                    for (String k : all.keySet()) {
                        if (!keep.contains(k)) { ed.remove(k); removed++; }
                    }
                    ed.apply();
                    int files = deleteContents(new File(c.getFilesDir(), "media"))
                            + deleteContents(new File(c.getFilesDir(), "tts"))
                            + deleteContents(new File(c.getFilesDir(), VoiceClone.DIR));
                    Store.ensureDefaults(c);
                    try {
                        JSONObject st = new JSONObject();
                        st.put("next_role", keepNextRole);
                        LocalData.proactivePut(c, st);
                    } catch (Exception ignored) {}
                    LocalLog.record(c, "RESET", "removed=" + removed
                            + " files=" + files + " next_role=" + keepNextRole);
                    final int removedN = removed;
                    view.post(new Runnable() {
                        @Override public void run() {
                            android.widget.Toast.makeText(c,
                                    "已清除业务数据（" + removedN + " 项），正在重启…",
                                    android.widget.Toast.LENGTH_SHORT).show();
                            restartApp();
                        }
                    });
                } catch (final Exception e) {
                    LocalLog.error(c, "RESET", e);
                    view.post(new Runnable() {
                        @Override public void run() {
                            out.setText("清除失败：" + e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private static int deleteContents(File dir) {
        if (dir == null || !dir.isDirectory()) return 0;
        File[] fs = dir.listFiles();
        if (fs == null) return 0;
        int n = 0;
        for (File f : fs) {
            if (f.isDirectory()) n += deleteContents(f);
            else if (f.delete()) n++;
        }
        return n;
    }

    private void restartApp() {
        try {
            android.content.Intent i = new android.content.Intent(c, MainActivity.class);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                    | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
            c.startActivity(i);
            if (c instanceof android.app.Activity)
                ((android.app.Activity) c).finishAffinity();
        } catch (Exception e) {
            android.os.Process.killProcess(android.os.Process.myPid());
        }
    }

    private void post(final String msg) { post(msg, false); }

    private void post(final String msg, final boolean ok) {
        view.post(new Runnable() {
            @Override public void run() {
                out.setText(msg);
                toast(msg);
                if (ok) refreshStats();
            }
        });
    }

    private void toast(String s) {
        android.widget.Toast.makeText(c, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    private Button btn(String s, View.OnClickListener o) {
        return btn(s, o, false);
    }

    private Button btn(String s, View.OnClickListener o, boolean danger) {
        Button b = new Button(c);
        b.setText(s);
        b.setTextSize(13);
        b.setTextColor(danger ? Dialogs.DANGER : t.primary);
        b.setBackground(Ui.round(Ui.withAlpha(
                danger ? Dialogs.DANGER : t.primary, 0x18), Ui.dockR(c)));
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
