package earth.plugin.android;

import earth.plugin.portal.BuildConfig;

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
import org.json.JSONObject;

/** One atomic encrypted account snapshot, including any unacknowledged admission. */
final class SessionStore {
    private static final String ALIAS = BuildConfig.RANK1 ? "plugin-rank1-session-v1" : "plugin-session-v1";
    private final SharedPreferences prefs;
    SessionStore(Context context) { this(context, ALIAS); }
    SessionStore(Context context, String partition) { prefs = context.getSharedPreferences(BuildConfig.RANK1 ? "rank1-"+partition : partition, Context.MODE_PRIVATE); }

    private static synchronized SecretKey key() throws Exception {
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        if (keys.containsAlias(ALIAS)) return (SecretKey) keys.getKey(ALIAS, null);
        KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
            KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build());
        return generator.generateKey();
    }

    JSONObject read() throws Exception {
        String saved = prefs.getString("state", "");
        if (saved.isEmpty()) return new JSONObject();
        String[] fields = saved.split("[.]");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(fields[0], 0)));
        return new JSONObject(new String(cipher.doFinal(Base64.decode(fields[1], 0)), StandardCharsets.UTF_8));
    }

    void write(JSONObject account) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        String value = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + "." +
            Base64.encodeToString(cipher.doFinal(account.toString().getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        if (!prefs.edit().putString("state", value).commit()) throw new java.io.IOException("Could not save this session.");
    }
    void clear() { if (!prefs.edit().clear().commit()) throw new IllegalStateException("Could not clear session."); }
}
