package cn.study.quyuan;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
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

    static boolean has(Context context) {
        return context.getSharedPreferences(STORE, 0).contains("session");
    }

    static synchronized void save(Context c, String token) throws Exception {
        if (token == null || !token.matches("[a-zA-Z0-9._~-]{8,8192}")) throw new Exception();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        byte[] bytes = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
        if (!c.getSharedPreferences(STORE, 0).edit()
                .putString("session", Base64.encodeToString(bytes, Base64.NO_WRAP))
                .putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP)).commit()) throw new Exception();
    }

    static synchronized String get(Context c) throws Library.Expired {
        try {
            android.content.SharedPreferences prefs = c.getSharedPreferences(STORE,0);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128,
                    Base64.decode(prefs.getString("iv",""), Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(prefs.getString("session",""),
                    Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception unavailable) { throw new Library.Expired(); }
    }

    static synchronized void clear(Context c) {
        Plans.clear(c);
        c.getSharedPreferences(STORE,0).edit().clear().apply();
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            ks.deleteEntry(ALIAS);
        } catch (Exception ignored) {}
    }
}
