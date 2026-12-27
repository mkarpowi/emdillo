package io.github.mkarpowi.mdink;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.LocaleList;
import android.text.InputType;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import static io.github.mkarpowi.mdink.Main.*;

/** Optional Talk integration and its JavaScript API, compiled only into the full APK. */
public class Features {
    private static final int SIGN = 4;
    private final Main app;
    private final Handler hand;
    private final Voice voice;
    private static Talk talk;
    private static Account account;
    private static Gpt gpt;
    private static Claude claude;
    private static Minds minds;
    private static Executor away, asks;  // for what goes over the network: signing in, and which models there are

    Features(Main app, boolean first) {
        this.app = app;
        hand = app.hand;
        if (first) {
            File home = new File(app.getFilesDir(), "mdink");
            account = new Account(new File(home, "chatgpt"), "https://auth.openai.com", "https://api.openai.com/v1");
            gpt = new Gpt(account, new File(home, "talks"));
            claude = new Claude(new Vault(new File(home, "claude")), new File(home, "talks-claude"), "https://api.anthropic.com");
            minds = new Minds(core, gpt, claude);
            talk = new Talk(core, OUT, minds);
            if (core.get("talk.anew").matches("[0-9a-f]{32}")) gpt.fresh(core.get("talk.anew"));  // asked for in 0.2.2, and not done yet
            core.set("talk.anew", "");
            away = Executors.newSingleThreadExecutor(); asks = Executors.newSingleThreadExecutor();
            if (!core.get("talk.models").isEmpty()) { core.set("talk.models", ""); core.flush(); }
            if (!account.ready()) for (String k : new String[]{"code", "with", "agent"}) core.set("talk." + k, "");
        }
        voice = new Voice(app, OUT, core, minds);
    }

    WebView view() { return new Page(app); }
    void back() { voice.back(); }
    void stop() { voice.stop(); }
    void close() { voice.close(); }
    void permission(int what, int[] said) {
        if (what == Voice.ASK) voice.asked(said.length > 0 && said[0] == PackageManager.PERMISSION_GRANTED);
    }
    boolean returned(int what) {
        if (what == SIGN) { hand.postDelayed(new Runnable() { @Override public void run() { if (account.waiting()) app.tell("account", Json.of("yet", true)); } }, 1000); return true; }
        return false;
    }

    static void moved(String old, String now) { Minds m = minds; if (m != null) m.moved(Talk.key(old), Talk.key(now)); }
    static void made(String id) { Minds m = minds; if (m != null) m.fresh(Talk.key(id)); }

    // ---- the user's ChatGPT account

    /** OpenAI's page, in the user's own browser, as a sheet over Emdillo: so Emdillo stays awake and hears at once when the user is done. */
    private void startSignIn(final boolean other) {
        away.execute(new Runnable() { @Override public void run() {
            try {
                final Uri u = Uri.parse(account.begin(other, new Account.After() {
                    @Override public void coming() { OUT.event("account", Json.of("coming", true)); }
                    @Override public void in(String email) {
                        if (other) { gpt.forget(); core.set("talk.with", ""); core.flush(); }
                        OUT.event("account", Json.of("in", true, "email", email)); shut(); names();
                    }
                    @Override public void not(String why) { OUT.event("account", Json.of("why", why)); shut(); }
                }));
                hand.post(new Runnable() { @Override public void run() {
                    Intent i = new Intent(Intent.ACTION_VIEW, u);
                    Bundle b = new Bundle();
                    b.putBinder("android.support.customtabs.extra.SESSION", null);
                    Rect w = app.getWindowManager().getCurrentWindowMetrics().getBounds();
                    String x = "androidx.browser.customtabs.extra.";  // browsers that do not know these open a whole tab
                    i.putExtras(b).putExtra(x + "INITIAL_ACTIVITY_HEIGHT_PX", w.height() * 9 / 10).putExtra(x + "INITIAL_ACTIVITY_WIDTH_PX", Math.min(w.width() / 2, (int) (480 * app.getResources().getDisplayMetrics().density)));
                    ResolveInfo r = app.getPackageManager().resolveActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/")).addCategory(Intent.CATEGORY_BROWSABLE), PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY));
                    if (r != null && r.activityInfo != null && !r.activityInfo.packageName.equals("android")) i.setPackage(r.activityInfo.packageName);  // OpenAI wants the browser, also where the ChatGPT app would take it
                    try { try { app.startActivityForResult(i, SIGN); } catch (ActivityNotFoundException e) { app.startActivityForResult(i.setPackage(null), SIGN); } }
                    catch (ActivityNotFoundException | SecurityException e) { account.cancel(); app.tell("account", Json.of("why", "This device has no browser to sign in with")); }
                } });
            } catch (IOException e) { OUT.event("account", Json.of("why", Core.why(e))); }
        } });
    }

    /** Signed in, or not: the browser's sheet has nothing more to say. */
    private static void shut() {
        final Main m = now;
        if (m != null) m.runOnUiThread(new Runnable() { @Override public void run() { m.finishActivity(SIGN); } });
    }

    private void startSignOut() {
        new Thread("sign-out") { @Override public void run() {  // it waits for nothing else
            gpt.stop();
            boolean told = false;
            try {
                told = account.leave(new Runnable() { @Override public void run() {
                    gpt.stop();  // also what was asked in the meantime
                    gpt.forget();
                    core.set("talk.with", ""); core.flush();
                    OUT.event("models", "null");
                } });
            } catch (IOException e) { trouble("Sign-out failed"); }
            if (!account.ready()) OUT.event("account", Json.of("in", false, "told", told));  // or somebody has signed in again meanwhile
        } }.start();
    }

    // ---- Claude, with the user's own API key

    /** Android's own dialog: the page never sees the key, nor does a picture of the screen. */
    private void askKey() {
        if (app != now || app.isFinishing()) return;
        final EditText e = new EditText(app);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setSaveEnabled(false);
        e.setHint("API key");
        FrameLayout box = new FrameLayout(app);
        int side = (int) (20 * app.getResources().getDisplayMetrics().density);
        box.setPadding(side, side / 4, side, 0);
        box.addView(e);
        AlertDialog d = new AlertDialog.Builder(app).setTitle("Use Claude")
                .setMessage("1. Tap Get a key. On Anthropic\u2019s page tap Create key, then Somewhere else.\n2. Name it Emdillo. For Scope pick one workspace, not Organization.\n3. Copy the key, come back and paste it here.\n\n"
                        + "What you ask, and this note with it, then goes to Anthropic and is billed to your account there. Max, Ultra and Team plans include monthly API credits. The key stays on this device, encrypted.")
                .setView(box).setNeutralButton("Get a key", null).setNegativeButton("Cancel", null)
                .setPositiveButton("Use this key", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface x, int i) { enter(e.getText().toString()); } }).create();
        if (d.getWindow() != null) d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.show();
        d.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {  // the dialog waits
            try { app.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://platform.claude.com/keys/api-keys")).addCategory(Intent.CATEGORY_BROWSABLE)); }
            catch (RuntimeException x) { app.tell("problem", Json.quote("This device has no browser to open platform.claude.com with.")); }
        } });
    }

    private static void enter(final String key) {
        OUT.event("account", Json.of("claude", true, "coming", true));
        away.execute(new Runnable() { @Override public void run() {
            try { if (claude.enter(key)) { OUT.event("account", Json.of("claude", true, "in", true)); names(); } }
            catch (IOException | RuntimeException e) { OUT.event("account", Json.of("claude", true, "why", Core.why(e))); }
        } });
    }

    private static void startLeave() {
        new Thread("sign-out") { @Override public void run() {
            claude.leave();
            core.set("talk.claude", ""); core.flush();
            OUT.event("models", "null");
            OUT.event("account", Json.of("claude", true, "in", false));
        } }.start();
    }

    /** Which models there are for this account. */
    String cachedModels() { return minds.now().cachedModels(); }

    private static void names() {
        if (minds.ready()) asks.execute(new Runnable() { @Override public void run() {
            try {
                minds.now().models();
                OUT.event("models", "null");
            } catch (IOException | RuntimeException e) { /* then those that are known */ }
        } });
    }

    // talking about the text
    @JavascriptInterface public String talk(int turn, int a, int z) { return talk.begin(turn, a, z); }
    @JavascriptInterface public String ask(int turn, String text, String who, String focus, String part) { return talk.ask(turn, text, who, focus, part); }
    @JavascriptInterface public String hush() { return talk.hush(); }
    @JavascriptInterface public String keep() { return talk.keep(); }
    @JavascriptInterface public String where() { return talk.where(); }
    @JavascriptInterface public void models() { names(); }
    @JavascriptInterface public boolean fresh(int turn) { return talk.fresh(turn); }
    @JavascriptInterface public String now() { return talk.text(); }
    @JavascriptInterface public boolean account() { return minds.ready(); }
    @JavascriptInterface public void mind(String who) { minds.choose(who); }
    @JavascriptInterface public void key() { hand.post(new Runnable() { @Override public void run() { askKey(); } }); }
    @JavascriptInterface public String email() { return account.email(); }
    @JavascriptInterface public void signIn(boolean other) { startSignIn(other); }
    @JavascriptInterface public void signOut() { if (minds.claude()) startLeave(); else startSignOut(); }
    @JavascriptInterface public boolean ears() { return voice.can(); }
    @JavascriptInterface public void listen(final String lang, final int n) {
        final String session = minds.owner();
        hand.post(new Runnable() { @Override public void run() { if (app == now) voice.listen(lang, n, session); } });
    }
    @JavascriptInterface public void deaf() { hand.post(new Runnable() { @Override public void run() { voice.deaf(); } }); }
    @JavascriptInterface public void speak(final String text, final String lang, final int n) { hand.post(new Runnable() { @Override public void run() { voice.speak(text, lang, n); } }); }
    @JavascriptInterface public void voices(final String lang) { hand.post(new Runnable() { @Override public void run() { voice.voices(lang); } }); }
    @JavascriptInterface public void more(final String lang) { hand.post(new Runnable() { @Override public void run() { voice.more(lang); } }); }
    @JavascriptInterface public void quiet() { hand.post(new Runnable() { @Override public void run() { voice.quiet(); } }); }

    /** The languages this device is set to, and English. */
    @JavascriptInterface public String tongues() {
        LocaleList l = app.getResources().getConfiguration().getLocales();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i <= l.size(); i++) {
            Locale x = i < l.size() ? l.get(i) : Locale.US;
            if (!("," + b).contains("," + x.getLanguage() + "-")) b.append(b.length() > 0 ? "," : "").append(x.getLanguage()).append('-').append(x.getCountry().isEmpty() ? x.getLanguage().toUpperCase(Locale.ROOT) : x.getCountry());
        }
        return b.toString();
    }

    /** Adds Talk to what Android offers for marked words. */
    private static final class Page extends WebView {
        private static final int TALK = 0x7d1;
        Page(Context c) { super(c); }

        @Override public ActionMode startActionMode(final ActionMode.Callback own, int type) {
            if (type != ActionMode.TYPE_FLOATING || !core.has() || core.get("talk.off").equals("1")) return super.startActionMode(own, type);
            return super.startActionMode(new ActionMode.Callback2() {
                @Override public boolean onCreateActionMode(ActionMode m, Menu l) { return own.onCreateActionMode(m, l); }
                @Override public boolean onPrepareActionMode(ActionMode m, Menu l) {
                    boolean other = own.onPrepareActionMode(m, l);
                    if (l.findItem(TALK) != null) return other;
                    l.add(Menu.NONE, TALK, 0, "Talk").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
                    return true;
                }
                @Override public boolean onActionItemClicked(ActionMode m, MenuItem i) {
                    if (i.getItemId() != TALK) return own.onActionItemClicked(m, i);
                    OUT.event("mark", "null");  // the page unmarks the words, and that closes the menu
                    return true;
                }
                @Override public void onDestroyActionMode(ActionMode m) { own.onDestroyActionMode(m); }
                @Override public void onGetContentRect(ActionMode m, View v, Rect r) { if (own instanceof ActionMode.Callback2) ((ActionMode.Callback2) own).onGetContentRect(m, v, r); else super.onGetContentRect(m, v, r); }
            }, type);
        }
    }

}
