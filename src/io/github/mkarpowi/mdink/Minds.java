package io.github.mkarpowi.mdink;

/** ChatGPT or Claude, whichever the user has chosen. Each has its own conversations; neither hears of what was said to the other. */
final class Minds implements Talk.Mind {
    private final Core core;
    final Gpt gpt;
    final Claude claude;

    Minds(Core core, Gpt gpt, Claude claude) { this.core = core; this.gpt = gpt; this.claude = claude; }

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
    @Override public void ask(Talk.Question q, Talk.Ear ear) { now().ask(q, ear); }
    @Override public void stop() { gpt.stop(); claude.stop(); }
    @Override public void fresh(String doc) { gpt.fresh(doc); claude.fresh(doc); }
    void moved(String old, String now) { gpt.moved(old, now); claude.moved(old, now); }
}
