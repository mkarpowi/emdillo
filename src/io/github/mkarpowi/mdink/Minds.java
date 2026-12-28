package io.github.mkarpowi.mdink;

import java.io.IOException;
import java.util.concurrent.Executor;

/** ChatGPT or Claude, whichever the user has chosen. Each has its own conversations; neither hears of what was said to the other. */
final class Minds implements Talk.Mind {
    private final Core core;
    private final Core.Out out;
    private final Executor asks;  // for the question which models there are
    final Gpt gpt;
    final Claude claude;

    Minds(Core core, Core.Out out, Executor asks, Gpt gpt, Claude claude) { this.core = core; this.out = out; this.asks = asks; this.gpt = gpt; this.claude = claude; }

    boolean claude() { return "claude".equals(core.get("talk.mind")); }
    Chat now() { return claude() ? claude : gpt; }

    void choose(String who) {
        boolean c = "claude".equals(who);
        if (c == claude()) return;
        stop();
        core.set("talk.mind", c ? "claude" : "");
        core.set("talk.voiceNotice", "");  // it says to whom the words go
        core.flush();
    }

    String owner() { return now().owner(); }
    @Override public boolean ready() { return now().ready(); }
    /** Is there a sign-in or a key on this device that can be taken away, whether or not it is still good? */
    boolean kept() { return claude() ? claude.kept() : gpt.ready(); }
    /** Who is signed in to ChatGPT, or was the last time. With a key there is no such name. */
    String email() { return claude() ? "" : gpt.email(); }
    @Override public void ask(Talk.Question q, Talk.Ear ear) { now().ask(q, ear); }
    @Override public void stop() { gpt.stop(); claude.stop(); }
    @Override public void fresh(String doc) { gpt.fresh(doc); claude.fresh(doc); }
    void moved(String old, String now) { gpt.moved(old, now); claude.moved(old, now); }

    // ---- what the page hears of later, as "models" and "account"

    /** Which models there are for this account. */
    void names() {
        if (ready()) asks.execute(new Runnable() { @Override public void run() {
            Chat c = now();
            if (!c.ready()) return;  // this has been told already
            try { c.models(); out.event("models", "null"); }
            catch (IOException | RuntimeException e) { /* then those that are known */ }
            if (c == claude && claude.refused() && claude()) out.event("account", Json.of("claude", true, "why", Claude.REFUSED));  // before a question fails because of it
        } });
    }

    /** Tries a key that the user has typed. On a bad connection that takes minutes, and neither another key nor signing in to ChatGPT should have to wait for it. */
    void enter(final String key) {
        final int mine = claude.wanted();
        out.event("account", Json.of("claude", true, "coming", true));
        Thread t = new Thread("key") { @Override public void run() {
            try {
                boolean had = claude.remembers();
                if (!claude.enter(key, mine)) return;
                out.event("account", Json.of("claude", true, "in", true, "anew", had && !claude.remembers()));
                names();
            } catch (IOException | RuntimeException e) { out.event("account", Json.of("claude", true, "why", Core.why(e))); }
        } };
        t.setDaemon(true);
        t.start();
    }

    /** Takes the key away, and what was said with it. */
    void leave() {
        claude.leave();
        core.set("talk.claude", ""); core.flush();
        out.event("models", "null");
        out.event("account", Json.of("claude", true, "in", false));
    }
}
