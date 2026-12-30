package com.offgridai.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Handles:
 *  - One-time strict case-sensitive activation code (verified inside native C++)
 *  - AES-256-CBC on-device encryption for chats and long-term memory notes
 *  - Optional 4-6 digit Daily PIN lock + Auto-Lock timeout (Immediate, 1m, 5m, 15m, Never)
 */
public class SecurityManager {

    private static final String PREFS = "tlamatini_sec_prefs";
    private static final String KEY_ACTIVATED = "activated_v2";
    private static final String KEY_STORAGE_KEY_B64 = "sk_b64";
    private static final String KEY_PIN_ENABLED = "pin_enabled";
    private static final String KEY_PIN_SALT = "pin_salt";
    private static final String KEY_PIN_HASH = "pin_hash";
    private static final String KEY_AUTOLOCK_MS = "autolock_ms";

    public static final long AUTOLOCK_IMMEDIATE = 0L;
    public static final long AUTOLOCK_1_MIN = 60_000L;
    public static final long AUTOLOCK_5_MIN = 300_000L;
    public static final long AUTOLOCK_15_MIN = 900_000L;
    public static final long AUTOLOCK_NEVER = -1L;

    private final SharedPreferences prefs;
    private final LlamaEngine engine;
    private byte[] cachedKey;
    private long lastBackgroundAt = 0L;
    private boolean sessionUnlocked = false;

    public SecurityManager(Context context, LlamaEngine engine) {
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.engine = engine;
        loadCachedKey();
    }

    private void loadCachedKey() {
        String b64 = prefs.getString(KEY_STORAGE_KEY_B64, null);
        if (b64 != null && b64.length() > 0) {
            try {
                byte[] k = Base64.decode(b64, Base64.NO_WRAP);
                if (k != null && k.length == 32) {
                    cachedKey = k;
                }
            } catch (Exception ignored) { }
        }
    }

    public boolean isActivated() {
        return prefs.getBoolean(KEY_ACTIVATED, false) && cachedKey != null;
    }

    /**
     * Verifies the one-time activation code strictly (case-sensitive) in native C++.
     */
    public boolean tryActivate(String candidate) {
        if (candidate == null || !LlamaEngine.isNativeLibraryAvailable()) {
            return false;
        }
        // Do NOT trim or change case — strict case-sensitive match
        if (!engine.nativeVerifyActivation(candidate)) {
            return false;
        }
        byte[] key = engine.nativeDeriveStorageKey(candidate);
        if (key == null || key.length != 32) {
            return false;
        }
        cachedKey = key;
        prefs.edit()
                .putBoolean(KEY_ACTIVATED, true)
                .putString(KEY_STORAGE_KEY_B64, Base64.encodeToString(key, Base64.NO_WRAP))
                .apply();
        sessionUnlocked = true;
        return true;
    }

    public boolean isPinEnabled() {
        return prefs.getBoolean(KEY_PIN_ENABLED, false)
                && prefs.getString(KEY_PIN_HASH, "").length() == 64;
    }

    public void setPin(String pin) {
        if (pin == null || pin.length() < 4 || !LlamaEngine.isNativeLibraryAvailable()) {
            return;
        }
        byte[] saltBytes = new byte[16];
        new SecureRandom().nextBytes(saltBytes);
        String saltHex = toHex(saltBytes);
        String hash = engine.nativeHashPin(pin, saltHex);
        prefs.edit()
                .putBoolean(KEY_PIN_ENABLED, true)
                .putString(KEY_PIN_SALT, saltHex)
                .putString(KEY_PIN_HASH, hash)
                .apply();
        sessionUnlocked = true;
    }

    public void disablePin() {
        prefs.edit()
                .putBoolean(KEY_PIN_ENABLED, false)
                .remove(KEY_PIN_SALT)
                .remove(KEY_PIN_HASH)
                .apply();
    }

    public boolean verifyPin(String candidate) {
        if (!isPinEnabled() || candidate == null || !LlamaEngine.isNativeLibraryAvailable()) {
            return false;
        }
        String salt = prefs.getString(KEY_PIN_SALT, "");
        String expected = prefs.getString(KEY_PIN_HASH, "");
        String actual = engine.nativeHashPin(candidate, salt);
        if (expected.length() == 64 && expected.equals(actual)) {
            sessionUnlocked = true;
            lastBackgroundAt = 0L;
            return true;
        }
        return false;
    }

    public long getAutoLockMs() {
        return prefs.getLong(KEY_AUTOLOCK_MS, AUTOLOCK_5_MIN);
    }

    public void setAutoLockMs(long ms) {
        prefs.edit().putLong(KEY_AUTOLOCK_MS, ms).apply();
    }

    public void lockNow() {
        sessionUnlocked = false;
    }

    public void onAppBackgrounded() {
        lastBackgroundAt = System.currentTimeMillis();
    }

    public boolean needsLockScreen() {
        if (!isActivated()) {
            return true;
        }
        if (!isPinEnabled()) {
            return false;
        }
        if (!sessionUnlocked) {
            return true;
        }
        long timeout = getAutoLockMs();
        if (timeout == AUTOLOCK_NEVER) {
            return false;
        }
        if (lastBackgroundAt > 0L) {
            long elapsed = System.currentTimeMillis() - lastBackgroundAt;
            if (elapsed >= timeout) {
                sessionUnlocked = false;
                return true;
            }
        }
        return false;
    }

    public String encrypt(String plaintext) {
        if (plaintext == null) return "";
        if (cachedKey == null) return plaintext;
        try {
            byte[] iv = new byte[16];
            new SecureRandom().nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(cachedKey, "AES"), new IvParameterSpec(iv));
            byte[] enc = cipher.doFinal(plaintext.getBytes("UTF-8"));
            byte[] combined = new byte[iv.length + enc.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(enc, 0, combined, iv.length, enc.length);
            return "ENC1:" + Base64.encodeToString(combined, Base64.NO_WRAP);
        } catch (Exception e) {
            return plaintext;
        }
    }

    public String decrypt(String ciphertext) {
        if (ciphertext == null) return "";
        if (!ciphertext.startsWith("ENC1:") || cachedKey == null) {
            return ciphertext;
        }
        try {
            byte[] combined = Base64.decode(ciphertext.substring(5), Base64.NO_WRAP);
            if (combined.length <= 16) return "";
            byte[] iv = new byte[16];
            byte[] enc = new byte[combined.length - 16];
            System.arraycopy(combined, 0, iv, 0, 16);
            System.arraycopy(combined, 16, enc, 0, enc.length);
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(cachedKey, "AES"), new IvParameterSpec(iv));
            byte[] dec = cipher.doFinal(enc);
            return new String(dec, "UTF-8");
        } catch (Exception e) {
            return "[Encrypted data]";
        }
    }

    private static String toHex(byte[] bytes) {
        char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }
}
