package com.marketdesk.pos;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import java.io.File;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.nio.charset.StandardCharsets;

final class AutomaticBackup {
    private static final String KEY = "marketdesk.automatic.backup";
    private static final long DAY = 86_400_000L;
    private final SharedPreferences prefs;
    private final AtomicFile latest;

    AutomaticBackup(Context context) {
        prefs = context.getSharedPreferences("automatic_backup", Context.MODE_PRIVATE);
        latest = new AtomicFile(new File(context.getNoBackupFilesDir(), "marketdesk-auto.mdbak"));
    }

    boolean enabled() { return prefs.contains("password"); }

    void configure(Store store, String password) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        String encrypted = Secrets.encode(cipher.doFinal(password.getBytes(StandardCharsets.UTF_8)));
        write(store, password);
        if (!prefs.edit().putString("password", encrypted).putString("iv", Secrets.encode(cipher.getIV()))
                .putLong("last", Store.now()).commit()) throw new java.io.IOException("Could not save backup settings.");
    }

    void disable() {
        prefs.edit().remove("password").remove("iv").remove("last").apply();
    }

    void runIfDue(Store store) throws Exception {
        if (!enabled() || Store.now() - prefs.getLong("last", 0) < DAY) return;
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Secrets.decode(prefs.getString("iv", ""))));
        String password = new String(cipher.doFinal(Secrets.decode(prefs.getString("password", ""))), StandardCharsets.UTF_8);
        write(store, password);
        prefs.edit().putLong("last", Store.now()).apply();
    }

    void export(java.io.OutputStream output) throws Exception {
        try (var input = latest.openRead()) {
            byte[] buffer = new byte[32768];
            int bytes;
            while ((bytes = input.read(buffer)) != -1) output.write(buffer, 0, bytes);
        } catch (java.io.FileNotFoundException error) {
            throw new IllegalArgumentException("No automatic backup is available yet.");
        }
    }

    private void write(Store store, String password) throws Exception {
        var data = store.backup();
        var out = latest.startWrite();
        try {
            Interchange.backup(new java.io.FilterOutputStream(out) {
                @Override public void close() throws java.io.IOException { flush(); }
            }, data, password);
            latest.finishWrite(out);
        } catch (Exception error) {
            latest.failWrite(out);
            throw error;
        }
    }

    private static SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.getKey(KEY, null) instanceof SecretKey key) return key;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return generator.generateKey();
    }
}
