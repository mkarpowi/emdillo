package io.github.mkarpowi.mdink;

import android.security.keystore.KeyGenParameterSpec;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.security.spec.AlgorithmParameterSpec;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.SecretKeySpec;

/** The file with the user's Claude key: the real one, with a stand-in for the keystore that Android has. */
public class VaultTest {
    static int bad;
    static void ok(String what, boolean x, Object got) { if (!x) { bad++; System.out.println("FAIL " + what + "   got: " + got); } else System.out.println("ok   " + what); }

    static final Map<String, Key> KEYS = new HashMap<>(); static boolean busy; static int made;

    public static final class Store extends KeyStoreSpi {
        @Override public Key engineGetKey(String name, char[] pass) throws UnrecoverableKeyException { if (busy) throw new UnrecoverableKeyException("busy"); return KEYS.get(name); }
        @Override public void engineDeleteEntry(String name) { KEYS.remove(name); }
        @Override public void engineLoad(InputStream i, char[] pass) { }
        @Override public java.security.cert.Certificate[] engineGetCertificateChain(String a) { return null; }
        @Override public java.security.cert.Certificate engineGetCertificate(String a) { return null; }
        @Override public Date engineGetCreationDate(String a) { return null; }
        @Override public void engineSetKeyEntry(String a, Key k, char[] p, java.security.cert.Certificate[] c) { }
        @Override public void engineSetKeyEntry(String a, byte[] k, java.security.cert.Certificate[] c) { }
        @Override public void engineSetCertificateEntry(String a, java.security.cert.Certificate c) { }
        @Override public Enumeration<String> engineAliases() { return Collections.enumeration(KEYS.keySet()); }
        @Override public boolean engineContainsAlias(String a) { return KEYS.containsKey(a); }
        @Override public int engineSize() { return KEYS.size(); }
        @Override public boolean engineIsKeyEntry(String a) { return KEYS.containsKey(a); }
        @Override public boolean engineIsCertificateEntry(String a) { return false; }
        @Override public String engineGetCertificateAlias(java.security.cert.Certificate c) { return null; }
        @Override public void engineStore(OutputStream o, char[] p) { }
    }

    public static final class Maker extends KeyGeneratorSpi {
        private String name;
        @Override protected void engineInit(SecureRandom r) { }
        @Override protected void engineInit(int bits, SecureRandom r) { }
        @Override protected void engineInit(AlgorithmParameterSpec s, SecureRandom r) { name = ((KeyGenParameterSpec) s).name; }
        @Override protected SecretKey engineGenerateKey() { byte[] b = new byte[32]; new SecureRandom().nextBytes(b); SecretKey k = new SecretKeySpec(b, "AES"); KEYS.put(name, k); made++; return k; }
    }

    static String read(Vault v) { try { return v.read(); } catch (IOException e) { return "!" + e.getMessage(); } }
    static String write(Vault v, String s) { try { v.write(s); return ""; } catch (IOException e) { return e.getMessage(); } }

    public static void main(String[] a) throws Exception {
        Provider p = new Provider("AndroidKeyStore", "1", "") { }; p.put("KeyStore.AndroidKeyStore", Store.class.getName()); p.put("KeyGenerator.AES", Maker.class.getName()); Security.addProvider(p);
        Path w = Files.createTempDirectory("vault"), file = w.resolve("in/claude"); Vault v = new Vault(file.toFile());
        ok("nothing yet", !v.has(), ""); ok("written and read", write(v, "me\nsk-ant-one").isEmpty() && v.has() && read(v).equals("me\nsk-ant-one"), read(v));
        ok("not to be read in the file", !new String(Files.readAllBytes(file), "ISO-8859-1").contains("sk-ant"), ""); byte[] before = Files.readAllBytes(file); write(v, "me\nsk-ant-one"); ok("nor is it the same twice", !Arrays.equals(before, Files.readAllBytes(file)), "");
        ok("another one takes its place", write(v, "me\nsk-ant-two").isEmpty() && read(v).equals("me\nsk-ant-two"), read(v));

        Files.createDirectory(w.resolve("in/claude.new")); Files.write(w.resolve("in/claude.new/x"), new byte[1]);  // the new file cannot be written
        ok("no room for a new one: said, and the old one is still there", write(v, "me\nsk-ant-three").contains("could not keep") && v.has() && read(v).equals("me\nsk-ant-two"), read(v));
        Vault none = new Vault(w.resolve("in/none").toFile()); Files.createDirectory(w.resolve("in/none.new")); Files.write(w.resolve("in/none.new/x"), new byte[1]); Files.delete(w.resolve("in/claude.new/x")); Files.delete(w.resolve("in/claude.new"));

        busy = true; ok("the keystore does not answer: that is not the same as no key", read(v).startsWith("!") && v.has(), read(v)); ok("nor is it a reason to put another in its place", write(v, "x\ny").contains("could not keep") && v.has(), ""); busy = false; ok("afterwards all is well", read(v).equals("me\nsk-ant-two"), read(v));
        Map<String, Key> was = new HashMap<>(KEYS); KEYS.clear(); ok("the keystore has lost it: gone for good", read(v).isEmpty(), read(v)); int n = made; ok("and a new one can be entered", write(v, "me\nsk-ant-four").isEmpty() && read(v).equals("me\nsk-ant-four") && made == n + 1, read(v)); KEYS.putAll(was); ok("a file from another key: gone for good", read(v).isEmpty(), read(v));
        for (byte[] junk : new byte[][]{{1}, {12, 1, 2}, new byte[40]}) { Files.write(file, junk); ok("damaged: gone for good", read(v).isEmpty(), read(v)); }
        v.clear(); ok("cleared: file and key", !v.has() && !Files.exists(file) && KEYS.isEmpty(), KEYS.keySet()); ok("a first one that cannot be kept leaves nothing", write(none, "a\nb").contains("could not keep") && !none.has() && KEYS.isEmpty(), KEYS.keySet());
        System.out.println("BAD " + bad); System.exit(bad > 0 ? 1 : 0);
    }
}
