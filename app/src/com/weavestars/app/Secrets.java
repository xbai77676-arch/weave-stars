package com.weavestars.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * API keys and bot secrets at rest (F-02).
 *
 * Values are encrypted with an AES-GCM key that never leaves the Android
 * Keystore (available since API 23; minSdk is 24) and stored back into the
 * same SharedPreferences keys as "enc:v1:" + Base64(iv || ciphertext).
 * Anything without the prefix is a legacy plaintext value from before this
 * change: reading it returns it as-is and rewrites it encrypted, so users
 * keep their existing keys. A value that fails to decrypt (keystore reset,
 * restored onto another phone, corruption) is treated as absent instead of
 * crashing the app.
 */
public final class Secrets {

    private static final String PREFIX = "enc:v1:";
    private static final String ALIAS = "weavestars_secrets_v1";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private Secrets() {}

    public static boolean isEncrypted(String v) {
        return v != null && v.startsWith(PREFIX);
    }

    /** Encrypt for storage. Empty stays empty; already-encrypted is kept. */
    public static String encrypt(String plain) {
        if (plain == null || plain.length() == 0) return "";
        if (isEncrypted(plain)) return plain;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = cipher.getIV();
            byte[] body = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + body.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(body, 0, out, iv.length, body.length);
            return PREFIX + Base64.encodeToString(out, Base64.NO_WRAP);
        } catch (Exception e) {
            // Keystore unavailable on this device: keep the value usable
            // rather than silently dropping the user's key. The next read
            // retries migration, so this self-heals if the keystore recovers.
            return plain;
        }
    }

    /**
     * Decrypt a stored value. Legacy plaintext is returned unchanged;
     * undecryptable ciphertext returns null so callers can drop it.
     */
    public static String decrypt(String stored) {
        if (stored == null || stored.length() == 0) return "";
        if (!isEncrypted(stored)) return stored;
        try {
            byte[] raw = Base64.decode(stored.substring(PREFIX.length()),
                    Base64.NO_WRAP);
            if (raw.length <= IV_BYTES) return null;
            byte[] iv = new byte[IV_BYTES];
            System.arraycopy(raw, 0, iv, 0, IV_BYTES);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(),
                    new GCMParameterSpec(TAG_BITS, iv));
            byte[] body = cipher.doFinal(raw, IV_BYTES, raw.length - IV_BYTES);
            return new String(body, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    /** Read a secret preference, migrating legacy plaintext on the way. */
    public static String get(Context c, String prefKey) {
        SharedPreferences p = Store.p(c);
        String stored = p.getString(prefKey, "");
        if (stored.length() == 0) return "";
        if (!isEncrypted(stored)) {
            String enc = encrypt(stored);
            if (isEncrypted(enc)) p.edit().putString(prefKey, enc).apply();
            return stored;
        }
        String plain = decrypt(stored);
        if (plain == null) {
            // Bad ciphertext (e.g. backup restored on a new phone where the
            // keystore key does not exist): drop it, user re-enters the key.
            p.edit().remove(prefKey).apply();
            return "";
        }
        return plain;
    }

    /** Write a secret preference encrypted. */
    public static void put(Context c, String prefKey, String plain) {
        Store.p(c).edit().putString(prefKey, encrypt(plain)).apply();
    }

    // Synchronized so two threads racing the first encryption cannot each
    // generate a key and overwrite the other's alias.
    private static synchronized SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) {
            return (SecretKey) ks.getKey(ALIAS, null);
        }
        KeyGenerator gen = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return gen.generateKey();
    }
}
