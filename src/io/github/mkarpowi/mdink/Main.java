package io.github.mkarpowi.mdink;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.ApplicationExitInfo;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ClipDescription;
import android.content.ContentResolver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.UriPermission;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PersistableBundle;
import android.os.Process;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.provider.DocumentsContract;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** What only Android can do: the window, the file pickers, reading and writing. The rest is in Core and in the page. */
public final class Main extends Activity {
    private static final int FILE = 1, FOLDER = 2, MAKE = 3;
    private static final String HOST = "appassets.androidplatform.net";  // set aside by Google for pages inside an app; never on the network
    private static final int RW = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    static Core core;  // one for as long as the app lives, whatever happens to its window
    static volatile Main now;

    final Handler hand = new Handler(Looper.getMainLooper());
    private final List<String> waiting = new ArrayList<>();
    private FrameLayout root;
    private WebView web;
    private boolean ready;
    private long walked;
    private Bridge bridge;
    private String making;  // source of the outstanding picker request, empty for a blank note

    @Override protected void onCreate(Bundle old) {
        super.onCreate(old);
        if (old != null) making = old.getString("making");
        now = this;
        boolean first = core == null;
        if (first) {
            Executor io = Executors.newSingleThreadExecutor(), slow = Executors.newSingleThreadExecutor();
            core = new Core(new File(getFilesDir(), "mdink"), new Files(getApplicationContext()), OUT, io, slow);
        }
        bridge = new Bridge(first);
        getWindow().setDecorFitsSystemWindows(false);
        root = new FrameLayout(this);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() { @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets w) {
            Insets i = w.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        } });
        // A task snapshot can contain the open note or a private conversation.
        setRecentsScreenshotEnabled(false);
        web = bridge.view();
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        s.setBlockNetworkLoads(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setTextZoom(100);  // the page has its own sizes
        web.setBackgroundColor(Color.TRANSPARENT);
        web.addJavascriptInterface(bridge, "App");
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new WebChromeClient() { @Override public boolean onConsoleMessage(ConsoleMessage m) {
            if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) trouble("Page error at line " + m.lineNumber());
            return true;
        } });
        root.addView(web);
        setContentView(root);
        look(night() ? "#1a1917" : "#fbf6ea", night());
        web.loadUrl("https://" + HOST + "/");
        web.requestFocus();
        hand.postDelayed(late, 10000);
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, new OnBackInvokedCallback() { @Override public void onBackInvoked() { back(); } });

        Intent i = getIntent();
        boolean again = old != null || (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0;
        String last = core.get("last"), was = old == null ? "" : old.getString("document", "");
        Uri u = again && (!was.isEmpty() || !last.isEmpty() || core.has()) ? null : given(i);
        if (!first && core.has() && (again || u == null || Uri.EMPTY.equals(u))) tell("opened", "null");
        else if (first && !was.isEmpty()) core.open(was, true);  // Android had closed Emdillo to make room: the same document again, also one from another app, which is not the last of the recent ones
        else if (Uri.EMPTY.equals(u)) tell("home", "null");
        else if (u != null && (!again || last.isEmpty())) open(u, i.getFlags(), again);
        else if (!last.isEmpty()) core.open(last, true);
        else tell("home", "null");
        if (!first && !core.get("folder").isEmpty()) tell("files", "null");
    }

    static final Core.Out OUT = new Core.Out() {
        @Override public void event(String name, String json) { relay(name, json); }
        @Override public void moved(String old, String id) { Features.moved(old, id); }
        @Override public void made(String id) { Features.made(id); }
    };

    // ---- when something goes wrong, it should be possible to say what

    private static final List<String> TROUBLE = Collections.synchronizedList(new ArrayList<String>());

    // Console messages, filenames and provider error descriptions can include private text.
    static void trouble(String what) { synchronized (TROUBLE) { if (TROUBLE.size() < 20) TROUBLE.add(what); } }

    private final Runnable late = new Runnable() { @Override public void run() {
        if (!ready && !isFinishing()) new AlertDialog.Builder(Main.this).setTitle("The page did not start").setMessage(health()).setPositiveButton("Try again", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int w) { recreate(); } }).show();
    } };

    private String health() {
        PackageInfo v = WebView.getCurrentWebViewPackage();
        StringBuilder b = new StringBuilder("Emdillo 0.5.3 on Android " + Build.VERSION.RELEASE + ", " + Build.MODEL + ", WebView " + (v == null ? "none" : v.versionName) + "\n");
        synchronized (TROUBLE) { for (String t : TROUBLE) b.append("- ").append(t).append('\n'); }
        for (ApplicationExitInfo x : getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(getPackageName(), 0, 5))
            if (x.getReason() == ApplicationExitInfo.REASON_ANR || x.getReason() == ApplicationExitInfo.REASON_CRASH || x.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE) b.append("- ").append(new java.util.Date(x.getTimestamp())).append(": ").append(x.getReason() == ApplicationExitInfo.REASON_ANR ? "not responding" : "crash").append('\n');
        return b.toString();
    }

    /** Null for an ordinary launch, Uri.EMPTY for a rejected handoff. */
    private Uri given(Intent i) {
        try {
            String a = i.getAction();
            Uri u;
            if (Intent.ACTION_SEND.equals(a)) u = i.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
            else if (Intent.ACTION_VIEW.equals(a) || Intent.ACTION_EDIT.equals(a)) {
                u = i.getData();
                if (u != null && "mdink".equals(u.getScheme())) return null;  // sign-in return
            } else return null;
            return granted(u, i.getFlags(), Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (RuntimeException e) {
            tell("problem", Json.quote("This note could not be opened. Try choosing it in the file picker."));
            return Uri.EMPTY;
        }
    }

    // Reparse external Uri objects and use the exact same representation for grants and I/O.
    private static Uri content(String id) {
        if (!Access.content(id)) throw new IllegalArgumentException("Invalid document address");
        return Uri.parse(id);
    }

    private Uri granted(Uri input, int flags, int required) {
        if (input == null) throw new IllegalArgumentException();
        Uri u = content(input.toString());
        if ((flags & required) != required) throw new SecurityException();
        for (int grant : new int[]{Intent.FLAG_GRANT_READ_URI_PERMISSION, Intent.FLAG_GRANT_WRITE_URI_PERMISSION})
            if ((required & grant) != 0 && checkUriPermission(u, Process.myPid(), Process.myUid(), grant) != PackageManager.PERMISSION_GRANTED)
                throw new SecurityException();
        return u;
    }

    private void open(Uri u, int flags, boolean quiet) {
        keep(u, flags);
        core.open(u.toString(), quiet);
    }

    /** Asks Android to remember the permission, so that the file opens again another day. Not every app offers it. */
    private void keep(Uri u, int flags) {
        if ((flags & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) == 0) return;
        for (int f : new int[]{flags & RW, flags & Intent.FLAG_GRANT_READ_URI_PERMISSION}) {
            if (f == 0) continue;
            try { getContentResolver().takePersistableUriPermission(u, f); return; } catch (SecurityException | IllegalArgumentException e) { /* for now only */ }
        }
    }

    @Override protected void onNewIntent(final Intent i) {
        super.onNewIntent(i);
        final Uri u = given(i);
        if (Uri.EMPTY.equals(u)) return;
        if (u != null) leaving(new Runnable() { @Override public void run() { setIntent(i); open(u, i.getFlags(), false); } });
        else setIntent(i);
    }

    /** The page hands over what is still being written. */
    private void leaving(final Runnable then) {
        if (!ready) { if (then != null) then.run(); return; }
        web.evaluateJavascript("on('leaving')", new ValueCallback<String>() { @Override public void onReceiveValue(String x) {
            if (now != Main.this) return;
            if (!"true".equals(x)) { core.flush(); return; }  // a draft still needs attention
            if (then != null) then.run();
        } });
    }

    private final Runnable look = new Runnable() { @Override public void run() {
        leaving(new Runnable() { @Override public void run() { core.check(); } });  // first what is just being typed
        hand.postDelayed(this, 2500);
    } };

    @Override protected void onResume() {
        super.onResume();
        hand.removeCallbacks(look);
        hand.post(look);
        bridge.back();
        String f = core.get("folder");
        if (!f.isEmpty() && System.currentTimeMillis() - walked > 10000) { walked = System.currentTimeMillis(); core.folder(f, core.get("folder.name")); }
    }

    @Override protected void onPause() {
        hand.removeCallbacks(look);
        leaving(new Runnable() { @Override public void run() { core.flush(); } });
        super.onPause();
    }

    @Override protected void onStop() {
        bridge.stop();
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putString("document", core.id());
        b.putString("making", making);
    }

    @Override protected void onDestroy() {
        if (now == this) now = null;
        hand.removeCallbacksAndMessages(null);
        ready = false;
        bridge.close();
        if (web != null) { root.removeView(web); web.destroy(); web = null; }
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int what, String[] names, int[] said) {
        bridge.permission(what, said);
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        tell("night", "null");
    }

    private boolean night() { return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES; }

    private void back() {
        if (!ready) { finish(); return; }
        web.evaluateJavascript("goBack()", new ValueCallback<String>() { @Override public void onReceiveValue(String x) { if (!"true".equals(x)) finish(); } });
    }

    private static void relay(final String name, final String json) {
        final Main m = now;
        if (m != null) m.hand.post(new Runnable() { @Override public void run() { m.tell(name, json); } });
    }

    void tell(String name, String json) {
        String js = "on(" + Json.quote(name) + "," + json + ")";
        if (ready && web != null) web.evaluateJavascript(js, null); else waiting.add(js);
    }

    private void look(String colour, boolean dark) {
        int c = Color.parseColor(colour), bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        root.setBackgroundColor(c);
        WindowInsetsController w = getWindow().getInsetsController();
        if (w != null) w.setSystemBarsAppearance(dark ? 0 : bars, bars);
    }

    private void choose(Intent i, int what) {
        try { startActivityForResult(i, what); } catch (ActivityNotFoundException | SecurityException e) {
            if (what == MAKE) making = null;
            tell("problem", Json.quote("This device has no file picker"));
        }
    }

    private Intent near(Intent i) {
        String f = core.get("folder");
        if (!f.isEmpty()) try { Uri t = content(f); i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUriUsingTree(t, DocumentsContract.getTreeDocumentId(t))); } catch (IllegalArgumentException e) { /* wherever it opens */ }
        return i;
    }

    @Override protected void onActivityResult(int what, int result, Intent data) {
        if (bridge.returned(what)) return;
        if (what != FILE && what != MAKE && what != FOLDER) return;
        String from = making;
        if (what == MAKE) {
            making = null;
            if (from == null) return;
        }
        if (result != RESULT_OK || data == null) return;
        Uri u;
        try {
            u = granted(data.getData(), data.getFlags(), what == MAKE ? RW : Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (what == FOLDER && !DocumentsContract.isTreeUri(u)) throw new IllegalArgumentException();
        } catch (RuntimeException e) {
            tell("problem", Json.quote("The picker did not grant access to a usable document or folder."));
            return;
        }
        keep(u, data.getFlags());
        if (what == FILE) core.open(u.toString());
        else if (what == MAKE) core.createFromPicker(u.toString(), from);
        else if (what == FOLDER) {
            walked = System.currentTimeMillis();
            core.folder(u.toString(), null);
            core.flush();
            tell("folder", "null");
        }
    }

    /** What the page can ask for. It is the app's own page; a document cannot run anything. */
    public final class Bridge extends Features {
        Bridge(boolean first) { super(Main.this, first); }
        @JavascriptInterface public String page(boolean fresh) { return core.page(fresh); }
        @JavascriptInterface public String around() { return core.around(); }
        /** The height of the window without regard to the keyboard. */
        @JavascriptInterface public int tall() { return getResources().getConfiguration().screenHeightDp; }
        @JavascriptInterface public String recent() { return core.recent(); }
        @JavascriptInterface public String files() { return core.files(); }
        @JavascriptInterface public void make(String in, String name, boolean dir) { core.make(in, name, dir); }
        @JavascriptInterface public void rename(String id, String name) { core.rename(id, name); }
        @JavascriptInterface public void remove(String id) { core.remove(id); }
        @JavascriptInterface public void restore(String key) { core.restore(key); }
        @JavascriptInterface public void restoreHere(String key, String tree) { core.restoreHere(key, tree); }
        @JavascriptInterface public void search(String words, int n) { core.search(words, n); }
        @JavascriptInterface public String source(int turn, int a, int z) { return core.source(turn, a, z); }
        @JavascriptInterface public String edit(int n, int a, int z, String old, String text) { return core.edit(n, a, z, old, text); }
        @JavascriptInterface public String insert(int n, int after, String text) { return core.insert(n, after, text); }
        @JavascriptInterface public String tick(int n, int line) { return core.tick(n, line); }
        @JavascriptInterface public String step(int n, boolean back) { return core.step(n, back); }
        @JavascriptInterface public String get(String k) {
            if (!Access.readable(k)) return "";
            if ("talk.models".equals(k)) return cachedModels();
            String value = core.get(k);
            return "folder".equals(k) && !value.isEmpty() ? "1" : value;
        }
        @JavascriptInterface public void set(String k, String v) {
            if (!Access.setting(k) || v == null) return;
            if (v.length() > ("tree".equals(k) ? 2 << 20 : 4096)) return;
            core.set(k, v); core.flush();
        }
        @JavascriptInterface public void seen(int line) { core.seen(line); }
        @JavascriptInterface public void open(String id) { core.openListed(id); }
        @JavascriptInterface public void save(int turn, boolean sure) { core.save(turn, sure); }
        @JavascriptInterface public void reload(int turn) { core.reload(turn); }
        @JavascriptInterface public boolean follow(String href) { return href != null && href.length() <= 65536 && core.follow(href); }
        @JavascriptInterface public boolean night() { return Main.this.night(); }
        @JavascriptInterface public void oops(String what) { trouble("Page error"); }

        @JavascriptInterface public void privacy() {
            try (InputStream i = getAssets().open("privacy.txt")) {
                final String policy = new String(i.readAllBytes(), StandardCharsets.UTF_8);
                hand.post(new Runnable() { @Override public void run() {
                    if (web != null && !isFinishing()) new AlertDialog.Builder(Main.this)
                            .setTitle("Privacy policy").setMessage(policy).setPositiveButton("Close", null).show();
                } });
            } catch (IOException e) { OUT.event("problem", Json.quote("The privacy policy could not be opened.")); }
        }

        @JavascriptInterface public void copy(final String text) {
            if (text == null) return;
            hand.post(new Runnable() { @Override public void run() {
                if (web == null || now != Main.this) return;
                // Leave room for other transactions in Android's shared Binder buffer.
                if (text.length() <= 256 * 1024) try {
                    ClipData clip = ClipData.newPlainText("Emdillo", text);
                    PersistableBundle extras = new PersistableBundle();
                    extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
                    clip.getDescription().setExtras(extras);
                    getSystemService(ClipboardManager.class).setPrimaryClip(clip);
                    return;
                } catch (RuntimeException e) { /* unavailable or over the device limit */ }
                tell("problem", Json.quote("The clipboard could not take this text. Save a copy or select less text."));
            } });
        }

        @JavascriptInterface public String notices() {
            try (InputStream i = getAssets().open("notices.txt")) { return health() + "\n" + new String(i.readAllBytes(), StandardCharsets.UTF_8); } catch (IOException e) { return health(); }
        }

        @JavascriptInterface public void ready() {
            hand.post(new Runnable() { @Override public void run() {
                if (web == null) return;
                ready = true;
                for (String js : waiting) web.evaluateJavascript(js, null);
                waiting.clear();
            } });
        }

        @JavascriptInterface public void look(final String colour, final boolean dark) {
            if (colour == null || !colour.matches("#[0-9a-fA-F]{6}")) return;
            hand.post(new Runnable() { @Override public void run() { if (web != null) Main.this.look(colour, dark); } });
        }

        @JavascriptInterface public void pick() {
            hand.post(new Runnable() { @Override public void run() {
                choose(near(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/*", "application/octet-stream"})), FILE);
            } });
        }

        @JavascriptInterface public void pickFolder() { hand.post(new Runnable() { @Override public void run() { choose(near(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)), FOLDER); } }); }

        /** With a name: a copy of the open document. Without: a new, empty note. */
        @JavascriptInterface public void create(int turn, final String name) {
            if (name == null || name.length() > 4096 || !Access.clean(name)) return;
            final String from = name.isEmpty() ? "" : core.id(turn);
            if (from == null) return;
            hand.post(new Runnable() { @Override public void run() {
                if (making != null || web == null) return;
                making = from;
                choose(near(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/markdown").putExtra(Intent.EXTRA_TITLE, name.isEmpty() ? "note.md" : name)), MAKE);
            } });
        }

        @JavascriptInterface public void go(final String url) {
            if (url == null || !Markdown.external(url)) return;
            hand.post(new Runnable() { @Override public void run() {
                if (web == null || now != Main.this || isFinishing()) return;
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)); }
                catch (RuntimeException e) { tell("problem", Json.quote("This link could not be opened.")); }
            } });
        }

        @JavascriptInterface public void print(final String title) {
            hand.post(new Runnable() { @Override public void run() {
                if (web == null || isFinishing()) return;
                PrintManager printer = getSystemService(PrintManager.class);
                if (printer != null) try {
                    printer.print(title, web.createPrintDocumentAdapter(title), new PrintAttributes.Builder().build());
                    return;
                } catch (RuntimeException e) { /* unavailable on this device */ }
                tell("problem", Json.quote("Printing is unavailable on this device."));
            } });
        }
    }

    /** Gives the page its own files and the pictures of the open folder, and nothing else. */
    private final class Client extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }

        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            try {
                Uri u = r.getUrl();
                if (!"GET".equals(r.getMethod())) return missing();
                if (!r.isForMainFrame() && "data".equals(u.getScheme())) return null; // CSP allows embedded images
                if (!"https".equals(u.getScheme()) || !HOST.equals(u.getEncodedAuthority())
                        || u.getEncodedQuery() != null || u.getEncodedFragment() != null) return missing();
                String p = u.getPath(), type = Access.resourceType(p, r.isForMainFrame());
                if (type == null) return missing();
                String name = r.isForMainFrame() ? "page.html" : p.substring(1);
                // WebView consumes and closes the stream. Do not copy entire images into the Java heap.
                if (!name.startsWith("doc/")) return answer(200, type, getAssets().open(name));
                String id = core.picture(name.substring(4));
                if (id != null) {
                    InputStream i = getContentResolver().openInputStream(content(id));
                    if (i != null) return answer(200, type, i);
                }
            } catch (IOException | RuntimeException e) { trouble("Resource unavailable"); }
            return missing();
        }

        @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            if (v == web) { root.removeView(web); web.destroy(); web = null; ready = false; recreate(); }
            return true;
        }
    }

    private static WebResourceResponse missing() { return answer(404, "text/plain", new ByteArrayInputStream(new byte[0])); }

    private static WebResourceResponse answer(int code, String type, InputStream data) {
        HashMap<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        headers.put("X-Content-Type-Options", "nosniff");
        headers.put("Referrer-Policy", "no-referrer");
        if ("text/html".equals(type)) headers.put("Content-Security-Policy",
                "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; font-src 'self'; img-src 'self' data:; "
                + "base-uri 'none'; form-action 'none'; frame-src 'none'; frame-ancestors 'none'; worker-src 'none'");
        if ("image/svg+xml".equals(type)) headers.put("Content-Security-Policy", "sandbox; default-src 'none'; style-src 'unsafe-inline'");
        return new WebResourceResponse(type, type.startsWith("text/") ? "utf-8" : null, code, code == 200 ? "OK" : "Not Found", headers, data);
    }

    /** Files by their content:// address. */
    private static final class Files implements Core.Disk {
        private final Context app;
        private final ContentResolver cr;
        Files(Context app) { this.app = app; cr = app.getContentResolver(); }

        private static String text(Cursor c, String k) { int i = c.getColumnIndex(k); return i < 0 || c.isNull(i) ? null : c.getString(i); }
        private static long number(Cursor c, String k) { int i = c.getColumnIndex(k); return i < 0 || c.isNull(i) ? 0 : c.getLong(i); }

        @Override public Core.Info info(String id) throws IOException {
            Uri u = content(id);
            String name = null; long modified = 0, size = 0, flags = DocumentsContract.Document.FLAG_SUPPORTS_WRITE;
            try (Cursor c = cr.query(u, null, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    name = text(c, DocumentsContract.Document.COLUMN_DISPLAY_NAME);
                    size = number(c, DocumentsContract.Document.COLUMN_SIZE);
                    modified = number(c, DocumentsContract.Document.COLUMN_LAST_MODIFIED);
                    if (c.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS) >= 0) flags = number(c, DocumentsContract.Document.COLUMN_FLAGS);
                }
            } catch (IllegalArgumentException | UnsupportedOperationException e) {
                if (String.valueOf(e.getMessage()).contains("FileNotFound")) throw new FileNotFoundException();
            }
            if (name == null) {
                String last = u.getLastPathSegment();
                name = last == null ? "note.md" : last.substring(last.lastIndexOf('/') + 1);
            }
            if (name.length() > 4096 || !Access.clean(name)) throw new IOException("Invalid document name");
            boolean may = app.checkUriPermission(u, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED;
            return new Core.Info(id, name, null, modified, size, may && (flags & DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0);
        }

        @Override public byte[] read(String id, int limit) throws IOException {
            try (InputStream i = cr.openInputStream(content(id))) {
                if (i == null) throw new FileNotFoundException();
                byte[] b = i.readNBytes(limit == 0 ? Core.LIMIT + 1 : limit);
                if (b.length > Core.LIMIT) throw new IOException("it is larger than 16 MB");
                return b;
            }
        }

        @Override public void write(String id, byte[] b) throws IOException {
            try (ParcelFileDescriptor p = cr.openFileDescriptor(content(id), "wt")) {
                if (p == null) throw new FileNotFoundException();
                try (FileOutputStream o = new FileOutputStream(p.getFileDescriptor())) {
                    o.write(b);
                    try { o.getFD().sync(); } catch (IOException e) { /* not every app's files can; it is read back anyway */ }
                }
            }
        }

        @Override public boolean lasting(String id) {
            for (UriPermission p : cr.getPersistedUriPermissions()) {
                String u = p.getUri().toString();
                if (id.equals(u) || DocumentsContract.isTreeUri(p.getUri()) && id.startsWith(u + "/")) return true;
            }
            return false;
        }

        // Providers may return a different document ID, never a different authority or tree.
        private static Uri sameTree(Uri parent, Uri result) throws IOException {
            Uri u = content(result.toString());
            if (!parent.getEncodedAuthority().equals(u.getEncodedAuthority())
                    || !DocumentsContract.isTreeUri(parent) || !DocumentsContract.isTreeUri(u)
                    || !DocumentsContract.getTreeDocumentId(parent).equals(DocumentsContract.getTreeDocumentId(u))
                    || DocumentsContract.getDocumentId(u).isEmpty()) throw new IOException("Unexpected file location");
            return u;
        }

        @Override public Core.Info make(String folder, String in, String name, boolean dir) throws IOException {
            Uri tree = content(folder), up = in.isEmpty() ? DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)) : sameTree(tree, content(in));
            try {
                Uri u = DocumentsContract.createDocument(cr, up, dir ? DocumentsContract.Document.MIME_TYPE_DIR : "text/markdown", name);
                if (u == null) throw new IOException("this folder does not take new files");
                return info(sameTree(up, u).toString());
            } catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException e) { throw new IOException("this folder does not take new files"); }
        }

        @Override public Core.Info rename(String id, String name) throws IOException {
            try {
                String was = info(id).name;
                Uri original = content(id), u = DocumentsContract.renameDocument(cr, original, name);
                Core.Info n = info(u == null ? id : sameTree(original, u).toString());
                if (n.name.equals(name) || !was.equalsIgnoreCase(name)) return n;
                // only capitals were to change: the device's own storage finds "Idea.md" taken by idea.md itself, and makes it "Idea (1).md". Now the name is free
                try { u = DocumentsContract.renameDocument(cr, content(n.id), name); return info(u == null ? n.id : sameTree(original, u).toString()); } catch (IOException | RuntimeException e) { return n; }
            } catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException e) { throw new IOException("Android does not allow another name here"); }
        }

        @Override public void delete(String id) throws IOException {
            try {
                if (!DocumentsContract.deleteDocument(cr, content(id))) throw new IOException("Android refused");
            } catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException e) { throw new IOException("Android does not allow it here"); }
        }

        @Override public String folderName(String folder) {
            Uri u = content(folder);
            try { return info(DocumentsContract.buildDocumentUriUsingTree(u, DocumentsContract.getTreeDocumentId(u)).toString()).name; }
            catch (IOException | RuntimeException e) { return u.getLastPathSegment(); }
        }

        @Override public List<Core.Info> walk(String folder) throws IOException {
            Uri tree = content(folder);
            List<Core.Info> out = new ArrayList<>();
            ArrayDeque<String[]> todo = new ArrayDeque<>();
            HashSet<String> visited = new HashSet<>();
            todo.add(new String[]{DocumentsContract.getTreeDocumentId(tree), ""});
            String[] want = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_FLAGS};
            int pathBudget = 8 << 20;
            for (String[] d; (d = todo.poll()) != null; ) {
                if (!visited.add(d[0])) continue;
                try (Cursor c = cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, d[0]), want, null, null, null)) {
                    if (c == null) { if (d[1].isEmpty()) throw new FileNotFoundException(); continue; }
                    while (c.moveToNext()) {
                        String id = c.getString(0), name = c.getString(1);
                        if (id == null || name == null || name.isEmpty() || !Access.clean(name) || name.contains("/") || name.startsWith(".") || name.equals("node_modules")) continue;
                        if (out.size() >= 20000) throw new IOException("over 20,000 items. Choose a smaller folder");
                        if (id.isEmpty() || id.length() > 16384 || name.length() + d[1].length() > 4096)
                            throw new IOException("file paths are too long. Choose a smaller folder");
                        String address = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString();
                        if (!Access.content(address) || (pathBudget -= address.length() + name.length() + d[1].length()) < 0)
                            throw new IOException("file paths are too long. Choose a smaller folder");
                        if (DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2))) {
                            todo.add(new String[]{id, d[1] + name + "/"});
                            out.add(new Core.Info(address, name, d[1] + name + "/", 0, 0, true));
                        }
                        else out.add(new Core.Info(address, name, d[1] + name, c.getLong(3), c.getLong(4), (c.getLong(5) & DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0));
                    }
                } catch (IllegalArgumentException e) { if (d[1].isEmpty()) throw new FileNotFoundException(); }
            }
            return out;
        }
    }
}
