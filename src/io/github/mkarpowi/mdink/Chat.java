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
 * Somebody to talk to over the network. Nobody there keeps anything between two questions, so what was said is kept here: as long as the talk is open, word for word;
 * after that, for each document, only who said what, without the text itself.
 */
abstract class Chat implements Talk.Mind {
    private static final int MOST = 300000;
    private static final int MAX_EVENT = 8000000, MAX_ANSWER = 1000000;
    /** What piece() returns when the answer is complete. */
    static final String END = new String("end");
    final String name;
    private final File dir;
    private final List<String[]> models = new ArrayList<>();  // id, name, and what it is told to answer quickly, and to take its time
    private final List<String[]> open = new ArrayList<>();    // who, what: the talk that is open
    private String doc = "", with = "", conversationOwner = "", modelOwner = "";
    private int turn, era;  // era: whose models they are; it changes when somebody signs out
    private HttpURLConnection line;
    private Talk.Ear ear;    // whoever waits for an answer, and to which question
    private int asked;

    Chat(String name, File dir) { this.name = name; this.dir = dir; }

    /** Whose conversation it is: another account has another one. Empty: nobody's. */
    abstract String owner();
    abstract void require(String owner) throws Account.Gone;
    /** The models of this account, the best first. The eighth word, if there is one, names those whose place this one has taken. */
    abstract List<String[]> fetch(String owner) throws IOException;
    /** Asks, with stream(). said: who, what; the question is the last. Null if it was given up. */
    abstract String reply(Talk.Question q, String[] model, List<String[]> said, Talk.Ear ear, int n, String owner) throws IOException;
    /** What one event of an answer brings: words, END, or null for nothing. */
    abstract String piece(Map<String, Object> event) throws IOException;
    abstract void well(HttpURLConnection c) throws IOException;
    /** A no, in words for the user; and whether they can do something about it: "out", "limit" or nothing. */
    abstract String plain(Account.Failed e);
    abstract String kind(Account.Failed e);

    /** The models that this account has, the best first, as [slug, name], and the slugs of those whose place it has taken, if any. */
    String models() throws IOException {
        known(owner());
        return cachedModels();
    }

    /** Settings may read the current list without network I/O or a second disk cache. */
    String cachedModels() {
        List<Json.Raw> l = new ArrayList<>();
        synchronized (models) {
            if (modelOwner.isEmpty() || !modelOwner.equals(owner())) return "[]";
            for (String[] m : models) l.add(Json.raw(Json.list(follows(m) ? Arrays.asList(m[0], m[1], m[7]) : Arrays.asList(m[0], m[1]))));
        }
        return Json.list(l);
    }

    private static boolean follows(String[] m) { return m.length > 7 && !m[7].isEmpty(); }

    /** The one that was chosen; if a newer one has taken its place, that one; otherwise the first. The page chooses in the same way. */
    static String[] pick(List<String[]> l, String chosen) {
        for (String[] m : l) if (m[0].equals(chosen)) return m;
        for (String[] m : l) if (follows(m) && Arrays.asList(m[7].split(" ")).contains(chosen)) return m;
        return l.get(0);
    }

    private List<String[]> known(String owner) throws IOException {
        int mine;
        synchronized (models) {
            require(owner);
            if (!owner.equals(modelOwner)) { era++; modelOwner = owner; models.clear(); }
            if (!models.isEmpty()) return new ArrayList<>(models);
            mine = era;
        }
        List<String[]> got = fetch(owner);  // without the lock: on a bad connection it can take minutes, and signing out must not wait for it
        if (got.isEmpty()) throw new IOException(name + " has no model for this account");
        synchronized (models) {
            require(owner);
            if (mine != era) throw new Account.Gone("You are signed out");
            if (models.isEmpty()) models.addAll(got);
        }
        return got;
    }

    /** Another account may have other models, and has nothing to do with what was said to this one. */
    void forget() { forget(""); }

    /** why: what whoever waits for an answer just now is told. Empty: nobody does, or not any more. */
    void forget(String why) {
        synchronized (models) { era++; models.clear(); }
        HttpURLConnection c;
        Talk.Ear waits;
        int question;
        synchronized (this) {
            waits = ear; question = asked;
            c = cancel();
            open.clear(); doc = "";
            File[] l = dir.listFiles();
            if (l != null) for (File f : l) f.delete();
        }
        if (c != null) c.disconnect();
        if (waits != null && !why.isEmpty()) waits.done(question, why, "");
    }

    /** Has anything been said here that is still known? */
    boolean remembers() { String[] l = dir.list(); return l != null && l.length > 0; }

    /** The document has another address now; what was said about it stays with it. */
    synchronized void moved(String old, String now) {
        if (old.equals(doc)) doc = now;
        // A second address without history must leave the conversation moved by the first one intact.
        File previous = new File(dir, old);
        if (previous.isFile()) previous.renameTo(new File(dir, now));
    }

    @Override public synchronized void fresh(String doc) { if (doc.equals(this.doc)) open.clear(); new File(dir, doc).delete(); }

    private synchronized HttpURLConnection cancel() { turn++; ear = null; HttpURLConnection c = line; line = null; return c; }

    @Override public void stop() { HttpURLConnection c = cancel(); if (c != null) c.disconnect(); }

    @Override public void ask(final Talk.Question q, final Talk.Ear ear) {
        final int n;
        final String owner = owner();
        synchronized (this) { n = ++turn; this.ear = ear; asked = q.id; }
        Thread t = new Thread("ask") { @Override public void run() {
            String why = "", kind = "";
            try { if (!answer(q, ear, n, owner)) return; }
            catch (Account.Gone e) { why = e.getMessage(); kind = "out"; }
            catch (Account.Failed e) { why = plain(e); kind = kind(e); }
            catch (IOException e) { synchronized (Chat.this) { if (n != turn) return; } why = e.getMessage() != null && e.getMessage().startsWith(name) ? e.getMessage() : "The connection to " + name + " was lost. Try again"; }
            catch (RuntimeException e) { why = name + " said something that Emdillo does not understand. Try again"; }
            synchronized (Chat.this) { if (n == turn) Chat.this.ear = null; }
            ear.done(q.id, why, kind);
        } };
        t.setDaemon(true);
        t.start();
    }

    /** False if it was given up meanwhile. */
    private boolean answer(Talk.Question q, Talk.Ear ear, int n, String owner) throws IOException {
        String[] m = pick(known(owner), q.model);
        boolean all = q.all;
        List<String[]> input = new ArrayList<>();
        synchronized (this) {
            if (n != turn) return false;
            require(owner);
            if (!owner.equals(conversationOwner)) { open.clear(); conversationOwner = owner; }
            int size = q.text.length();
            for (String[] x : open) size += x[1].length();
            boolean lacks = !all && (!doc.equals(q.doc) || !with.equals(m[0]) || open.isEmpty() || size > MOST);
            if (all || lacks) open.clear();
            doc = q.doc; with = m[0];
            for (String[] x : open) input.add(x);
            all |= lacks;
        }
        if (all && !q.all) { ear.again(q.id); return false; }  // it has to be told everything
        String past = q.all ? past(q.doc, owner) : "", text = past.isEmpty() ? q.text : "What you two have said about this document before, in short:\n<before>\n" + past + "</before>\nThey come back to it with what they have marked now."
                + (q.kept == null ? "" : q.kept ? " They kept your last revision." : " They did not keep your last revision.") + "\n\n" + q.text;
        input.add(new String[]{"user", text});
        String reply = reply(q, m, input, ear, n, owner);
        synchronized (this) {
            if (reply == null || n != turn) return false;
            require(owner);
            open.add(new String[]{"user", text}); open.add(new String[]{"assistant", reply});
            if (!q.words.isEmpty()) keep(q.doc, q.words, reply, owner);  // here, so that signing out cannot come in between
        }
        return true;
    }

    private static IOException tooLong(String who) { return new IOException(who + " sent too much text. Try a smaller passage"); }

    /** Enforce the limit before readLine() can accumulate an unbounded line. */
    private static final class Events extends InputStreamReader {
        private int length;
        private final String who;
        Events(InputStream in, String who) { super(in, StandardCharsets.UTF_8); this.who = who; }

        @Override public int read(char[] b, int start, int count) throws IOException {
            int n = super.read(b, start, count);
            for (int i = start; i < start + n; i++) {
                if (b[i] == '\r' || b[i] == '\n') length = 0;
                else if (++length > MAX_EVENT) throw tooLong(who);
            }
            return n;
        }
    }

    /** Reads the answer as it comes. Null if it was given up. */
    final String stream(HttpURLConnection c, String body, int id, Talk.Ear ear, int n, String owner) throws IOException {
        require(owner);
        synchronized (this) { if (n != turn) return null; line = c; }
        try {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Accept", "text/event-stream");
            c.setRequestProperty("Accept-Encoding", "identity");
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(b.length);
            try (OutputStream o = c.getOutputStream()) { o.write(b); }
            well(c);
            StringBuilder all = new StringBuilder(), data = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new Events(c.getInputStream(), name))) {
                for (String l; (l = r.readLine()) != null; ) {
                    if (l.startsWith("data:")) {
                        if (l.length() > MAX_EVENT - data.length()) throw tooLong(name);
                        data.append(data.length() > 0 ? "\n" : "").append(l, l.startsWith("data: ") ? 6 : 5, l.length());
                        continue;
                    }
                    if (!l.isEmpty() || data.length() == 0) continue;
                    String s = data.toString();
                    data.setLength(0);
                    if (s.equals("[DONE]")) continue;
                    Map<String, Object> m = Json.read(s);
                    String piece = piece(m);
                    if (piece == END) return all.toString();
                    if (piece == null) continue;
                    synchronized (this) { if (n != turn) return null; }
                    require(owner);
                    if (piece.length() > MAX_ANSWER - all.length()) throw tooLong(name);
                    all.append(piece);
                    ear.hear(id, piece);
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

    private static String line1(String s) { s = s.replaceAll("\\s+", " ").trim(); return s.length() > 1500 ? Core.first(s, 1500) + "\u2026" : s; }
}
