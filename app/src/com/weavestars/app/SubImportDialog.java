package com.weavestars.app;

import android.app.Activity;
import android.widget.EditText;
import android.widget.Toast;

/**
 * Shared "import subscription / pick preset" entry for the main API card and
 * the two generation plugin cards. Presets only fill fields — any OpenAI
 * compatible endpoint, including a local model server, works the same way.
 */
public final class SubImportDialog {

    private SubImportDialog() {}

    /**
     * @param presets rows of {label, baseUrl, apiKey, model}; apiKey/model may
     *                 be empty, and a null presets array hides the preset button.
     */
    public static void open(final Activity a, Theme t, String title,
                            final EditText[] fields, final String[][] presets) {
        final EditText base = fields[0], key = fields[1], model = fields[2];
        String[] labels = new String[(presets == null ? 0 : presets.length) + 1];
        int n = 0;
        labels[n++] = "导入订阅（链接 / 配置 / 任意格式 Key）";
        if (presets != null) {
            for (int i = 0; i < presets.length; i++) labels[n++] = presets[i][0];
        }
        Dialogs.choose(a, t, title, labels, "", new Dialogs.Pick() {
            @Override public void onPick(String value) {
                int index = 0;
                for (int i = 0; i < labels.length; i++) {
                    if (labels[i].equals(value)) { index = i; break; }
                }
                if (index == 0) {
                    Dialogs.promptLong(a, t, "导入订阅",
                            "", "粘贴订阅链接、配置文本或 Key（不限 sk- 前缀）",
                            new Dialogs.Text() {
                        @Override public void onText(String raw) {
                            SubImport.Result r = SubImport.parse(raw);
                            if (r.baseUrl.length() > 0) base.setText(r.baseUrl);
                            if (r.apiKey.length() > 0) key.setText(r.apiKey);
                            if (r.model.length() > 0) model.setText(r.model);
                            toast(a, r.summary());
                        }
                    });
                    return;
                }
                String[] row = presets[index - 1];
                base.setText(row.length > 1 ? row[1] : "");
                if (row.length > 2 && row[2].length() > 0) key.setText(row[2]);
                model.setText(row.length > 3 ? row[3] : "");
                toast(a, "已填入「" + row[0] + "」预设，可继续修改");
            }
        });
    }

    private static void toast(Activity a, String s) {
        try { Toast.makeText(a, s, Toast.LENGTH_SHORT).show(); }
        catch (Exception ignored) {}
    }
}
