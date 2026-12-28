package android.security.keystore;

/** Stands in for Android's, for VaultTest: it only remembers the name of the key. */
public final class KeyGenParameterSpec implements java.security.spec.AlgorithmParameterSpec {
    public final String name;
    private KeyGenParameterSpec(String name) { this.name = name; }

    public static final class Builder {
        private final String name;
        public Builder(String name, int purposes) { this.name = name; }
        public Builder setBlockModes(String... modes) { return this; }
        public Builder setEncryptionPaddings(String... paddings) { return this; }
        public Builder setKeySize(int bits) { return this; }
        public KeyGenParameterSpec build() { return new KeyGenParameterSpec(name); }
    }
}
