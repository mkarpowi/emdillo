package io.github.mkarpowi.mdink;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.crypto.AEADBadTagException;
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

    /** The key that the file is encrypted with; null if there is none. */
    private static SecretKey own() throws GeneralSecurityException, IOException {
        KeyStore s = KeyStore.getInstance(STORE);
        s.load(null);
        return (SecretKey) s.getKey(NAME, null);
    }

    @Override public String read() throws IOException {
        byte[] b;
        try (InputStream i = new FileInputStream(file)) { b = i.readNBytes(20000); }
        if (b.length < 2 || b.length <= 1 + b[0] || b[0] < 12) return "";
        try {
            SecretKey k = own();
            if (k == null) return "";
            Cipher c = Cipher.getInstance(HOW);
            c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, b, 1, b[0]));
            return new String(c.doFinal(b, 1 + b[0], b.length - 1 - b[0]), StandardCharsets.UTF_8);
        } catch (AEADBadTagException | KeyPermanentlyInvalidatedException e) { return ""; }  // damaged, or the key to it is gone: nothing will bring it back
        catch (GeneralSecurityException | RuntimeException e) { throw new IOException("The key cannot be read"); }
    }

    @Override public void write(String text) throws IOException {
        File f = new File(file.getPath() + ".new");
        boolean had = has();
        try {
            Cipher c = Cipher.getInstance(HOW);
            SecretKey k = had ? own() : null;  // a new one would replace it, and the old file could not be opened any more if this one is not written after all
            if (k != null) try { c.init(Cipher.ENCRYPT_MODE, k); } catch (KeyPermanentlyInvalidatedException e) { k = null; }
            if (k == null) c.init(Cipher.ENCRYPT_MODE, another());
            byte[] iv = c.getIV(), b = c.doFinal(text.getBytes(StandardCharsets.UTF_8));
            file.getParentFile().mkdirs();
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(iv.length); o.write(iv); o.write(b); o.getFD().sync(); }
            if (!f.renameTo(file)) throw new IOException("This device could not keep the key");
        } catch (GeneralSecurityException | RuntimeException | IOException e) { if (!had) clear(); throw new IOException("This device could not keep the key"); }
        finally { f.delete(); }
    }

    private static SecretKey another() throws GeneralSecurityException {
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        g.init(new KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return g.generateKey();
    }

    @Override public void clear() {
        file.delete();
        try { KeyStore s = KeyStore.getInstance(STORE); s.load(null); s.deleteEntry(NAME); } catch (GeneralSecurityException | IOException | RuntimeException e) { /* without the file it opens nothing */ }
    }
}
