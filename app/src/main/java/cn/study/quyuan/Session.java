package cn.study.quyuan;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.UUID;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class Session {
    private static final String ALIAS = "quyuan.session.v1";
    private static final String STORE = "quyuan_session";

    private static SecretKey key(boolean create) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return (SecretKey) ks.getKey(ALIAS, null);
        if (!create) throw new Exception();
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(STORE, 0);
    }

    static boolean stored(Context c) { return prefs(c).contains("session"); }
    static boolean expired(Context c) { return prefs(c).getBoolean("expired", false); }
    static boolean has(Context c) { return stored(c) && !expired(c); }
    static boolean remember(Context c) { return prefs(c).getBoolean("remember", false); }

    // A failed or interrupted login can leave cookies for a different account.
    // Allow re-use only after a completed sign-in, including across process death.
    static synchronized boolean takeRememberedLogin(Context c) {
        return remember(c) && prefs(c).edit().remove("remember").commit() && stored(c);
    }

    // Legacy logins and their existing plans share the empty revision until the next sign-in.
    // This random local ID is independent of the account and never sent to the school.
    static String revision(Context c) { return prefs(c).getString("revision", ""); }
    static synchronized void expire(Context c, String expected) {
        if (has(c) && revision(c).equals(expected))
            prefs(c).edit().putBoolean("expired", true).commit();
    }

    private static long nextCheck;
    static synchronized boolean shouldCheck(Context c) {
        long now = SystemClock.elapsedRealtime();
        if (!has(c) || now < nextCheck) return false;
        nextCheck = now + 300_000L;
        return true;
    }

    static synchronized void save(Context c, String token, boolean remember) throws Exception {
        if (token == null || "undefined".equalsIgnoreCase(token)
                || !token.matches("[a-zA-Z0-9._~-]{8,8192}")) throw new Exception();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        byte[] bytes = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
        SharedPreferences store = prefs(c);
        SharedPreferences.Editor rollback = store.edit()
                .putString("session", store.getString("session", null))
                .putString("iv", store.getString("iv", null))
                .putString("revision", revision(c))
                .putBoolean("expired", expired(c)).putBoolean("remember", remember(c));
        if (!store.edit()
                .putString("revision", UUID.randomUUID().toString())
                .putBoolean("remember", remember).remove("expired")
                .putString("session", Base64.encodeToString(bytes, Base64.NO_WRAP))
                .putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP)).commit()) {
            rollback.commit();
            throw new Exception();
        }
        // The login page can be cancelled. Only a completed sign-in replaces the account.
        Plans.clear(c);
        nextCheck = SystemClock.elapsedRealtime() + 300_000L;
    }

    static synchronized String get(Context c) throws Exception {
        if (!has(c)) throw new Library.Expired();
        SharedPreferences store = prefs(c);
        byte[] iv, data;
        try {
            iv = Base64.decode(store.getString("iv", ""), Base64.NO_WRAP);
            data = Base64.decode(store.getString("session", ""), Base64.NO_WRAP);
        } catch (IllegalArgumentException | ClassCastException corrupt) {
            throw new Library.Expired();
        }
        if (iv.length == 0 || data.length < 16) throw new Library.Expired();
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(data), StandardCharsets.UTF_8);
        } catch (KeyPermanentlyInvalidatedException | AEADBadTagException corrupt) {
            throw new Library.Expired();
        } catch (Exception unavailable) {
            throw new Exception("暂时无法读取本机登录信息，请解锁手机后重试。仍无法读取时，可在账号管理中重新登录。");
        }
    }

    static synchronized void clear(Context c) {
        Plans.clear(c);
        // Also invalidate pending callbacks from legacy sessions with no revision.
        prefs(c).edit().clear().putString("revision", UUID.randomUUID().toString()).apply();
        nextCheck = 0;
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            ks.deleteEntry(ALIAS);
        } catch (Exception ignored) {}
    }
}
