package local.tgs2.qwenvoice;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileNotFoundException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class VoiceCredentials {
    private static final String STORAGE_ALIAS = "qwen-credential-encryption";
    private static final int NONCE_BYTES = 12;

    final String apiKey;
    private VoiceCredentials(String apiKey) {
        this.apiKey = apiKey;
    }

    static VoiceCredentials read(Context context) throws Exception {
        byte[] stored;
        try {
            stored = file(context).readFully();
        } catch (FileNotFoundException missing) {
            return null;
        }
        if (stored.length <= NONCE_BYTES) {
            throw new IllegalArgumentException("Invalid credential storage");
        }
        byte[] nonce = Arrays.copyOf(stored, NONCE_BYTES);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, secretKey(false), new GCMParameterSpec(128, nonce));
        byte[] payload = cipher.doFinal(stored, NONCE_BYTES, stored.length - NONCE_BYTES);
        try {
            return parse(payload);
        } finally {
            Arrays.fill(payload, (byte) 0);
        }
    }

    static void save(Context context, byte[] payload) throws Exception {
        if (parse(payload) == null) {
            throw new IllegalArgumentException("Expected a Token Plan credential");
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, secretKey(true));
        byte[] nonce = cipher.getIV();
        if (nonce.length != NONCE_BYTES) {
            throw new IllegalStateException("Unexpected AES nonce size");
        }
        byte[] encrypted = cipher.doFinal(payload);
        AtomicFile storage = file(context);
        FileOutputStream stream = storage.startWrite();
        try {
            stream.write(ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array());
            storage.finishWrite(stream);
        } catch (Exception failure) {
            storage.failWrite(stream);
            throw failure;
        }
    }

    private static VoiceCredentials parse(byte[] payload) throws Exception {
        JSONObject config = new JSONObject(new String(payload, StandardCharsets.UTF_8));
        String key = config.getString("key");
        if (!key.matches("sk-[A-Za-z0-9._-]{12,250}")) {
            throw new IllegalArgumentException("Invalid credential format");
        }
        switch (config.getString("region")) {
            case "token-plan": return new VoiceCredentials(key);
            case "beijing":
            case "singapore": return null;
            default: throw new IllegalArgumentException("Unsupported credential source");
        }
    }

    private static AtomicFile file(Context context) {
        return new AtomicFile(new File(context.getFilesDir(), "bailian-credential"));
    }

    private static SecretKey secretKey(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey key = (SecretKey) store.getKey(STORAGE_ALIAS, null);
        if (key != null || !create) {
            return key;
        }
        KeyGenerator factory = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        factory.init(new KeyGenParameterSpec.Builder(STORAGE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(128)
            .build());
        return factory.generateKey();
    }
}
