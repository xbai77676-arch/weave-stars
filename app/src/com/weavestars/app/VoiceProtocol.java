package com.weavestars.app;

import android.content.Context;
import java.util.Locale;

/**
 * Voice protocol auto-detection and explicit override.
 *
 * The user only has to paste a voice endpoint (and optionally a key); the
 * protocol is inferred from the host. An explicit choice in the settings page
 * overrides detection for custom relays or unusual domains.
 */
public final class VoiceProtocol {
    private VoiceProtocol() {}

    public static final String AUTO = "auto";
    public static final String OPENAI = "openai";
    public static final String MIMO = "mimo";
    public static final String BREEZE = "breeze";
    public static final String VOLC2 = "volc2";
    public static final String VOLC3 = "volc3";

    public static final String[] OPTIONS = {
            "自动识别（按接口地址）", "OpenAI 兼容 /audio/*",
            "小米 MiMo", "Breeze 微风蓝", "火山豆包 2.0", "火山豆包 3.0"
    };
    public static final String[] VALUES = {
            AUTO, OPENAI, MIMO, BREEZE, VOLC2, VOLC3
    };

    public static String selected(Context c) {
        String s = Store.p(c).getString("local_voice_protocol", AUTO).trim().toLowerCase(Locale.ROOT);
        return indexOf(s) >= 0 ? s : AUTO;
    }

    /** Effective protocol: explicit choice wins, otherwise detect from base/key. */
    public static String resolve(Context c) {
        String s = selected(c);
        if (!AUTO.equals(s) && s.length() > 0) return s;
        return detect(LocalVoice.voiceBase(c), LocalVoice.voiceKey(c));
    }

    public static String detect(String base, String key) {
        String b = base == null ? "" : base.toLowerCase(Locale.ROOT);
        String k = key == null ? "" : key.trim().toLowerCase(Locale.ROOT);
        if (b.contains("xiaomimimo.com")) return MIMO;
        if (b.contains("breezeblue.cn") || b.contains("breeze.blue")
                || b.contains("breezeblue.ai") || k.startsWith("brz_")) return BREEZE;
        if (b.contains("openspeech.bytedance.com") || b.contains("volces.com")
                || b.contains("volcengine.com")) {
            return (b.contains("voice.cn-") || b.contains("/plan/")) ? VOLC3 : VOLC2;
        }
        return OPENAI;
    }

    public static String label(String p) {
        if (BREEZE.equals(p)) return "Breeze 微风蓝";
        if (VOLC2.equals(p)) return "火山豆包 2.0";
        if (VOLC3.equals(p)) return "火山豆包 3.0";
        if (MIMO.equals(p)) return "小米 MiMo";
        if (OPENAI.equals(p)) return "OpenAI 兼容";
        return "自动识别";
    }

    public static int indexOf(String value) {
        for (int i = 0; i < VALUES.length; i++)
            if (VALUES[i].equals(value)) return i;
        return 0;
    }

    public static boolean isVolc(String p) {
        return VOLC2.equals(p) || VOLC3.equals(p);
    }

    /** Breeze has two independent sites; pick the API host from the pasted base. */
    public static String breezeHost(Context c) {
        return breezeHostFor(LocalVoice.voiceBase(c));
    }

    /** Same site choice for an unsaved base typed into the settings field. */
    public static String breezeHostFor(String base) {
        String b = base == null ? "" : base.toLowerCase(Locale.ROOT);
        if (b.contains("breeze.blue") || b.contains("breezeblue.ai"))
            return "https://api.breeze.blue";
        return "https://api.breezeblue.cn";
    }
}
