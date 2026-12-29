package com.weavestars.app;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Export / import the complete phone-local brain dataset as one JSON file.
 * The migration package produced on the cloud server contains:
 *   conversations[] — id/title/kind/messages[{m,t,s}]
 *   local_brain     — LocalData.exportAll(): moods, diary, moments, memories
 */
public final class LocalMigration {
    private LocalMigration() {}

    public static final String IMPORT_FILE =
            "/sdcard/Download/weavestars_import.json";

    public static JSONObject exportPackage(Context c) {
        JSONObject root = new JSONObject();
        try {
            root.put("format", "xlx-local-v1");
            root.put("exported_at", System.currentTimeMillis());
            JSONArray convs = new JSONArray();
            JSONArray all = Store.conversations(c);
            for (int i = 0; i < all.length(); i++) {
                JSONObject o = all.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "");
                JSONObject co = new JSONObject();
                co.put("id", id);
                co.put("title", o.optString("title", ""));
                co.put("kind", PersonaCard.whoFor(c, id));
                co.put("bot_avatar", o.optString("bot_avatar", ""));
                co.put("bot_name", o.optString("bot_name", ""));
                co.put("messages", Store.messages(c, id));
                convs.put(co);
            }
            root.put("conversations", convs);
            root.put("starmap", LocalMemoryGraph.all(c));
            root.put("local_brain", LocalData.exportAll(c));
        } catch (Exception ignored) {}
        return root;
    }

    /**
     * Restore persona cards from imported conversations when a package has no
     * personas array (e.g. personal-edition migration packages), and rebind
     * existing same-name cards to the imported conversation id. Must run before
     * buildWhoMap so role-scoped data lands on the right card.
     */
    private static void syncPersonasFromConversations(Context c, JSONObject root) {
        JSONArray convs = root.optJSONArray("conversations");
        if (convs == null) return;
        try {
            JSONArray existing = Store.conversations(c);
            for (int i = 0; i < convs.length(); i++) {
                JSONObject co = convs.optJSONObject(i);
                if (co == null) continue;
                String title = co.optString("title", "").trim();
                if (title.length() == 0) continue;
                String cid = "";
                for (int j = 0; j < existing.length(); j++) {
                    JSONObject o = existing.optJSONObject(j);
                    if (o != null && title.equals(o.optString("title", ""))) {
                        cid = o.optString("id", ""); break;
                    }
                }
                JSONArray cards = PersonaCard.all(c);
                JSONObject found = null;
                for (int j = 0; j < cards.length(); j++) {
                    JSONObject o = cards.optJSONObject(j);
                    if (o != null && title.equals(o.optString("name", ""))) {
                        found = o; break;
                    }
                }
                String bav = co.optString("bot_avatar", "");
                if (found == null) {
                    // Let PersonaCard.save assign a fresh dynamic who/id;
                    // reusing the legacy kind (qq/tg/...) would break buildWhoMap.
                    JSONObject card = new JSONObject();
                    card.put("name", title);
                    card.put("convId", cid);
                    if (bav.length() > 0) card.put("avatar", bav);
                    card.remove("builtin");
                    PersonaCard.save(c, card);
                } else {
                    found.remove("builtin");
                    String oldCid = found.optString("convId", "");
                    String oldAv = found.optString("avatar", "");
                    if (oldAv.length() == 0 && bav.length() > 0) {
                        found.put("avatar", bav);
                    } else if (oldAv.length() > 0 && oldCid.length() > 0
                            && !oldCid.equals(cid)) {
                        JSONObject oldConv = Store.conversation(c, oldCid);
                        if (oldConv != null
                                && oldConv.optString("bot_avatar", "").length() == 0)
                            Store.setBotAvatarPath(c, oldCid, oldAv);
                    }
                    if (cid.length() > 0 && !cid.equals(found.optString("convId", ""))) {
                        found.put("convId", cid);
                        PersonaCard.save(c, found);
                    }
                }
            }
        } catch (Exception e) { LocalLog.error(c, "IMPORT", e); }
    }

    /**
     * Legacy packages identify roles by fixed keys (qq/tg/gemini/xiaoqian) and
     * put the role name in conversations[].title. Commercial editions create
     * their own persona cards with dynamic who keys, so match by name and
     * translate every role-scoped row onto the current card's who.
     */
    private static Map<String, String> buildWhoMap(Context c, JSONObject root) {
        Map<String, String> map = new HashMap<String, String>();
        Map<String, String> byName = new HashMap<String, String>();
        JSONArray cards = PersonaCard.all(c);
        for (int i = 0; i < cards.length(); i++) {
            JSONObject o = cards.optJSONObject(i);
            if (o == null) continue;
            String n = o.optString("name", "").trim();
            String w = o.optString("who", "").trim();
            if (n.length() > 0 && w.length() > 0) byName.put(n, w);
        }
        if (byName.isEmpty()) return map;
        // Old who keys come from the package's persona cards (commercial
        // backups) or conversation titles (personal-edition migration packs).
        // Pair each legacy key with ONE card of the same name; never derive
        // identity from conversations[].kind, which is "qq" for every row.
        Map<String, String> legacyByName = new HashMap<String, String>();
        JSONArray personas = root.optJSONArray("personas");
        if (personas != null) {
            for (int i = 0; i < personas.length(); i++) {
                JSONObject po = personas.optJSONObject(i);
                if (po == null) continue;
                String n = po.optString("name", "").trim();
                String w = po.optString("who", "").trim();
                if (n.length() > 0 && w.length() > 0) legacyByName.put(n, w);
            }
        }
        JSONArray convs = root.optJSONArray("conversations");
        if (convs != null && legacyByName.isEmpty()) {
            for (int i = 0; i < convs.length(); i++) {
                JSONObject co = convs.optJSONObject(i);
                if (co == null) continue;
                String t = co.optString("title", "").trim();
                String k = co.optString("kind", "").trim();
                if (t.length() > 0 && k.length() > 0) legacyByName.put(t, k);
            }
        }
        Set<String> used = new HashSet<String>();
        for (Map.Entry<String, String> e : legacyByName.entrySet()) {
            String target = byName.get(e.getKey());
            String from = e.getValue();
            if (target == null || target.length() == 0 || from.length() == 0) continue;
            if (from.equals(target)) continue;
            // A legacy key must resolve unambiguously to a single card.
            if (used.contains(from)) { map.remove(from); continue; }
            map.put(from, target);
            used.add(from);
        }
        return map;
    }

    /** Returns a human-readable summary of what was imported. */
    public static String importPackage(Context c, JSONObject root) {
        if (root == null) return "迁移包格式不对";
        int convs = 0, msgs = 0;
        try {
            // Build persona cards first so a later failure cannot leave a wiped
            // phone with zero cards, and so buildWhoMap sees the new who keys.
            syncPersonasFromConversations(c, root);
            JSONArray list = root.optJSONArray("conversations");
            if (list != null) {
                JSONArray existing = Store.conversations(c);
                Map<String, String> byTitle = new HashMap<String, String>();
                for (int i = 0; i < existing.length(); i++) {
                    JSONObject o = existing.optJSONObject(i);
                    if (o != null) byTitle.put(o.optString("title", ""),
                            o.optString("id", ""));
                }
                for (int i = 0; i < list.length(); i++) {
                    JSONObject co = list.optJSONObject(i);
                    if (co == null) continue;
                    String title = co.optString("title", "角色");
                    String kind = co.optString("kind", "role");
                    String id = byTitle.get(title);
                    if (id == null || id.length() == 0) {
                        id = Store.createConversation(c, title);
                        byTitle.put(title, id);
                    }
                    String bav = co.optString("bot_avatar", "");
                    if (bav.length() == 0) {
                        File fav = new File(c.getFilesDir(), "avatar_" + id + ".jpg");
                        if (fav.isFile()) bav = fav.getAbsolutePath();
                    }
                    if (bav.length() > 0)
                        Store.putConversation(c, id, "bot_avatar", bav);
                    String bnm = co.optString("bot_name", "");
                    if (bnm.length() > 0)
                        Store.putConversation(c, id, "bot_name", bnm);
                    convs++;
                    JSONArray rows = co.optJSONArray("messages");
                    if (rows == null) continue;
                    // Merge existing local rows with the package, dedupe by
                    // text+timestamp, then keep the newest 300 (Store's cap)
                    // and write once — avoids thousands of prefs writes.
                    java.util.Set<String> seen = new java.util.HashSet<String>();
                    java.util.List<JSONObject> merged =
                            new java.util.ArrayList<JSONObject>();
                    JSONArray cur = Store.messages(c, id);
                    for (int k = 0; k < cur.length(); k++) {
                        JSONObject e = cur.optJSONObject(k);
                        if (e == null) continue;
                        seen.add(e.optString("t", "") + "@" + e.optLong("s", 0));
                        merged.add(e);
                    }
                    for (int j = 0; j < rows.length(); j++) {
                        JSONObject m = rows.optJSONObject(j);
                        if (m == null) continue;
                        String text = m.optString("t", "");
                        if (text.length() == 0) continue;
                        long ts = m.optLong("s", 0);
                        String sig = text + "@" + ts;
                        if (seen.contains(sig)) continue;
                        seen.add(sig);
                        JSONObject e = new JSONObject();
                        e.put("m", m.optInt("m", 0) == 1 ? 1 : 0);
                        e.put("t", text);
                        e.put("h", "");
                        e.put("i", "");
                        e.put("s", ts);
                        merged.add(e);
                        msgs++;
                    }
                    java.util.Collections.sort(merged,
                            new java.util.Comparator<JSONObject>() {
                        @Override public int compare(JSONObject a, JSONObject b) {
                            return Long.compare(a.optLong("s", 0), b.optLong("s", 0));
                        }
                    });
                    JSONArray out = new JSONArray();
                    int from = Math.max(0, merged.size() - 300);
                    for (int k = from; k < merged.size(); k++) out.put(merged.get(k));
                    Store.p(c).edit().putString("msg_v3_" + id, out.toString()).apply();
                }
            }
            JSONArray gs = root.optJSONArray("groups");
            if (gs != null) {
                for (int i = 0; i < gs.length(); i++) {
                    JSONObject g = gs.optJSONObject(i);
                    if (g != null) Store.putGroup(c, g);
                }
            }
            JSONObject gm = root.optJSONObject("group_messages");
            if (gm != null && gm.names() != null) {
                JSONArray keys = gm.names();
                for (int i = 0; i < keys.length(); i++) {
                    String gid = keys.optString(i);
                    JSONArray rows = gm.optJSONArray(gid);
                    if (rows != null) {
                        Store.saveGroupMessages(c, gid, rows);
                        Store.refreshGroupLast(c, gid);
                    }
                }
            }
            Map<String, String> whoMap = buildWhoMap(c, root);
            int stars = LocalMemoryGraph.importAll(c, root.optJSONArray("starmap"), whoMap);
            int extra = 0;
            if (root.opt("local_brain") instanceof JSONObject)
                extra = LocalData.importAll(c, root.optJSONObject("local_brain"), whoMap);
            PersonaCard.syncAll(c);
            LocalMemoryGraph.ensureExtracted(c);
            LocalLog.record(c, "IMPORT", "convs=" + convs + " msgs=" + msgs
                    + " rows=" + extra + " stars=" + stars + " whoMap=" + whoMap);
            return "导入完成：" + convs + " 个会话、" + msgs + " 条消息、"
                    + extra + " 条日记/说说/心情/记忆、" + stars + " 颗星图记忆";
        } catch (Exception e) {
            LocalLog.error(c, "IMPORT", e);
            return "导入出错：" + e.getClass().getSimpleName() + " " + e.getMessage();
        }
    }

    public static JSONObject readFile(String path) {
        try {
            FileInputStream fi = new FileInputStream(new File(path));
            InputStreamReader rd = new InputStreamReader(fi, StandardCharsets.UTF_8);
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[8192];
            int n;
            while ((n = rd.read(buf)) > 0) sb.append(buf, 0, n);
            rd.close();
            return new JSONObject(sb.toString());
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean writeFile(String path, JSONObject o) {
        try {
            FileOutputStream fo = new FileOutputStream(new File(path));
            OutputStreamWriter wr = new OutputStreamWriter(fo, StandardCharsets.UTF_8);
            wr.write(o.toString());
            wr.close();
            return true;
        } catch (Exception e) {
            if (WeaveStarsApp.appCtx != null)
                LocalLog.record(WeaveStarsApp.appCtx, "ERR/FILE", path + " " + e);
            return false;
        }
    }

    /** Read the cloud migration package, preferring MediaStore on modern Android. */
    public static JSONObject readImport(Context c) {
        String text = LocalFiles.readDownload(c, "weavestars_import");
        if (text == null || text.length() < 2) return null;
        try { return new JSONObject(text); }
        catch (Exception e) {
            LocalLog.error(c, "IMPORT", e);
            return null;
        }
    }
}
