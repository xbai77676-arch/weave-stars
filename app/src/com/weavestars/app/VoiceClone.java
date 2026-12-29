package com.weavestars.app;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Base64;
import java.util.Locale;

/**
 * Local storage for MiMo voice-clone reference samples (mp3 / wav).
 *
 * A global sample lives in filesDir/tts_clone/global.* and each persona can
 * bind its own filesDir/tts_clone/<who>.*. Path references are kept in
 * local_voice_sample (global) and persona.voice_sample (per role) so backups
 * restore cleanly on another phone.
 */
public final class VoiceClone {
    public static final String DIR = "tts_clone";
    public static final String GLOBAL_KEY = "local_voice_sample";
    /** MiMo caps the base64 data URL at 10 MB; stay safely below it. */
    private static final long MAX_BYTES = 7L * 1024 * 1024;
    private static final long MAX_BASE64 = 10L * 1024 * 1024;

    /** Who the next picked sample belongs to: null/""/global = global sample. */
    private static String pendingWho = null;

    private VoiceClone() {}

    public static void pick(android.app.Activity a, String who) {
        pendingWho = who == null ? "" : who;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("audio/wav");
        i.putExtra(Intent.EXTRA_MIME_TYPES,
                new String[] { "audio/wav", "audio/x-wav", "audio/wave" });
        try {
            i.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                    Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS).toURI());
        } catch (Exception ignored) {}
        a.startActivityForResult(i, MainActivity.REQ_VOICE_CLONE);
    }

    public static String consumePendingWho() {
        String w = pendingWho;
        pendingWho = null;
        return w;
    }

    public static File dir(Context c) {
        return new File(c.getFilesDir(), DIR);
    }

    public static String safe(String who) {
        if (who == null) return "";
        return who == null ? "" : who.replaceAll("[^a-zA-Z0-9]", "");
    }

    /** Display label for the active sample of this role (or global when empty). */
    public static String sampleLabel(Context c, String who) {
        File f = sampleFile(c, who);
        return f == null ? "" : f.getName() + "（" + (f.length() / 1024) + " KB）";
    }

    /** Resolve the sample used for a role: role sample first, then global. */
    public static File sampleFile(Context c, String who) {
        if (who != null && who.length() > 0) {
            try {
                JSONArray cards = PersonaCard.all(c);
                for (int i = 0; i < cards.length(); i++) {
                    JSONObject o = cards.optJSONObject(i);
                    if (o != null && who.equals(o.optString("who", ""))) {
                        File f = byRel(c, o.optString("voice_sample", ""));
                        if (f != null) return f;
                        break;
                    }
                }
            } catch (Exception ignored) {}
            File f = byName(c, safe(who) + ".mp3");
            if (f != null) return f;
            f = byName(c, safe(who) + ".wav");
            if (f != null) return f;
        }
        File g = byRel(c, Store.p(c).getString(GLOBAL_KEY, ""));
        if (g != null) return g;
        g = byName(c, "global.mp3");
        if (g != null) return g;
        return byName(c, "global.wav");
    }

    private static File byRel(Context c, String rel) {
        if (rel == null || rel.trim().length() == 0 || rel.contains("..")) return null;
        String r = rel.trim();
        File f = r.startsWith("/") ? new File(r) : new File(c.getFilesDir(), r);
        return (f.isFile() && f.length() > 0) ? f : null;
    }

    private static File byName(Context c, String name) {
        File f = new File(dir(c), name);
        return (f.isFile() && f.length() > 0) ? f : null;
    }

    /** Validate and store a picked mp3/wav as the role or global clone sample. */
    public static String saveFromUri(Context c, Uri uri, String who) throws Exception {
        String name = "";
        try {
            Cursor cur = c.getContentResolver().query(uri, null, null, null, null);
            if (cur != null) {
                int idx = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && cur.moveToFirst()) name = cur.getString(idx);
                cur.close();
            }
        } catch (Exception ignored) {}
        if (name == null) name = "";
        String lower = name.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".wav"))
            throw new IllegalStateException("MiMo 音色克隆只支持 wav 文件，请上传 wav 音频样本");
        InputStream in = c.getContentResolver().openInputStream(uri);
        if (in == null) throw new IllegalStateException("读不到这个音频文件");
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        long total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > MAX_BYTES) {
                in.close();
                throw new IllegalStateException("音频样本请控制在 7MB 以内");
            }
            bos.write(buf, 0, n);
        }
        in.close();
        byte[] bytes = bos.toByteArray();
        if (bytes.length == 0) throw new IllegalStateException("音频文件是空的");
        if (bytes.length < 12 || bytes[0] != 'R' || bytes[1] != 'I'
                || bytes[2] != 'F' || bytes[3] != 'F'
                || bytes[8] != 'W' || bytes[9] != 'A'
                || bytes[10] != 'V' || bytes[11] != 'E')
            throw new IllegalStateException("文件不是真正的 wav 音频，请重新选择 wav 文件");
        String ext = ".wav";
        String base = (who == null || who.length() == 0) ? "global" : safe(who);
        if (base.length() == 0) base = "global";
        File d = dir(c);
        d.mkdirs();
        File out = new File(d, base + ext);
        File old = new File(d, base + (ext.equals(".wav") ? ".mp3" : ".wav"));
        if (old.isFile()) old.delete();
        FileOutputStream fo = new FileOutputStream(out);
        fo.write(bytes);
        fo.close();
        String rel = DIR + "/" + out.getName();
        if (who == null || who.length() == 0) {
            Store.p(c).edit().putString(GLOBAL_KEY, rel).apply();
        } else {
            JSONArray cards = PersonaCard.all(c);
            for (int i = 0; i < cards.length(); i++) {
                JSONObject o = cards.optJSONObject(i);
                if (o != null && who.equals(o.optString("who", ""))) {
                    o.put("voice_sample", rel);
                    PersonaCard.save(c, o);
                    break;
                }
            }
        }
        PersonaCard.clearTtsCache(c);
        return out.getName() + "（" + (bytes.length / 1024) + " KB）";
    }

    /** Remove the role's dedicated sample (falling back to global) or the global one. */
    public static void clear(Context c, String who) {
        try {
            if (who == null || who.length() == 0) {
                Store.p(c).edit().remove(GLOBAL_KEY).apply();
                deletePair(c, "global");
            } else {
                JSONArray cards = PersonaCard.all(c);
                for (int i = 0; i < cards.length(); i++) {
                    JSONObject o = cards.optJSONObject(i);
                    if (o != null && who.equals(o.optString("who", ""))) {
                        o.remove("voice_sample");
                        PersonaCard.save(c, o);
                        break;
                    }
                }
                deletePair(c, safe(who));
            }
            PersonaCard.clearTtsCache(c);
        } catch (Exception ignored) {}
    }

    private static void deletePair(Context c, String base) {
        File a = new File(dir(c), base + ".mp3");
        File b = new File(dir(c), base + ".wav");
        if (a.isFile()) a.delete();
        if (b.isFile()) b.delete();
    }

    /** MiMo expects a data URL in audio.voice for voiceclone. */
    public static String dataUrl(File f) throws Exception {
        if (!f.getName().toLowerCase(Locale.ROOT).endsWith(".wav"))
            throw new IllegalStateException("音色克隆样本只支持 wav，请重新上传 wav 文件");
        FileInputStream fi = new FileInputStream(f);
        byte[] bytes = new byte[(int) f.length()];
        int off = 0;
        while (off < bytes.length) {
            int r = fi.read(bytes, off, bytes.length - off);
            if (r < 0) break;
            off += r;
        }
        fi.close();
        String b64 = Base64.getEncoder().encodeToString(
                java.util.Arrays.copyOf(bytes, off));
        if (b64.length() > MAX_BASE64)
            throw new IllegalStateException("音频样本超过 10MB 限制");
        return "data:audio/wav;base64," + b64;
    }
}
