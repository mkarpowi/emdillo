package io.github.mkarpowi.mdink;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * ChatGPT, on the user's own plan. OpenAI keeps nothing between two questions, so what was said is kept here: as long as the talk is open, word for word;
 * after that, for each document, only who said what, without the text itself.
 */
final class Gpt implements Talk.Mind {
    private static final int MOST = 300000;
    private static final int MAX_EVENT = 8000000, MAX_ANSWER = 1000000;
    private final Account account;
    private final File dir;
    private final List<String[]> models = new ArrayList<>();  // slug, name, whether it can answer quickly, whether it can think longer
    private final List<String[]> open = new ArrayList<>();    // who, what: the talk that is open
    private String doc = "", with = "", conversationOwner = "", modelOwner = "";
    private int turn, era;  // era: whose models they are; it changes when somebody signs out
    private HttpURLConnection line;

    Gpt(Account account, File dir) { this.account = account; this.dir = dir; }

    @Override public boolean ready() { return account.ready(); }

    /** The models that this account has, the best first, as [slug, name]. */
    String models() throws IOException {
        known(account.history());
        return cachedModels();
    }

    /** Settings may read the current list without network I/O or a second disk cache. */
    String cachedModels() {
        List<Json.Raw> l = new ArrayList<>();
        synchronized (models) {
            if (modelOwner.isEmpty() || !modelOwner.equals(account.history())) return "[]";
            for (String[] m : models) l.add(Json.raw(Json.list(Arrays.asList(m[0], m[1]))));
        }
        return Json.list(l);
    }

    private List<String[]> known(String owner) throws IOException {
        int mine;
        synchronized (models) {
            account.require(owner);
            if (!owner.equals(modelOwner)) { era++; modelOwner = owner; models.clear(); }
            if (!models.isEmpty()) return new ArrayList<>(models);
            mine = era;
        }
        List<String[]> got = new ArrayList<>();  // without the lock: on a bad connection it can take minutes, and signing out must not wait for it
        Object l = Json.read(try1("/models", owner)).get("models");
        if (l instanceof List) for (Object o : (List<?>) l) {
            Map<?, ?> m = (Map<?, ?>) o;
            String levels = m.get("supported_reasoning_levels") instanceof List ? m.get("supported_reasoning_levels").toString() : "";
            if ("list".equals(m.get("visibility")) && m.get("slug") instanceof String) got.add(new String[]{(String) m.get("slug"), String.valueOf(m.get("display_name")), levels.contains("effort=low") ? "low" : "", levels.contains("effort=high") ? "high" : ""});
        }
        if (got.isEmpty()) throw new IOException("ChatGPT has no model for this account");
        synchronized (models) {
            account.require(owner);
            if (mine != era) throw new Account.Gone("You are signed out");
            if (models.isEmpty()) models.addAll(got);
        }
        return got;
    }

    private String try1(String path, String owner) throws IOException {
        String k = account.key("", owner);
        try { return Account.get(account.api + path, k); } catch (Account.Failed e) { if (e.status != 401) throw e; return Account.get(account.api + path, account.key(k, owner)); }
    }

    /** Another account may have other models, and has nothing to do with what was said to this one. */
    void forget() {
        synchronized (models) { era++; models.clear(); }
        HttpURLConnection c;
        synchronized (this) {
            c = cancel();
            open.clear(); doc = "";
            File[] l = dir.listFiles();
            if (l != null) for (File f : l) f.delete();
        }
        if (c != null) c.disconnect();
    }

    /** The document has another address now; what was said about it stays with it. */
    synchronized void moved(String old, String now) {
        if (old.equals(doc)) doc = now;
        // A second address without history must leave the conversation moved by the first one intact.
        File previous = new File(dir, old);
        if (previous.isFile()) previous.renameTo(new File(dir, now));
    }

    @Override public synchronized void fresh(String doc) { if (doc.equals(this.doc)) open.clear(); new File(dir, doc).delete(); }

    private synchronized HttpURLConnection cancel() { turn++; HttpURLConnection c = line; line = null; return c; }

    @Override public void stop() { HttpURLConnection c = cancel(); if (c != null) c.disconnect(); }

    @Override public void ask(final Talk.Question q, final Talk.Ear ear) {
        final int n;
        final String owner = account.history();
        synchronized (this) { n = ++turn; }
        Thread t = new Thread("ask") { @Override public void run() {
            String why = "", kind = "";
            try { if (!answer(q, ear, n, owner)) return; }
            catch (Account.Gone e) { why = e.getMessage(); kind = "out"; }
            catch (Account.Failed e) { why = plain(e); kind = e.code.equals("subscription_sharing_usage_limit_exceeded") ? "limit" : ""; }
            catch (IOException e) { synchronized (Gpt.this) { if (n != turn) return; } why = e.getMessage() != null && e.getMessage().startsWith("ChatGPT") ? e.getMessage() : "The connection to ChatGPT was lost. Try again"; }
            catch (RuntimeException e) { why = "ChatGPT said something that Emdillo does not understand. Try again"; }
            ear.done(q.id, why, kind);
        } };
        t.setDaemon(true);
        t.start();
    }

    private static String plain(Account.Failed e) {
        switch (e.code) {
            case "subscription_sharing_usage_limit_exceeded": return "You have reached a limit of your ChatGPT plan, or the one set for Emdillo";
            case "subscription_sharing_user_not_eligible": return "Your ChatGPT plan cannot be used in other apps. It takes Plus or Pro";
            case "subscription_sharing_usage_unavailable": case "subscription_sharing_user_unavailable": return "ChatGPT cannot look up your plan at the moment. Try again in a while";
            default: return e.status == 503 || e.status == 502 || e.status == 500 ? "ChatGPT is not available at the moment. Try again in a while" : "ChatGPT: " + e.getMessage();
        }
    }

    /** False if it was given up meanwhile. */
    private boolean answer(Talk.Question q, Talk.Ear ear, int n, String owner) throws IOException {
        String[] m = null;
        List<String[]> l = known(owner);
        boolean all = q.all;
        List<Json.Raw> input = new ArrayList<>();
        synchronized (this) {
            if (n != turn) return false;
            account.require(owner);
            if (!owner.equals(conversationOwner)) { open.clear(); conversationOwner = owner; }
            for (String[] x : l) if (x[0].equals(q.model)) m = x;
            if (m == null) m = l.get(0);
            int size = q.text.length();
            for (String[] x : open) size += x[1].length();
            boolean lacks = !all && (!doc.equals(q.doc) || !with.equals(m[0]) || open.isEmpty() || size > MOST);
            if (all || lacks) open.clear();
            doc = q.doc; with = m[0];
            for (String[] x : open) input.add(said(x[0], x[1]));
            all |= lacks;
        }
        if (all && !q.all) { ear.again(q.id); return false; }  // it has to be told everything
        String past = q.all ? past(q.doc, owner) : "", text = past.isEmpty() ? q.text : "What you two have said about this document before, in short:\n<before>\n" + past + "</before>\nThey come back to it with what they have marked now."
                + (q.kept == null ? "" : q.kept ? " They kept your last revision." : " They did not keep your last revision.") + "\n\n" + q.text;
        input.add(said("user", text));
        String effort = q.careful ? m[3] : m[2], body = Json.of("model", m[0], "instructions", q.rules, "input", Json.raw(Json.list(input)), "store", false, "stream", true, "reasoning", effort.isEmpty() ? null : Json.raw(Json.of("effort", effort)));
        if (effort.isEmpty()) body = body.replace(",\"reasoning\":null}", "}");
        String key = account.key("", owner), reply;
        try { reply = stream(body, key, q.id, ear, n, owner); }
        catch (Account.Failed e) { if (e.status != 401) throw e; reply = stream(body, account.key(key, owner), q.id, ear, n, owner); }
        synchronized (this) {
            if (reply == null || n != turn) return false;
            account.require(owner);
            open.add(new String[]{"user", text}); open.add(new String[]{"assistant", reply});
            if (!q.words.isEmpty()) keep(q.doc, q.words, reply, owner);  // here, so that signing out cannot come in between
        }
        return true;
    }

    private static Json.Raw said(String who, String what) { return Json.raw(Json.of("role", who, "content", what)); }

    private static IOException tooLong() { return new IOException("ChatGPT sent too much text. Try a smaller passage"); }

    /** Enforce the limit before readLine() can accumulate an unbounded line. */
    private static final class Events extends InputStreamReader {
        private int length;
        Events(InputStream in) { super(in, StandardCharsets.UTF_8); }

        @Override public int read(char[] b, int start, int count) throws IOException {
            int n = super.read(b, start, count);
            for (int i = start; i < start + n; i++) {
                if (b[i] == '\r' || b[i] == '\n') length = 0;
                else if (++length > MAX_EVENT) throw tooLong();
            }
            return n;
        }
    }

    /** Reads the answer as it comes. Null if it was given up. */
    private String stream(String body, String key, int id, Talk.Ear ear, int n, String owner) throws IOException {
        account.require(owner);
        HttpURLConnection c = Account.open(account.api + "/responses", key);
        synchronized (this) { if (n != turn) return null; line = c; }
        try {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Accept", "text/event-stream");
            c.setRequestProperty("Accept-Encoding", "identity");
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(b.length);
            try (OutputStream o = c.getOutputStream()) { o.write(b); }
            Account.well(c);
            StringBuilder all = new StringBuilder(), data = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new Events(c.getInputStream()))) {
                for (String l; (l = r.readLine()) != null; ) {
                    if (l.startsWith("data:")) {
                        if (l.length() > MAX_EVENT - data.length()) throw tooLong();
                        data.append(data.length() > 0 ? "\n" : "").append(l, l.startsWith("data: ") ? 6 : 5, l.length());
                        continue;
                    }
                    if (!l.isEmpty() || data.length() == 0) continue;
                    String s = data.toString();
                    data.setLength(0);
                    if (s.equals("[DONE]")) continue;
                    Map<String, Object> m = Json.read(s);
                    String type = String.valueOf(m.get("type"));
                    if (type.equals("response.output_text.delta") || type.equals("response.refusal.delta")) {
                        synchronized (this) { if (n != turn) return null; }
                        account.require(owner);
                        if (!(m.get("delta") instanceof String)) throw new IOException("Invalid response");
                        String piece = (String) m.get("delta");
                        if (piece.length() > MAX_ANSWER - all.length()) throw tooLong();
                        all.append(piece);
                        ear.hear(id, piece);
                    }
                    else if (type.equals("response.completed")) return all.toString();
                    else if (type.equals("response.incomplete")) throw new IOException("ChatGPT stopped before the end; your text is as it was");
                    else if (type.equals("response.failed") || type.equals("error")) {
                        Object x = m.get("response") instanceof Map ? ((Map<?, ?>) m.get("response")).get("error") : m.get("error") instanceof Map ? m.get("error") : m;
                        Map<?, ?> e = x instanceof Map ? (Map<?, ?>) x : m;
                        throw new Account.Failed(200, String.valueOf(e.get("code")), e.get("message") instanceof String ? (String) e.get("message") : "it stopped without a reason");
                    }
                }
            }
            throw new IOException("The answer has no end");
        } finally { synchronized (this) { if (line == c) line = null; } c.disconnect(); }
    }

    // ---- what is remembered of a document

    // A logout or switch may be interrupted before obsolete files can be erased.
    // Bind each summary to the account that wrote it, even across a process restart.
    private String past(String doc, String owner) {
        File file = new File(dir, doc);
        if (file.length() > 48000) return "";
        try {
            String s = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            String header = "Session " + owner + "\n";
            if (!s.startsWith(header)) return "";
            s = s.substring(header.length());
            return s.length() <= 12000 && s.startsWith("They: ") && s.endsWith("\n") ? s : "";
        } catch (IOException e) { return ""; }
    }

    private void keep(String doc, String words, String reply, String owner) {
        Talk.Answer x = Talk.read(reply, "", true);
        String recent = "They: " + line1(words) + "\nYou: " + (reply.contains("<mdink-") ? "(changed the text) " : "") + line1(x.say) + "\n";
        String s = past(doc, owner) + recent;
        while (s.length() > 12000) {
            int next = s.indexOf("\nThey: ", 1);
            if (next < 0) { s = recent; break; }
            s = s.substring(next + 1);
        }
        dir.mkdirs();
        try { Files.write(new File(dir, doc).toPath(), ("Session " + owner + "\n" + s).getBytes(StandardCharsets.UTF_8)); } catch (IOException e) { /* then the next talk begins without it */ }
    }

    private static String line1(String s) { s = s.replaceAll("\\s+", " ").trim(); return s.length() > 1500 ? s.substring(0, 1500) + "\u2026" : s; }
}
