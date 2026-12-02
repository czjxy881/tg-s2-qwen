package local.tgs2.qwenvoice;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.spec.MGF1ParameterSpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;

public final class SetupProvider extends ContentProvider {
    private static final String USB_ALIAS = "qwen-usb-provisioning";
    private static final int WRAPPED_KEY_BYTES = 256;
    private static final int NONCE_BYTES = 12;

    @Override public boolean onCreate() { return true; }

    private static void requireAuthorizedShell() {
        int uid = Binder.getCallingUid();
        if (uid != 2000 && uid != 0) {
            throw new SecurityException("This operation requires the authorized Android shell");
        }
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        requireAuthorizedShell();
        if (!"/conversation-log".equals(uri.getPath()) || !"r".equals(mode)) {
            throw new FileNotFoundException("Only read access to the conversation log is supported");
        }
        File log = ConversationLog.file(getContext());
        try {
            log.createNewFile();
        } catch (IOException failure) {
            throw new FileNotFoundException("Could not create the conversation log");
        }
        return ParcelFileDescriptor.open(log, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public synchronized Bundle call(String method, String value, Bundle extras) {
        requireAuthorizedShell();
        Bundle result = new Bundle();
        try {
            if ("prepare".equals(method)) {
                prepare(result);
            } else if ("configure".equals(method)) {
                configure(value);
                getContext().startForegroundService(new android.content.Intent(getContext(), WakeService.class));
                result.putBoolean("configured", true);
            } else if ("status".equals(method)) {
                result.putBoolean("qq_picker_connected", QQTrackPicker.isConnected());
                result.putBoolean("weather_location_configured", LocalWeather.configured(getContext()));
                result.putBoolean("configured", VoiceCredentials.read(getContext()) != null);
                result.putLong("conversation_log_bytes", ConversationLog.file(getContext()).length());
                String logError = ConversationLog.lastWriteError();
                if (logError != null) result.putString("conversation_log_error", logError);
            } else if ("set-weather-location".equals(method)) {
                LocalWeather.configure(getContext(), value);
                result.putBoolean("weather_location_configured", true);
            } else {
                throw new IllegalArgumentException("Unsupported configuration action");
            }
        } catch (Exception failure) {
            result.putBoolean("configured", false);
            result.putString("error", failure.getClass().getSimpleName());
        }
        return result;
    }

    private void prepare(Bundle result) throws Exception {
        KeyStore store = keyStore();
        if (store.containsAlias(USB_ALIAS)) {
            store.deleteEntry(USB_ALIAS);
        }
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA", "AndroidKeyStore");
        generator.initialize(new KeyGenParameterSpec.Builder(USB_ALIAS, KeyProperties.PURPOSE_DECRYPT)
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
            .setKeySize(2048)
            .build());
        KeyPair pair = generator.generateKeyPair();
        result.putString("public_key", Base64.encodeToString(pair.getPublic().getEncoded(), Base64.NO_WRAP));
    }

    private void configure(String value) throws Exception {
        if (value == null || !value.startsWith("v1.") || value.length() > 1600) {
            throw new IllegalArgumentException("Invalid provisioning envelope");
        }
        byte[] envelope = Base64.decode(value.substring(3), Base64.URL_SAFE | Base64.NO_WRAP);
        int offset = WRAPPED_KEY_BYTES + NONCE_BYTES;
        if (envelope.length < offset + 16) {
            throw new IllegalArgumentException("Truncated provisioning envelope");
        }
        KeyStore store = keyStore();
        PrivateKey privateKey = (PrivateKey) store.getKey(USB_ALIAS, null);
        Cipher rsa = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        rsa.init(Cipher.DECRYPT_MODE, privateKey, new OAEPParameterSpec(
            "SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT));
        byte[] key = rsa.doFinal(envelope, 0, WRAPPED_KEY_BYTES);
        try {
            Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
            aes.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, envelope, WRAPPED_KEY_BYTES, NONCE_BYTES));
            byte[] payload = aes.doFinal(envelope, offset, envelope.length - offset);
            try {
                VoiceCredentials.save(getContext(), payload);
                store.deleteEntry(USB_ALIAS);
            } finally {
                Arrays.fill(payload, (byte) 0);
            }
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    private KeyStore keyStore() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return store;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        throw new UnsupportedOperationException();
    }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
