package se.lecani.Receiptory;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** One explicitly selected destination. A saved key is bound to that provider and URL. */
final class AiConnection {
    enum Provider {
        OFFLINE("On device", "", ""),
        OPENAI("OpenAI", "https://api.openai.com/v1/responses", "gpt-6-luna"),
        CLAUDE("Claude", "https://api.anthropic.com/v1/messages", "claude-haiku-5-5"),
        CODEX("Codex on my computer", "", "gpt-6-luna"),
        CUSTOM("OpenAI-compatible API", "", "");

        final String label, url, model;
        Provider(String label, String url, String model) {
            this.label = label;
            this.url = url;
            this.model = model;
        }
        boolean customUrl() { return this == CODEX || this == CUSTOM; }
    }

    static final AiConnection OFFLINE = new AiConnection(Provider.OFFLINE, "", "", "");
    final Provider provider;
    final String url, model, key;

    private AiConnection(Provider provider, String url, String model, String key) {
        this.provider = provider;
        this.url = url;
        this.model = model;
        this.key = key;
    }

    static AiConnection configure(Provider provider, String address, String modelId, String secret,
                                  AiConnection previous) {
        if (provider == Provider.OFFLINE) return OFFLINE;
        String url = provider.customUrl() ? address.trim() : provider.url;
        try {
            URI uri = new URI(url);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || uri.getPort() > 65535 || uri.getPort() == 0) throw new URISyntaxException(url, "HTTPS required");
        } catch (URISyntaxException invalid) {
            throw new IllegalArgumentException("Enter an HTTPS endpoint without embedded credentials, a query, or a fragment.");
        }
        String model = provider == Provider.CUSTOM ? modelId.trim() : provider.model;
        if (model.isEmpty() || model.length() > 160 || !model.matches("[!-~]+")) {
            throw new IllegalArgumentException("Enter the model ID used by your API.");
        }
        String key = secret.trim();
        if (key.isEmpty() && previous.provider == provider && previous.url.equals(url)) key = previous.key;
        if (key.isEmpty() && provider != Provider.CUSTOM) {
            throw new IllegalArgumentException(provider == Provider.CODEX ? "Enter the companion pairing token." : "Enter your API key.");
        }
        if (key.length() > 4096 || (!key.isEmpty() && !key.matches("[!-~]+"))) {
            throw new IllegalArgumentException("Check the credential for spaces or line breaks.");
        }
        return new AiConnection(provider, url, model, key);
    }

    private static final String ALIAS = "receiptory.ai.connection.v1";
    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("receiptory_ai_connection", Context.MODE_PRIVATE);
    }

    // Only the encrypted payload and its IV are stored. Receipt ZIPs contain neither.
    void save(Context context) throws GeneralSecurityException, IOException, JSONException {
        SharedPreferences.Editor edit = prefs(context).edit().clear();
        if (provider != Provider.OFFLINE) {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, storageKey(true));
            byte[] data = new JSONObject().put("provider", provider.name()).put("url", url)
                    .put("model", model).put("key", key).toString().getBytes(StandardCharsets.UTF_8);
            edit.putString("data", Base64.encodeToString(cipher.doFinal(data), Base64.NO_WRAP));
            edit.putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP));
        }
        if (!edit.commit()) throw new IOException("Could not save the connection.");
    }

    static AiConnection load(Context context) throws GeneralSecurityException, IOException, JSONException {
        SharedPreferences stored = prefs(context);
        String data = stored.getString("data", null);
        if (data == null) return OFFLINE;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, storageKey(false), new GCMParameterSpec(128,
                    Base64.decode(stored.getString("iv", ""), Base64.NO_WRAP)));
            JSONObject json = new JSONObject(new String(cipher.doFinal(Base64.decode(data, Base64.NO_WRAP)), StandardCharsets.UTF_8));
            return configure(Provider.valueOf(json.getString("provider")), json.getString("url"),
                    json.getString("model"), json.getString("key"), OFFLINE);
        } catch (IllegalArgumentException corrupt) {
            throw new GeneralSecurityException("Reconnect your AI provider.", corrupt);
        }
    }

    private static SecretKey storageKey(boolean create) throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(ALIAS, null);
        if (existing != null) return existing;
        if (!create) throw new GeneralSecurityException("Connection key unavailable.");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
}
