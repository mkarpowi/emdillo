package io.github.mkarpowi.mdink;

import android.webkit.WebView;

/** The offline editor does not expose any account, model or voice methods to the page. */
public class Features {
    private final Main app;

    Features(Main app, boolean first) { this.app = app; }
    WebView view() { return new WebView(app); }
    String cachedModels() { return ""; }
    static void moved(String old, String id) { }
    static void made(String id) { }
    void back() { }
    void stop() { }
    void close() { }
    void permission(int what, int[] said) { }
    boolean returned(int what) { return false; }
}
