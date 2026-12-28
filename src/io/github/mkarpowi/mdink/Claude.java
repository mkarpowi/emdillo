package io.github.mkarpowi.mdink;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Claude, with the user's own API key (platform.claude.com/docs): Anthropic does not let other apps use a Claude plan.
 * The key goes to Anthropic and nowhere else; it is never shown to the page.
 */
final class Claude extends Chat {
    /** Where the key rests: one text, or none. */
    interface Safe {
        boolean has();
        /** Empty if nobody can ever open it again; an exception if it cannot be opened now. */
        String read() throws IOException;
        /** After an exception, what was there before is still there. */
        void write(String s) throws IOException;
        void clear();
    }

    private static final String VERSION = "2026-10-21";
    private static final String BETA = "server-side-fallback-2026-07-01";  // what one model declines to answer, another of its family may take on
    static final String REFUSED = "Claude does not accept your key any more. Enter a new one";
    private static final int LONGEST = 64000;  // tokens of an answer
    private static final Pattern FAMILY = Pattern.compile("claude-(?:[0-9]+-)*([a-z]+).*");
    private static final List<String> FIRST = java.util.Arrays.asList("opus", "sonnet", "haiku");

    private final Safe safe;
    private final String api;
    private String key = "", owner = "", org = "";  // org: the account at Anthropic that the key belongs to, if that is known yet
    private boolean looked, refused;  // refused: Anthropic does not take this key any more
    private int tries;                // a key that was still being tried when another came, or none was wanted, is thrown away

    Claude(Safe safe, File dir, String api) { super("Claude", dir); this.safe = safe; this.api = api; }

    /** Opened when it is needed first, not when Emdillo starts. What this device cannot open now it may open the next time. */
    private void look() {
        if (looked) return;
        if (safe.has()) {
            String s;
            try { s = safe.read(); } catch (IOException e) { return; }
            int i = s.indexOf('\n'), j = s.indexOf(' ');
            if (i > 0 && i < s.length() - 1) { boolean two = j > 0 && j < i; owner = s.substring(0, two ? j : i); org = two ? s.substring(j + 1, i) : ""; key = s.substring(i + 1); }
        }
        looked = true;
    }

    private void save(String owner, String org, String key) throws IOException { safe.write(owner + (org.isEmpty() ? "" : " " + org) + "\n" + key); }

    @Override public synchronized boolean ready() { look(); return !key.isEmpty() && !refused; }
    /** Is there a key on this device, also one that is of no use any more? */
    boolean kept() { return safe.has(); }
    synchronized boolean refused() { return refused; }
    @Override synchronized String owner() { return ready() ? owner : ""; }
    @Override synchronized void require(String owner) throws Account.Gone {
        if (!owner.isEmpty() && owner.equals(owner())) return;
        throw new Account.Gone(refused && (owner.isEmpty() || owner.equals(this.owner)) ? REFUSED : "The key changed. Ask again");
    }

    private synchronized String key(String owner) throws Account.Gone { require(owner); return key; }

    /** Another key has been typed: from now on only that one counts, even if the one before it is still being tried. */
    synchronized int wanted() { return ++tries; }

    private synchronized boolean late(int mine) { return mine != tries; }

    boolean enter(String typed) throws IOException { return enter(typed, wanted()); }

    /** Tries a key, and keeps it if Anthropic takes it. mine: what wanted() said. False if it is not wanted any more. */
    boolean enter(String typed, int mine) throws IOException {
        String k = typed.trim();
        String[] from = {""};
        if (!k.matches("[\\x21-\\x7e]{20,1000}")) throw new IOException("That is not a whole key. It is one long word");
        try { list(k, from); }
        catch (Account.Failed e) { if (late(mine)) return false; throw new IOException(e.status == 401 ? "Claude did not accept this key. Copy the whole key and try again" : plain(e)); }
        catch (IOException e) { if (late(mine)) return false; throw e.getMessage() != null && e.getMessage().startsWith(name) ? e : new IOException("There is no connection to Claude. Try again"); }
        boolean other;
        synchronized (this) {
            if (mine != tries) return false;
            look();
            if (!looked) throw new IOException("This device cannot open the key that it has at the moment. Try again, or remove that key in Settings first");
            other = !k.equals(key) && (org.isEmpty() || !org.equals(from[0]));
            String o = other ? UUID.randomUUID().toString() : owner, g = other || !from[0].isEmpty() ? from[0] : org;
            save(o, g, k);
            key = k; owner = o; org = g; refused = false;
        }
        if (other) forget("The key changed. Ask again");  // what was said under a key from another account, or from nobody knows which, belongs to that one
        return true;
    }

    /** From here on the key is gone from this device. Whoever wants it to stop working altogether deletes it at Anthropic. */
    void leave() {
        synchronized (this) { looked = true; tries++; key = owner = org = ""; refused = false; safe.clear(); }
        stop();
        forget();
    }

    // ---- over the network

    private HttpURLConnection open(String path, String key) throws IOException {
        HttpURLConnection c = Account.open(api + path, key);
        c.setRequestProperty("anthropic-version", VERSION);
        return c;
    }

    @Override void well(HttpURLConnection c) throws IOException {
        int n = c.getResponseCode();
        if (n == 200) return;
        Object e = null;
        try (InputStream i = c.getErrorStream()) { e = Json.read(i == null ? "{}" : new String(Account.all(i), StandardCharsets.UTF_8)).get("error"); }
        catch (RuntimeException x) { /* no JSON, no words */ }
        throw failed(n, e);
    }

    private static Account.Failed failed(int status, Object error) {
        Map<?, ?> e = error instanceof Map ? (Map<?, ?>) error : Collections.emptyMap();
        return new Account.Failed(status, e.get("type") instanceof String ? (String) e.get("type") : "", e.get("message") instanceof String ? ((String) e.get("message")).trim() : "");
    }

    @Override List<String[]> fetch(String owner) throws IOException {
        String[] from = {""};
        List<String[]> l;
        try { l = list(key(owner), from); } catch (Account.Failed e) { no(e, owner); throw e; }
        synchronized (this) {
            if (org.isEmpty() && !from[0].isEmpty() && owner.equals(this.owner)) {  // a key from before Emdillo asked for this
                org = from[0];
                try { save(owner, org, this.key); } catch (IOException e) { /* then after the next start */ }
            }
        }
        return l;
    }

    private synchronized void no(Account.Failed e, String owner) { if (e.status == 401 && owner.equals(this.owner)) refused = true; }

    /** Of each family the newest: whoever wants to choose has three or four names to choose from, not twenty. from: gets the account that the key belongs to. */
    private List<String[]> list(String key, String[] from) throws IOException {
        try { return list(key, from, true); } catch (Account.Failed e) { if (e.status != 400) throw e; return list(key, from, false); }  // that part is a trial at Anthropic, and may end
    }

    private static String family(Map<?, ?> m) {
        if (m.get("line") instanceof String) return (String) m.get("line");
        Matcher f = FAMILY.matcher((String) m.get("id"));
        return !f.matches() ? "" : m.containsKey("line") ? (String) m.get("id") : f.group(1);  // null: it is of no family, whatever its name looks like
    }

    private static boolean retired(Map<?, ?> m) { return "retired".equals(m.get("lifecycle")); }

    private List<String[]> list(String key, String[] from, boolean beta) throws IOException {
        HttpURLConnection c = open("/v1/models?limit=" + (beta ? "1000&lifecycle%5B%5D=active&lifecycle%5B%5D=deprecated&lifecycle%5B%5D=retired" : "100"), key);  // the retired ones only to know who follows them
        if (beta) c.setRequestProperty("anthropic-beta", BETA);
        Object l;
        try { well(c); String o = c.getHeaderField("anthropic-organization-id"); if (o != null && o.matches("[\\w-]{1,100}")) from[0] = o; try (InputStream i = c.getInputStream()) { l = Json.read(new String(Account.all(i), StandardCharsets.UTF_8)).get("data"); } } catch (RuntimeException e) { throw new IOException("Claude said something that Emdillo does not understand. Try again"); } finally { c.disconnect(); }
        List<Map<?, ?>> all = new ArrayList<>();
        if (l instanceof List) for (Object o : (List<?>) l) if (o instanceof Map && ((Map<?, ?>) o).get("id") instanceof String) all.add((Map<?, ?>) o);
        Collections.sort(all, new Comparator<Map<?, ?>>() { @Override public int compare(Map<?, ?> a, Map<?, ?> b) { return String.valueOf(b.get("created_at")).compareTo(String.valueOf(a.get("created_at"))); } });
        List<String> families = new ArrayList<>();
        final List<String[]> got = new ArrayList<>();
        for (Map<?, ?> m : all) {
            String f = family(m);
            if (f.isEmpty() || retired(m) || families.contains(f)) continue;
            families.add(f);
            StringBuilder before = new StringBuilder();
            for (Map<?, ?> x : all) if (x != m && family(x).equals(f)) before.append(before.length() > 0 ? " " : "").append(x.get("id"));
            Object can = m.get("capabilities") instanceof Map ? ((Map<?, ?>) m.get("capabilities")).get("effort") : null;
            double most = m.get("max_tokens") instanceof Double ? (Double) m.get("max_tokens") : 0;
            got.add(new String[]{(String) m.get("id"), m.get("display_name") instanceof String ? (String) m.get("display_name") : (String) m.get("id"), can(can, "low"), can(can, "high"), "" + (int) (most > 0 ? Math.min(most, LONGEST) : LONGEST / 2),
                    m.get("allowed_fallback_models") instanceof List && !((List<?>) m.get("allowed_fallback_models")).isEmpty() ? BETA : "", f, before.toString()});
        }
        Collections.sort(got, new Comparator<String[]>() { @Override public int compare(String[] a, String[] b) { return rank(a[6]) - rank(b[6]); } });
        return got;
    }

    private static int rank(String family) { int i = FIRST.indexOf(family); return i < 0 ? FIRST.size() : i; }

    private static String can(Object effort, String level) {
        Object x = effort instanceof Map ? ((Map<?, ?>) effort).get(level) : null;
        return x instanceof Map && Boolean.TRUE.equals(((Map<?, ?>) x).get("supported")) ? level : "";
    }

    @Override String reply(Talk.Question q, String[] m, List<String[]> said, Talk.Ear ear, int n, String owner) throws IOException {
        List<Json.Raw> l = new ArrayList<>();
        for (String[] x : said) l.add(Json.raw(Json.of("role", x[0], "content", x[1])));
        String effort = q.careful ? m[3] : m[2];
        // cache_control: the document is sent with every question, and from the second one on that costs much less
        String body = Json.of("model", m[0], "max_tokens", Integer.parseInt(m[4]), "stream", true, "cache_control", Json.raw("{\"type\":\"ephemeral\"}"), "system", q.rules, "messages", Json.raw(Json.list(l)));
        if (!effort.isEmpty()) body = body.substring(0, body.length() - 1) + ",\"output_config\":" + Json.of("effort", effort) + "}";
        if (!m[5].isEmpty()) body = body.substring(0, body.length() - 1) + ",\"fallbacks\":\"default\"}";
        String reply;
        HttpURLConnection c = open("/v1/messages", key(owner));
        if (!m[5].isEmpty()) c.setRequestProperty("anthropic-beta", m[5]);
        try { reply = stream(c, body, q.id, ear, n, owner); } catch (Account.Failed e) { no(e, owner); throw e; }
        if (reply != null && reply.trim().isEmpty()) throw new IOException("Claude said nothing. Ask again");  // and an empty answer cannot be part of a conversation
        return reply;
    }

    @Override String piece(Map<String, Object> m) throws IOException {
        String type = String.valueOf(m.get("type"));
        if (type.equals("error")) throw failed(200, m.get("error"));
        Map<?, ?> d = m.get("delta") instanceof Map ? (Map<?, ?>) m.get("delta") : Collections.emptyMap();
        if (type.equals("content_block_delta")) {
            if (!"text_delta".equals(d.get("type"))) return null;  // it is thinking
            if (!(d.get("text") instanceof String)) throw new IOException("Invalid response");
            return (String) d.get("text");
        }
        if (!type.equals("message_delta") || d.get("stop_reason") == null) return null;
        switch (String.valueOf(d.get("stop_reason"))) {
            case "end_turn": case "stop_sequence": return END;
            case "refusal": throw new IOException("Claude declined to answer this; your text is as it was. Another model may answer");
            case "model_context_window_exceeded": throw new IOException("Claude cannot take in that much text. Mark a smaller passage");
            default: throw new IOException("Claude stopped before the end; your text is as it was");
        }
    }

    @Override String plain(Account.Failed e) {
        String t = e.code;
        if (e.status == 401 || t.equals("authentication_error")) return REFUSED;
        if (e.status == 402 || t.equals("billing_error")) return "Your Anthropic account has no credit for this. You can add some on its billing page";
        if (e.status == 429 || t.equals("rate_limit_error")) return "Your Anthropic account has reached a limit. Try again in a while";
        if (e.status == 413 || t.equals("request_too_large")) return "Claude cannot take in that much text. Mark a smaller passage";
        if (e.status >= 500 || t.equals("overloaded_error") || t.equals("api_error") || t.equals("timeout_error")) return "Claude is not available at the moment. Try again in a while";
        String why = e.getMessage() == null ? "" : e.getMessage().replaceAll("[.\\s]+$", "");
        return why.isEmpty() ? "Claude answered with " + e.status : "Claude: " + why;
    }

    /** The user's own limit, or their credit, is used up. Anthropic says so as if the question had been wrong; only the words differ. */
    private static boolean spent(Account.Failed e) { return e.status == 400 && e.getMessage() != null && (e.getMessage().contains("API usage limits") || e.getMessage().contains("credit balance is too low")); }

    @Override String kind(Account.Failed e) {
        return e.status == 401 || e.code.equals("authentication_error") ? "out" : spent(e) || e.status == 402 || e.status == 429 || e.code.equals("billing_error") || e.code.equals("rate_limit_error") ? "limit" : "";
    }
}
