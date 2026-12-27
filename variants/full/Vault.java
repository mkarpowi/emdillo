package io.github.mkarpowi.mdink;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** One text in a private file, encrypted with a key that Android keeps and never hands out: a copy of the file is of no use on another device. */
final class Vault implements Claude.Safe {
    private static final String STORE = "AndroidKeyStore", NAME = "emdillo.claude", HOW = "AES/GCM/NoPadding";
    private final File file;

    Vault(File file) { this.file = file; }

    @Override public boolean has() { return file.length() > 0; }

    @Override public String read() throws IOException {
        byte[] b;
        try (InputStream i = new FileInputStream(file)) { b = i.readNBytes(20000); }
        if (b.length < 2 || b.length <= 1 + b[0] || b[0] < 12) throw new IOException("The key cannot be read");
        try {
            KeyStore s = KeyStore.getInstance(STORE);
            s.load(null);
            SecretKey k = (SecretKey) s.getKey(NAME, null);
            if (k == null) throw new IOException("The key cannot be read");
            Cipher c = Cipher.getInstance(HOW);
            c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, b, 1, b[0]));
            return new String(c.doFinal(b, 1 + b[0], b.length - 1 - b[0]), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | RuntimeException e) { throw new IOException("The key cannot be read"); }
    }

    @Override public void write(String text) throws IOException {
        File f = new File(file.getPath() + ".new");
        try {
            KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);  // a new one each time; it replaces the last
            g.init(new KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
            Cipher c = Cipher.getInstance(HOW);
            c.init(Cipher.ENCRYPT_MODE, g.generateKey());
            byte[] iv = c.getIV(), b = c.doFinal(text.getBytes(StandardCharsets.UTF_8));
            file.getParentFile().mkdirs();
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(iv.length); o.write(iv); o.write(b); o.getFD().sync(); }
            if (!f.renameTo(file)) throw new IOException("This device could not keep the key");
        } catch (GeneralSecurityException | RuntimeException | IOException e) { clear(); throw new IOException("This device could not keep the key"); }
        finally { f.delete(); }
    }

    @Override public void clear() {
        file.delete();
        try { KeyStore s = KeyStore.getInstance(STORE); s.load(null); s.deleteEntry(NAME); } catch (GeneralSecurityException | IOException | RuntimeException e) { /* without the file it opens nothing */ }
    }
}
