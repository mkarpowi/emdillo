package io.github.mkarpowi.mdink;

import java.io.*;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Collator;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.regex.Pattern;

/** Everything Emdillo does, apart from Android itself: the open document, saving, the folder, what is remembered. */
final class Core {
    /** Files as Android gives them out: by an address, not by a path. */
    interface Disk {
        Info info(String id) throws IOException;
        /** At most limit bytes from the start; 0 means all. */
        byte[] read(String id, int limit) throws IOException;
        void write(String id, byte[] b) throws IOException;
        /** Can it still be opened tomorrow? */
        boolean lasting(String id);
        /** Called on the folder worker, only when the picker returns a new tree. */
        default String folderName(String id) { return ""; }
        /** Every file in a folder and in the folders inside it; the folders too, with a / at the end of their path. */
        List<Info> walk(String folder) throws IOException;
        /** A new file or folder. In: the address of the folder it goes to, or nothing for the open folder itself. It may get another name than asked for. */
        Info make(String folder, String in, String name, boolean dir) throws IOException;
        Info rename(String id, String name) throws IOException;
        void delete(String id) throws IOException;
    }

    static final class Info {
        final String id, name, path; final long modified, size; final boolean writable;
        Info(String id, String name, String path, long modified, long size, boolean writable) {
            // State and recovery records use tabs and newlines as field separators.
            if (!id.equals(flat(id))) throw new IllegalArgumentException("Invalid document address");
            this.id = id; this.name = flat(name); this.path = path; this.modified = modified; this.size = size; this.writable = writable;
        }
    }

    /** Hears what happened, on any thread. */
    interface Out {
        void event(String name, String json);
        /** A document has another address from now on. */
        default void moved(String old, String now) { }
        /** A new document has this address: whatever had it before is not this one. */
        default void made(String id) { }
    }

    static final int LIMIT = 16 << 20;
    private static final String LOST = "unsaved:";
    private final File dir; private final Disk disk; private final Out out; private final Executor io, slow;
    private final Properties kept = new Properties();

    // the open document
    private Doc doc;
    private int turn;  // which one, of all that have been opened: the page says it with every change, so that words never end up in another document
    private Info at;
    private byte[] base = new byte[0];  // what the file held when it was last read or written
    private boolean dirty, restored;
    private String conflict;  // fingerprint of the external version the user was warned about
    private Map<String, BlockKey> keys = new HashMap<>();
    private int nextKey;

    // the folder
    private List<Info> notes = new ArrayList<>(), dirs = new ArrayList<>();
    private final Map<String, Info> byPath = new HashMap<>();
    private final Map<String, Title> titles = new HashMap<>();
    private boolean loaded;
    private int walks;
    private volatile int selection;  // changes only when a different tree is selected or access is revoked

    Core(File dir, Disk disk, Out out, Executor io, Executor slow) {
        this.dir = dir; this.disk = disk; this.out = out; this.io = io; this.slow = slow;
        for (String d : new String[]{"unsaved", "before", "deleted"}) new File(dir, d).mkdirs();
        older();
        try (Reader r = new InputStreamReader(new FileInputStream(new File(dir, "state")), StandardCharsets.UTF_8)) { kept.load(r); } catch (IOException | IllegalArgumentException e) { /* the first time */ }
    }

    /**
     * Android gives one file several addresses, and a text that is not saved belongs to the file. Up to 0.4.1 it was kept by the address: it moves to its new name here.
     * If there are two for one file, the later one is its text; the other stays where it is and is offered by itself.
     */
    private void older() {
        final File d = new File(dir, "unsaved");
        File[] all = d.listFiles();
        if (all == null) return;
        Arrays.sort(all, new Comparator<File>() { @Override public int compare(File a, File b) { return Long.compare(b.lastModified(), a.lastModified()); } });
        for (File u : all) {
            String h = u.getName();
            if (h.contains(".")) continue;
            String id = who(LOST + h)[1];
            File v = unsaved(id);
            if (u.equals(v) || v.exists() || !h.equals(hash(id))) continue;
            byte[] name = take(new File(u.getPath() + ".name")), was = take(new File(u.getPath() + ".base"));
            try {
                put(new File(v.getPath() + ".name"), name);
                if (was != null) put(new File(v.getPath() + ".base"), was);
                if (u.renameTo(v)) drop(u);
            } catch (IOException e) { /* it is still there under its old name */ }
        }
    }

    // ---- what is remembered

    // a lock of their own: the window asks for these, and must never wait for a long document
    String get(String k) { synchronized (kept) { return kept.getProperty(k, ""); } }

    void set(String k, String v) { synchronized (kept) { if (v == null || v.isEmpty()) kept.remove(k); else kept.setProperty(k, v); } }

    private boolean flushQueued;

    void flush() {
        synchronized (kept) {
            if (flushQueued) return;
            flushQueued = true;
        }
        io.execute(new Runnable() { @Override public void run() {
            Properties snapshot = new Properties();
            synchronized (kept) { snapshot.putAll(kept); flushQueued = false; }
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try {
                Writer w = new OutputStreamWriter(b, StandardCharsets.UTF_8); snapshot.store(w, null); w.flush();
                put(new File(dir, "state"), b.toByteArray());
            } catch (IOException e) { /* only comforts are lost */ }
        } });
    }

    private static void put(File f, byte[] b) throws IOException {
        File t = new File(f.getPath() + ".new");
        try (FileOutputStream o = new FileOutputStream(t)) { o.write(b); o.getFD().sync(); }
        if (!t.renameTo(f)) throw new IOException("cannot write " + f.getName());
    }

    private static byte[] take(File f) {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) { byte[] b = new byte[(int) r.length()]; r.readFully(b); return b; } catch (IOException e) { return null; }
    }

    static String hash(byte[] b) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(b);
            String hex = "0123456789abcdef";
            char[] chars = new char[digest.length * 2];
            for (int i = 0; i < digest.length; i++) {
                chars[2*i] = hex.charAt((digest[i] & 255) >>> 4);
                chars[2*i+1] = hex.charAt(digest[i] & 15);
            }
            return new String(chars);
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static String hash(String s) { return hash(s.getBytes(StandardCharsets.UTF_8)); }

    /** Recent documents, the latest first: address, name, title. */
    synchronized String recent() {
        List<Json.Raw> l = new ArrayList<>();
        for (String r : get("recent").split("\n")) {
            String[] f = r.split("\t", -1);
            if (f.length == 3) l.add(Json.raw(Json.list(Arrays.asList(f[0], f[1], f[2].isEmpty() ? "" : Markdown.inline(shortTitle(f[2]))))));
        }
        String[] lost = new File(dir, "unsaved").list();
        if (lost != null) for (String n : lost) {
            String h = n.replace(".name", "");
            String[] who = n.endsWith(".name") && new File(dir, "unsaved/" + h).exists() ? who(LOST + h) : null;
            if (who != null && (!h.equals(unsaved(who[1]).getName()) || !recently(who[1]))) l.add(0, Json.raw(Json.list(Arrays.asList(LOST + h, who[0], "Not saved yet"))));
        }
        return Json.list(l);
    }

    private boolean recently(String id) {
        for (String r : get("recent").split("\n")) if (one(r.split("\t", 2)[0]).equals(one(id))) return true;
        return false;
    }

    /** The name and the address of the file that an unsaved text belongs to. */
    private String[] who(String id) {
        byte[] b = take(new File(unsaved(id).getPath() + ".name"));
        String[] f = (b == null ? "note.md" : new String(b, StandardCharsets.UTF_8)).split("\n", -1);
        return new String[]{f[0].isEmpty() ? "note.md" : f[0], f.length > 1 && !f[1].isEmpty() ? f[1] : "?"};
    }

    private void remember(Info i, String title) {
        try { if (!disk.lasting(i.id)) return; }
        catch (RuntimeException e) { return; }  // a revoked grant only affects the recent list
        StringBuilder b = new StringBuilder(i.id + "\t" + flat(i.name) + "\t" + shortTitle(title));
        int n = 1;
        for (String r : get("recent").split("\n")) if (!r.isEmpty() && !r.startsWith(i.id + "\t") && n++ < 30) b.append('\n').append(r);
        set("recent", b.toString());
        set("last", i.id);
    }

    synchronized void forget(String id) {
        StringBuilder b = new StringBuilder();
        for (String r : get("recent").split("\n")) if (!r.isEmpty() && !r.startsWith(id + "\t")) b.append(b.length() > 0 ? "\n" : "").append(r);
        set("recent", b.toString());
        if (get("last").equals(id)) set("last", "");
    }

    private static String flat(String s) { return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' '); }

    // A heading may be the entire file. Bound only the labels cached for lists.
    private static String shortTitle(String s) {
        if (s.length() > 256) s = first(s, 256) + "…";
        return flat(s);
    }

    /** At most so many letters from the beginning, or from the end. An emoji is two of them, and half of one is no text: nobody can be sent it. */
    static String first(String s, int most) { return s.length() <= most ? s : s.substring(0, Character.isHighSurrogate(s.charAt(most - 1)) ? most - 1 : most); }
    static String last(String s, int most) { int i = s.length() - most; return i <= 0 ? s : s.substring(Character.isLowSurrogate(s.charAt(i)) ? i + 1 : i); }

    // ---- opening

    void open(String id) { open(id, false); }

    /** The page may select a displayed entry. It cannot supply an arbitrary provider address. */
    void openListed(String id) { open(id, false, true); }

    private boolean listed(String id) {
        if (id == null || id.isEmpty() || !flat(id).equals(id)) return false;
        if (id.startsWith(LOST)) {
            if (!id.matches("unsaved:(?:[0-9a-f]{32}|[0-9a-f]{40})")) return false;
            File u = unsaved(id);
            return u.isFile() && new File(u + ".name").isFile();
        }
        synchronized (this) {
            if (at != null && at.id.equals(id) || known(id) != null) return true;
            for (String line : get("recent").split("\n")) {
                String[] fields = line.split("\t", -1);
                if (fields.length == 3 && fields[0].equals(id)) return true;
            }
        }
        return false;
    }

    /** Quiet: when the last document is gone at the start, there is no need to complain. */
    void open(String id, boolean quiet) { open(id, quiet, false); }

    private void open(final String id, final boolean quiet, final boolean listedOnly) {
        io.execute(new Runnable() { @Override public void run() {
            if (listedOnly && !listed(id)) {
                out.event("problem", Json.quote("This note is no longer listed. Open it again with the file picker."));
                return;
            }
            String real = id.startsWith(LOST) ? who(id)[1] : id;
            if (!unsaved(real).equals(unsaved(id))) real = "?";  // the older of two texts: the file itself opens with the later one
            try {
                try { read(real); } catch (IOException | RuntimeException e) {
                    if (gone(e)) { forget(real); flush(); }
                    String lost = LOST + unsaved(id).getName();
                    if (!show(new Info(lost, "", null, 0, 0, false), null, true)) throw e;
                    if (!id.startsWith(LOST)) out.event("problem", Json.quote("This file cannot be reached: " + why(e) + ". Here is your text that was not saved; save it as a copy"));
                }
            } catch (IOException | RuntimeException e) {
                if (quiet && !has()) out.event("home", "null"); else out.event("problem", Json.quote("This file could not be opened: " + why(e)));
            }
        } });
    }

    private static boolean gone(Exception e) { return e instanceof FileNotFoundException || e instanceof SecurityException; }

    private void read(String id) throws IOException {
        if (id.equals("?")) throw new FileNotFoundException();
        Info i = disk.info(id);
        if (i.size > LIMIT) throw new IOException("it is larger than 16 MB");
        byte[] b = disk.read(id, 0);
        checkText(b);
        show(i, b, true, twin(i, b));
    }

    static String why(Exception e) {
        String m = e.getMessage();
        return e instanceof SecurityException ? "Android no longer allows it. Open it again from its folder" : e instanceof FileNotFoundException ? "it is no longer there" : m == null ? e.getClass().getSimpleName() : m;
    }

    private static Info at(Info i, String path) { return new Info(i.id, i.name, path, i.modified, i.size, i.writable); }

    /**
     * The open file's place in the open folder, so that its pictures and neighbours are known. The file itself stays the one that was opened:
     * another with the same name and the same words must never be written instead.
     */
    private Info twin(Info i, byte[] b) throws IOException {
        List<Info> all;
        synchronized (this) { if (byPath.isEmpty()) return null; all = new ArrayList<>(notes); }
        String key = document(i.id), whole = "/" + plain(i.id), top = "/" + get("folder.name") + "/";
        for (Info n : all) if (n.id.equals(i.id) || key != null && key.equals(document(n.id))) return n;
        for (Info n : all) if (b != null && n.name.equals(i.name) && n.size == b.length && whole.endsWith(top + n.path) && Arrays.equals(disk.read(n.id, 0), b)) return n;
        return null;
    }

    private static final Pattern DOCUMENT = Pattern.compile("content://([^/?#]+)/+(?:tree/+[^/?#]+/+)?document/+([^/?#]+)/*(?:[?#].*)?");

    /** Android gives one file several addresses: alone, or by way of a folder. Whose it is and its own number stay the same. */
    static String document(String id) {
        java.util.regex.Matcher m = DOCUMENT.matcher(id);
        return m.matches() ? m.group(1) + "\t" + plain(m.group(2)) : null;
    }

    private static String plain(String s) { try { return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8"); } catch (UnsupportedEncodingException | IllegalArgumentException e) { return s; } }

    /** Finish even edits made after the open was queued. Never replace the only copy of the user's text. */
    private boolean show(Info i, byte[] b, boolean restore) throws IOException {
        return show(i, b, restore, null);
    }

    private boolean show(Info i, byte[] b, boolean restore, Info location) throws IOException {
        File u = unsaved(i.id);
        for (;;) {
            Draft late;
            synchronized (this) {
                late = pending;
                if (late == null) {
                    if (draftFailed) {
                        out.event("problem", Json.quote("Your latest edits are only in memory. Save this note or a copy before switching."));
                        return false;
                    }
                    if (!restore) detach(u);
                    if (location != null) i = at(i, byPath.get(location.path) == location ? location.path : null);
                    if (!install(i, b, restore ? take(u) : null, u)) return false;
                    break;
                }
                // The file disappeared. Even an undo to its original text needs a safety copy.
                if (b == null && u.equals(unsaved(at.id))) { base = null; dirty = true; }
            }
            late.run();  // outside the lock, so the editor can keep working during fsync
        }
        out.event("opened", "null");
        if (b != null) flush();
        return true;
    }

    // Under the Core lock. With no file, only the draft can be opened, and it must be saved elsewhere.
    private boolean install(Info i, byte[] b, byte[] mine, File u) {
        byte[] original = b;
        if (b == null) {
            if (mine == null) return false;
            i = new Info(i.id, who(i.id)[0], null, 0, 0, false);
        } else if (mine != null && Arrays.equals(mine, b)) {
            drop(u); mine = null;
        } else if (mine != null) {
            byte[] was = take(new File(u.getPath() + ".base"));
            if (was == null || !new String(was, StandardCharsets.UTF_8).equals(hash(b))) original = null;
        }
        advance(); doc = new Doc(mine == null ? b : mine); at = i; base = original;
        dirty = mine != null; restored = dirty && b != null; conflict = null;
        resetBlocks();
        if (b != null) remember(i, Markdown.title(doc.text()));
        return true;
    }

    synchronized boolean has() { return doc != null; }

    synchronized String id() { return at == null ? "" : at.id; }

    synchronized int turn() { return turn; }
    synchronized String id(int n) { return n == turn && at != null ? at.id : null; }
    synchronized String talkId(int n) { return doc == null || doc.foreign ? null : id(n); }

    synchronized void close() { advance(); doc = null; at = null; base = null; dirty = false; conflict = null; resetBlocks(); set("last", ""); }

    // ---- the page

    synchronized String page() { return page(false); }

    /** Only the previous render can be reused. Duplicate blocks each need their own element. */
    private static final class BlockKey {
        final int id, sent;
        int count;
        BlockKey(int id, int sent) { this.id = id; this.sent = sent; }
    }

    // Keep only the most recent block positions and headings. HTML is still sent just once per block.
    private Layout layout;

    private final class Layout implements Markdown.Links {
        final String here = at.path == null ? null : up(at.path);
        boolean pictures, math, code;
        int words;
        Json.Raw blocks, heads;
        String title;

        @Override public String picture(String src) {
            pictures = true;
            String x = here == null ? null : resolve(here, src);
            return x == null || !byPath.containsKey(x) ? null : "/doc/" + encode(x);
        }
    }

    private void picturesChanged() { if (layout != null && layout.pictures) layout = null; }
    private void resetBlocks() { layout = null; keys.clear(); nextKey = 0; }

    /** All that is on the page now; the HTML only of what the page has not had before, unless it starts afresh. */
    synchronized String page(boolean fresh1) {
        if (doc == null) return "null";
        if (fresh1) resetBlocks();
        Json.Raw html = layout == null ? render() : Json.raw("{}");
        int k = place();
        return Json.of("turn", turn, "blocks", layout.blocks, "html", html, "heads", layout.heads, "title", layout.title, "name", at.name, "path", at.path == null ? "" : at.path,
                "words", layout.words, "lines", doc.size(), "dirty", dirty, "undo", doc.can(true), "redo", doc.can(false), "math", layout.math, "code", layout.code, "can", at.writable && !doc.foreign, "foreign", doc.foreign, "restored", restored,
                "prev", near(k < 0 ? -1 : k - 1), "next", near(k < 0 ? -1 : k + 1), "at", number(get("at." + hash(at.id))), "id", at.id);
    }

    private Json.Raw render() {
        Layout result = new Layout();
        Markdown.Page p = Markdown.page(doc.text(), result);
        StringBuilder blocks = new StringBuilder("["), heads = new StringBuilder("[");
        StringBuilder fresh = new StringBuilder("{");
        Map<String, BlockKey> current = new HashMap<>();
        for (Markdown.Block b : p.blocks) {
            String full = b.kind + b.html;  // with the lines of its tasks: when they move, it is a new piece
            BlockKey k = current.get(full);
            if (k == null) {
                BlockKey old = keys.get(full);
                k = old == null ? new BlockKey(nextKey++, 0) : new BlockKey(old.id, old.count);
                current.put(full, k);
            }
            int n = k.count++;
            String key = n == 0 ? Integer.toString(k.id) : k.id + "." + n;
            String quoted = Json.quote(key);
            if (blocks.length() > 1) blocks.append(',');
            blocks.append('[').append(quoted).append(',').append(b.start).append(',').append(b.end).append(',').append(Json.quote(b.kind)).append(']');
            if (n >= k.sent) fresh.append(fresh.length() > 1 ? "," : "").append(quoted).append(':').append(Json.quote(b.html));
        }
        keys = current;
        for (Markdown.Head h : p.heads) {
            if (heads.length() > 1) heads.append(',');
            heads.append('[').append(h.level).append(',').append(h.line).append(',').append(Json.quote(h.id)).append(',').append(Json.quote(h.html)).append(']');
        }
        result.blocks = Json.raw(blocks.append(']').toString());
        result.heads = Json.raw(heads.append(']').toString());
        result.title = p.title; result.math = p.math; result.code = p.code; result.words = doc.words();
        layout = result;
        return Json.raw(fresh.append('}').toString());
    }

    private static int number(String s) { try { return Integer.parseInt(s); } catch (NumberFormatException e) { return 0; } }

    private int place() { for (int i = 0; i < notes.size(); i++) if (notes.get(i).id.equals(at.id) || notes.get(i).path.equals(at.path)) return i; return -1; }

    /** Only what the folder adds to the open document. */
    synchronized String around() {
        if (doc == null) return "null";
        int k = place();
        return Json.of("turn", turn, "dirty", dirty, "path", at.path == null ? "" : at.path, "prev", near(k < 0 ? -1 : k - 1), "next", near(k < 0 ? -1 : k + 1));
    }

    private Json.Raw near(int i) {
        if (i < 0 || i >= notes.size()) return Json.raw("null");
        Info n = notes.get(i);
        return Json.raw(Json.list(Arrays.asList(n.id, label(n))));
    }

    /** A title is parsed at most once while its file stays in the folder. Only the source goes to disk. */
    private static final class Title {
        final String text;
        String html;
        Title(String text) { this.text = shortTitle(text); }
    }

    private static String version(Info i) { return i.id + "\t" + i.modified + "\t" + i.size; }

    private String label(Info n) {
        Title t = titles.get(version(n));
        if (t == null || t.text.isEmpty()) return Markdown.escape(EXTENSION.matcher(n.name).replaceFirst(""));
        if (t.html == null) t.html = Markdown.inline(t.text);
        return t.html;
    }

    synchronized void seen(int line) { if (at != null) set("at." + hash(at.id), line > 0 ? "" + line : ""); }

    synchronized String source(int a, int z) { return doc == null ? "" : doc.source(a, z < 0 ? doc.size() - 1 : z); }
    synchronized String source(int n, int a, int z) { return n == turn && doc != null ? source(a, z) : null; }

    synchronized String edit(int a, int z, String old, String text) {
        if (doc == null || doc.foreign) return no("This file can only be read");
        if (text.indexOf(0) >= 0) return no("Text cannot contain a null character");
        if (z < 0) z = doc.size() - 1;
        if (!doc.replace(a, z, old, text)) return no("This piece has changed meanwhile. Your words are still here: copy them before you leave it");
        changed();
        return page();
    }

    synchronized String insert(int after, String text) {
        if (doc == null || doc.foreign) return no("This file can only be read");
        // The page uses -1 to prepend and the line count to append.
        if (after < -1 || after > doc.size()) return no("This insertion point has moved");
        if (text.indexOf(0) >= 0) return no("Text cannot contain a null character");
        int line = doc.insert(after, text);
        changed();
        return page().replaceFirst("^\\{", "{\"line\":" + line + ",");
    }

    synchronized String tick(int line) {
        if (doc == null || doc.foreign || !doc.tick(line)) return no("This task has just moved; try again");
        changed();
        return page();
    }

    synchronized String step(boolean back) {
        int line = doc == null ? -1 : doc.step(back);
        if (line < 0) return no(back ? "Nothing to undo" : "Nothing to redo");
        changed();
        return page().replaceFirst("^\\{", "{\"line\":" + line + ",");
    }

    // the same for the page, which may still show the document before this one
    synchronized String edit(int n, int a, int z, String old, String text) { return n == turn ? edit(a, z, old, text) : no(OTHER); }
    synchronized String insert(int n, int after, String text) { return n == turn ? insert(after, text) : no(OTHER); }
    synchronized String tick(int n, int line) { return n == turn ? tick(line) : no(OTHER); }
    synchronized String step(int n, boolean back) { return n == turn ? step(back) : no(OTHER); }
    private static final String OTHER = "Another document is just being opened";

    private static String no(String why) { return Json.of("no", why); }

    // ---- for talking about the text

    /** Whole pieces of the document, or all of it, as they stood at one moment. */
    static final class Passage {
        int turn, a, z; boolean whole; String id, text, title, all, before, after; List<Markdown.Block> blocks = new ArrayList<>();
    }

    synchronized Passage passage(int n, int a, int z) { return n == turn ? passage(a, z) : null; }

    /** The pieces that lines a to z touch; everything if a is below 0. Null if there is nothing that could be changed. */
    synchronized Passage passage(int a, int z) {
        if (doc == null || doc.foreign) return null;
        Passage p = new Passage();
        p.turn = turn; p.all = doc.source(0, doc.size() - 1); p.id = at.id; p.whole = a < 0;
        List<Markdown.Block> all = Markdown.page(p.all, Markdown.Links.NONE).blocks;
        p.a = a < 0 ? 0 : Math.min(a, doc.size() - 1); p.z = a < 0 ? doc.size() - 1 : Math.max(p.a, Math.min(z, doc.size() - 1));
        for (Markdown.Block b : all) if (b.start <= p.z && b.end >= p.a) { p.a = Math.min(p.a, b.start); p.z = Math.max(p.z, b.end); }
        for (Markdown.Block b : all) if (b.start <= p.z && b.end >= p.a) p.blocks.add(b);
        p.text = doc.source(p.a, p.z);
        p.title = Markdown.title(p.all); if (p.title.isEmpty()) p.title = at.name;
        p.before = p.a == 0 ? "" : last(doc.source(Math.max(0, p.a - 60), p.a - 1), 1500);
        p.after = p.z == doc.size() - 1 ? "" : first(doc.source(p.z + 1, Math.min(doc.size() - 1, p.z + 40)), 1000);
        return p;
    }

    /** The same passage in the document of now, where it stood or in the one other place that reads like it; or null. */
    synchronized Passage find(Passage p) {
        if (doc == null || !at.id.equals(p.id)) return null;
        int n = p.z - p.a, a = -1;
        if (p.whole) a = n == doc.size() - 1 && doc.source(0, n).equals(p.text) ? 0 : -1;
        else if (doc.source(p.a, p.z).equals(p.text) && p.z < doc.size()) a = p.a;
        else if (!p.blocks.isEmpty()) {
            String start = first(p.text);
            for (int i = 0; i + n < doc.size(); i++) if (doc.source(i, i).equals(start) && doc.source(i, i + n).equals(p.text)) { if (a >= 0) return null; a = i; }
        }
        if (a < 0) return null;
        Passage q = passage(p.whole ? -1 : a, a + n);
        return q != null && q.a == a && q.z == a + n ? q : null;
    }

    private static String first(String s) { int i = s.indexOf('\n'); return i < 0 ? s : s.substring(0, i); }

    /** Puts what has been agreed in the passage's place, as one step that can be undone. */
    synchronized String keep(Passage p, String text) {
        if (text.indexOf(0) >= 0) return no("Text cannot contain a null character");
        Passage q = find(p);
        if (q == null || !doc.put(q.a, q.z, q.text, text)) return no("This passage was changed by something else meanwhile, so the new text does not fit any more");
        changed();
        return page();
    }

    // ---- saving

    /** Where the text of a document waits that is not saved yet: one place, whichever of its addresses it was opened with. */
    private File unsaved(String id) { return new File(dir, "unsaved/" + (id.startsWith(LOST) ? id.substring(LOST.length()).replaceAll("[^0-9a-f]", "") : hash(one(id)))); }

    // A provider can reuse a deleted document's address. Keep its draft separately in Recent.
    private static void detach(File u) throws IOException {
        if (!u.isFile()) return;
        File copy = new File(u.getParentFile(), UUID.randomUUID().toString().replace("-", ""));
        byte[] name = take(new File(u + ".name"));
        put(new File(copy + ".name"), name == null ? "note.md".getBytes(StandardCharsets.UTF_8) : name);
        if (!u.renameTo(copy)) { drop(copy); throw new IOException("the previous draft could not be kept separately"); }
        drop(u);
    }

    /** The same for every address of one file. */
    private static String one(String id) { String d = document(id); return d == null ? id : d; }

    /** Name and base normally stay unchanged through many autosaves. Avoid syncing both files on every edit. */
    private static void metadata(File u, String suffix, String value) throws IOException {
        File f = new File(u.getPath() + suffix);
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (!Arrays.equals(take(f), bytes)) put(f, bytes);
    }

    private static void checkSize(byte[] b) throws IOException {
        if (b.length > LIMIT) throw new IOException("the text exceeds the 16 MB limit");
    }

    private static void checkText(byte[] b) throws IOException {
        checkSize(b);
        for (byte c : b) if (c == 0) throw new IOException("it is not a text file");
    }

    // At most one waiting write per open document. Keep its original place in the serial I/O queue.
    private Draft pending;
    private boolean draftFailed;

    private void changed() {
        layout = null;
        edits++;
        restored = false;
        boolean queue = pending == null;
        if (queue) pending = new Draft();
        pending.text = doc.bytes();
        dirty = base == null || !Arrays.equals(pending.text, base);
        if (queue) io.execute(pending);
    }

    private byte[] currentBytes() { return pending == null ? doc.bytes() : pending.text; }

    // On the I/O thread, finish a late edit outside the lock before another queued open or copy can read it.
    private Draft advance() {
        layout = null;
        draftFailed = false;
        Draft previous = pending;
        if (previous != null) previous.freeze();
        turn++;
        return previous;
    }

    private final class Draft implements Runnable {
        byte[] text, from;
        Info to;
        int owner;

        // Resolve the destination after any rename or save, before the next document takes its place.
        void freeze() { owner = turn; to = at; from = base; pending = null; }

        @Override public void run() {
            byte[] b, original;
            synchronized (Core.this) {
                if (text == null) return;  // already written when switching documents
                if (pending == this) freeze();
                b = text; original = from; text = from = null;
            }
            File u = unsaved(to.id);
            try {
                if (Arrays.equals(b, original)) drop(u);
                else {
                    metadata(u, ".base", original == null ? "?" : hash(original));
                    if (!to.id.startsWith(LOST)) metadata(u, ".name", flat(to.name) + "\n" + to.id);
                    put(u, b);
                }
                synchronized (Core.this) { if (turn == owner) draftFailed = false; }
            } catch (IOException | SecurityException e) {
                synchronized (Core.this) { if (turn == owner) draftFailed = true; }
                out.event("problem", Json.quote("No safety copy could be kept: " + why(e)));
            }
        }
    }

    private static void drop(File u) { u.delete(); new File(u.getPath() + ".base").delete(); new File(u.getPath() + ".name").delete(); }

    synchronized void save(boolean sure) { save(turn, sure); }

    /** A confirmation covers only the document and the external version that prompted it. */
    void save(final int requested, boolean sure) {
        final String approved;
        synchronized (this) { approved = sure ? conflict : null; }
        io.execute(new Runnable() { @Override public void run() {
            byte[] mine, was; Info i; int revision;
            boolean began = false;
            synchronized (Core.this) {
                if (requested != turn || doc == null) return;
                i = dirty ? null : at;
            }
            if (i != null) try { disk.read(i.id, 1); } catch (IOException | RuntimeException e) {
                if (gone(e)) synchronized (Core.this) { if (doc != null && at.id.equals(i.id) && !dirty) { base = null; changed(); } }  // something has deleted it: what is on the page is all there is
            }
            synchronized (Core.this) {
                if (requested != turn || doc == null) return;
                if (!dirty) { out.event("saved", "null"); return; }
                if (!at.writable) { out.event("copy", Json.quote(at.name)); return; }
                mine = currentBytes(); was = base; i = at; revision = edits;
            }
            try {
                checkText(mine);  // refuse before truncating a file we could not read back
                byte[] now = disk.read(i.id, 0);
                if (!Arrays.equals(now, mine)) {
                    if (!Arrays.equals(now, was)) {
                        String version = hash(now);
                        if (!version.equals(approved)) {
                            synchronized (Core.this) { conflict = version; }
                            out.event("conflict", "null");
                            return;
                        }
                    }
                    put(new File(dir, "before/" + hash(i.id)), now);
                    began = true;
                    disk.write(i.id, mine);
                    if (!Arrays.equals(disk.read(i.id, 0), mine)) throw new IOException("the file does not read back as it was written");
                }
                wrote(i, mine, revision);
            } catch (IOException | RuntimeException e) {
                if (began) try {  // allow a retry after a truncated write, but never silently adopt another writer's text
                    byte[] left = disk.read(i.id, 0);
                    if (left.length < mine.length && Arrays.equals(left, 0, left.length, mine, 0, left.length)) {
                        File u = unsaved(i.id);
                        synchronized (Core.this) { if (requested == turn) base = left; }
                        if (u.exists()) put(new File(u.getPath() + ".base"), hash(left).getBytes(StandardCharsets.UTF_8));
                    }
                } catch (IOException | RuntimeException x) { /* it cannot even be read */ }
                if (gone(e)) out.event("copy", Json.quote(i.name));
                else {
                    boolean kept;
                    synchronized (Core.this) { kept = !draftFailed && pending == null; }
                    out.event("problem", Json.quote("Not saved: " + why(e) + (kept ? ". Your changes are kept inside Emdillo" : ". Your latest edits may only be in memory. Save a copy before leaving.")));
                }
            }
        } });
    }

    private void wrote(Info i, byte[] mine, int revision) throws IOException {
        Info n = disk.info(i.id);
        synchronized (this) {
            if (at == null || !at.id.equals(i.id)) return;
            base = mine; at = new Info(at.id, at.name, at.path, n.modified, n.size, at.writable);
            dirty = edits != revision && !Arrays.equals(currentBytes(), mine); restored = false; conflict = null; renew();
            if (!dirty) { draftFailed = false; drop(unsaved(i.id)); }
        }
        out.event("saved", "null");
    }

    /** The list says at once when the open document was changed, and what it is called now. */
    private void renew() {
        Info o = at.path == null ? null : byPath.get(at.path);
        int k = o == null || !one(o.id).equals(one(at.id)) ? -1 : notes.indexOf(o);
        if (k < 0) return;
        Info n = new Info(o.id, o.name, o.path, at.modified, at.size, o.writable);
        notes = new ArrayList<>(notes); notes.set(k, n); byPath.put(n.path, n);
        titles.remove(version(o)); titles.put(version(n), new Title(Markdown.title(doc.text())));
        forgetText(o.id);
    }

    // A create result must be a new, empty document. A provider's reported size can be missing or stale.
    private void requireEmpty(String id) throws IOException {
        if (disk.read(id, 1).length != 0) throw new IOException("the destination already contains data. Choose a new file");
    }

    void createFromPicker(String id, String from) {
        if (from.isEmpty()) openNew(id, true); else saveCopy(id, from, true);
    }

    /** A document goes on as another file. From: the document it was asked for, open or not. */
    void saveAs(String id, String from) { saveCopy(id, from, false); }

    private void saveCopy(final String id, final String from, final boolean created) {
        io.execute(new Runnable() { @Override public void run() {
            try {
                if (one(id).equals(one(from))) throw new IOException("choose a different file for the copy");
                Doc d = null; byte[] mine = null;
                synchronized (Core.this) { if (doc != null && at.id.equals(from)) { d = doc; mine = currentBytes(); } }
                if (mine == null) mine = take(unsaved(from));  // Android has closed the app in between
                if (mine == null) mine = disk.read(from, 0);
                checkText(mine);
                if (created) requireEmpty(id);
                disk.write(id, mine);
                if (!Arrays.equals(disk.read(id, 0), mine)) throw new IOException("the file does not read back as it was written");
                Info n = disk.info(id);
                if (!unsaved(id).equals(unsaved(from))) detach(unsaved(id));
                out.made(id);
                drop(unsaved(from));
                boolean on;
                synchronized (Core.this) {
                    on = d != null && doc == d;
                    if (on) {  // what was typed meanwhile, and what can be undone, go along
                        String place = get("at." + hash(from));
                        at = n; base = mine; restored = false; conflict = null; resetBlocks();
                        set("at." + hash(id), place);
                        remember(n, Markdown.title(doc.text()));
                        changed();
                    }
                }
                if (on) { out.event("opened", "null"); flush(); } else show(n, mine, false);
                adopt();
            } catch (IOException | RuntimeException e) { out.event("problem", Json.quote("Not saved: " + why(e))); }
        } });
    }

    void fresh(String id) { openNew(id, false); }

    private void openNew(final String id, final boolean created) {
        io.execute(new Runnable() { @Override public void run() {
            try {
                Info n = disk.info(id);
                if (created) requireEmpty(id);
                byte[] bytes = created ? new byte[0] : disk.read(id, 0);
                checkText(bytes);
                out.made(id); show(n, bytes, false);
            } catch (IOException | RuntimeException e) { out.event("problem", Json.quote("The new file could not be opened: " + why(e))); }
        } });
    }

    synchronized void reload() { reload(turn); }

    /** Discard only the edits that were present when the user chose to reload. */
    void reload(final int requested) {
        final int revision;
        synchronized (this) { revision = edits; }
        io.execute(new Runnable() { @Override public void run() {
            Info i;
            synchronized (Core.this) { if (requested != turn || at == null) return; i = at; }
            try {
                byte[] now = disk.read(i.id, 0);
                checkText(now);
                Info n = disk.info(i.id);
                synchronized (Core.this) {
                    if (requested != turn) return;
                    if (revision != edits) { out.event("problem", Json.quote("The text changed while reloading. Your changes are still here.")); return; }
                    if (dirty) put(new File(dir, "before/" + hash(i.id) + ".mine"), currentBytes());
                    draftFailed = false;
                    drop(unsaved(i.id));
                    show(new Info(i.id, i.name, at.path, n.modified, n.size, i.writable), now, false);
                }
            } catch (IOException | RuntimeException e) { out.event("problem", Json.quote("This file could not be read: " + why(e))); }
        } });
    }

    /** Has another program changed the file? Then the page follows, or, with unsaved changes here, it says so once. */
    void check() {
        if (System.nanoTime() < rest || !checking.compareAndSet(false, true)) return;  // one at a time, and a slow file is asked less often
        io.execute(new Runnable() { @Override public void run() {
            long t = System.nanoTime();
            try { look(); } finally { rest = System.nanoTime() + 10 * (System.nanoTime() - t); checking.set(false); }
        } });
    }

    private final java.util.concurrent.atomic.AtomicBoolean checking = new java.util.concurrent.atomic.AtomicBoolean();
    volatile long rest = Long.MIN_VALUE;
    private int edits;

    private void look() {
        Info i;
        Draft previous;
        synchronized (Core.this) { if (at == null) return; i = at; }
        try {
            Info n = disk.info(i.id);
            if (n.modified == i.modified && n.size == i.size && (n.modified != 0 || n.size > 1 << 20)) return;  // no time given: compare
            byte[] now = disk.read(i.id, 0);
            checkText(now);
            synchronized (Core.this) {
                if (at == null || !at.id.equals(i.id)) return;
                if (base != null && Arrays.equals(now, base)) { conflict = null; at = new Info(i.id, i.name, at.path, n.modified, n.size, i.writable); return; }
                if (dirty) {
                    String version = hash(now);
                    if (!version.equals(conflict)) { conflict = version; out.event("conflict", "null"); }
                    return;
                }
                previous = advance(); conflict = null;
                doc = new Doc(now); base = now; at = new Info(i.id, i.name, at.path, n.modified, n.size, i.writable); renew();
            }
            if (previous != null) previous.run();
            out.event("followed", "null");
        } catch (IOException | RuntimeException e) { /* gone for a moment, or for good: the text stays on the page */ }
    }

    // ---- the folder

    // Drop all folder-derived references together. A separately opened note and its edits remain available.
    private void clearFolder() {
        selection++;
        offeredKey = offeredTree = null;
        notes = new ArrayList<>(); dirs = new ArrayList<>(); byPath.clear();
        titles.clear(); texts.clear(); held = 0;
        picturesChanged();
        if (at != null) at = at(at, null);
    }

    void folder(final String id, final String name) {
        final int walk;
        final boolean first;
        synchronized (this) {
            walk = ++walks;
            first = byPath.isEmpty() || !get("folder").equals(id);
            if (!get("folder").equals(id)) clearFolder();
            set("folder", id); set("folder.name", name == null ? "Selected folder" : flat(name));
        }
        slow.execute(new Runnable() { @Override public void run() {
            try {
                synchronized (Core.this) { if (walk != walks) return; }
                if (name == null) {
                    String label = disk.folderName(id);
                    synchronized (Core.this) {
                        if (walk != walks) return;
                        if (label != null && !label.isEmpty()) set("folder.name", flat(label));
                    }
                    flush();
                }
                load();
                boolean same;
                List<Info> all = disk.walk(id), md = new ArrayList<>(), in = new ArrayList<>();
                Set<String> current = new HashSet<>();
                for (Info i : all) if (i.path.endsWith("/")) in.add(i); else if (EXTENSION.matcher(i.name).find()) {
                    md.add(i);
                    current.add(version(i));
                }
                Comparator<Info> by = order(); Collections.sort(md, by); Collections.sort(in, by);
                synchronized (Core.this) {
                    if (walk != walks) return;
                    same = same(notes, md) && same(dirs, in) && all.size() == byPath.size();
                    titles.keySet().retainAll(current);
                    notes = md; dirs = in; byPath.clear(); picturesChanged();
                    for (Info i : all) byPath.put(i.path, i);
                }
                if (!same || first || md.isEmpty()) { adopt(); out.event("files", "null"); }
                int n = 0, last = 0, update = 60;
                for (Info i : md) {
                    String k = version(i);
                    synchronized (Core.this) { if (walk != walks) return; if (titles.containsKey(k)) continue; }
                    String t = "";
                    try {
                        byte[] prefix = whole(disk.read(i.id, 8192));
                        checkText(prefix);
                        t = Markdown.title(Doc.decode(prefix));
                    } catch (IOException | RuntimeException e) { /* retry on the next walk */ continue; }
                    synchronized (Core.this) {
                        if (walk != walks) return;
                        if (byPath.get(i.path) != i) continue;
                        titles.put(k, new Title(t));
                    }
                    // Each notification redraws the entire folder, so batch more as it fills up.
                    if (++n == update) { out.event("files", "null"); last = n; update *= 2; }
                }
                if (n > 0) {
                    if (n != last) out.event("files", "null");
                    try { store(md); } catch (IOException e) { /* they are read again next time */ }
                }
            } catch (IOException | RuntimeException e) {
                synchronized (Core.this) {
                    if (walk != walks) return;
                    if (e instanceof SecurityException) {
                        clearFolder(); set("folder", ""); set("folder.name", "");
                        new File(dir, "titles").delete();
                        flush(); out.event("files", "null");
                    }
                }
                out.event("problem", Json.quote("The folder could not be read: " + why(e)));
            }
        } });
    }

    private static boolean same(List<Info> a, List<Info> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Info x = a.get(i), y = b.get(i);
            if (!x.id.equals(y.id) || !x.path.equals(y.path) || x.modified != y.modified || x.size != y.size) return false;
        }
        return true;
    }

    /** The open document may turn out to be one of the folder's. */
    private void adopt() {
        io.execute(new Runnable() { @Override public void run() {
            Info i; byte[] b;
            synchronized (Core.this) { if (at == null || at.path != null) return; i = at; b = base; }
            try {
                Info t = twin(i, b);
                if (t == null) return;
                synchronized (Core.this) { if (at == null || !at.id.equals(i.id) || byPath.get(t.path) != t) return; at = at(at, t.path); picturesChanged(); }
                out.event("files", "null");
            } catch (IOException | RuntimeException e) { /* it stays as it is */ }
        } });
    }

    /** The start of a file may end inside a letter: that letter is left out. */
    static byte[] whole(byte[] b) {
        int i = b.length - 1;
        while (i > 0 && i > b.length - 4 && (b[i] & 0xC0) == 0x80) i--;
        int c = i < 0 ? 0 : b[i] & 255, need = c >= 0xF0 ? 4 : c >= 0xE0 ? 3 : c >= 0xC0 ? 2 : 1;
        return need > b.length - i && need > 1 ? Arrays.copyOf(b, i) : b;
    }

    private void load() {
        if (loaded) return;  // the slow executor loads the on-disk index only at startup
        loaded = true;
        byte[] b = take(new File(dir, "titles"));
        if (b == null) return;
        synchronized (this) {
            if (!titles.isEmpty()) return;
            for (String l : new String(b, StandardCharsets.UTF_8).split("\n")) { int k = l.lastIndexOf('\t'); if (k > 0) titles.put(l.substring(0, k), new Title(l.substring(k + 1))); }
        }
    }

    private void store(List<Info> md) throws IOException {
        StringBuilder b = new StringBuilder();
        synchronized (this) { for (Info i : md) { String k = version(i); Title t = titles.get(k); if (t != null) b.append(k).append('\t').append(t.text).append('\n'); } }
        put(new File(dir, "titles"), b.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** The folder's name, the paths of the folders in it, and for every note its address, path, title and when it was changed. */
    synchronized String files() {
        List<Json.Raw> l = new ArrayList<>();
        List<String> d = new ArrayList<>();
        for (Info i : notes) l.add(Json.raw(Json.list(Arrays.asList(i.id, i.path, label(i), i.modified))));
        Set<String> full = new HashSet<>(), noted = new HashSet<>();
        for (String p : byPath.keySet()) if (!p.endsWith("/")) for (String u = up(p); !u.isEmpty() && full.add(u); ) u = up(u);
        for (Info i : notes) for (String u = up(i.path); !u.isEmpty() && noted.add(u); ) u = up(u);
        for (Info i : dirs) if (noted.contains(i.path) || !full.contains(i.path)) d.add(i.path);  // one with only pictures in it is of no use here
        return Json.of("name", get("folder.name"), "files", Json.raw(Json.list(l)), "dirs", Json.raw(Json.list(d)));
    }

    // ---- making, renaming and deleting, one after the other with saving

    private static final Pattern EXTENSION = Pattern.compile("(?i)\\.(md|markdown|mdown|mkd)$");

    /** What a file can be called everywhere. */
    static String clean(String s) {
        s = s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]+", " ").replaceAll("\\s+", " ").trim().replaceAll("^\\.+|[. ]+$", "").trim();
        return s.length() > 120 ? s.substring(0, 120).trim() : s;
    }

    private static String up(String path) { return path.substring(0, path.lastIndexOf('/', path.length() - 2) + 1); }

    private boolean taken(String path, String but) {
        for (String p : byPath.keySet()) if ((p.endsWith("/") ? p.substring(0, p.length() - 1) : p).equalsIgnoreCase(path) && !p.equals(but)) return true;
        return false;
    }

    private Info known(String id) { for (Info i : notes) if (i.id.equals(id)) return i; return null; }

    private void put(Info i) {
        picturesChanged();
        forgetText(i.id);
        List<Info> l = new ArrayList<>(i.path.endsWith("/") ? dirs : notes);
        l.add(i); Collections.sort(l, order());
        if (i.path.endsWith("/")) dirs = l; else notes = l;
        byPath.put(i.path, i);
    }

    private void take(Info i) {
        picturesChanged();
        forgetText(i.id);
        titles.remove(version(i));
        notes = new ArrayList<>(notes); notes.remove(i); byPath.remove(i.path);
    }

    /** The list is right at once; then the folder is read again, in case something else happened in it. */
    private synchronized void again(int request) {
        if (selection != request) return;
        out.event("files", "null");
        String f = get("folder");
        if (!f.isEmpty()) folder(f, get("folder.name"));
    }

    /** A new note, or a new folder, in the folder with this path; nothing means the open folder itself. */
    void make(final String in, final String wish, final boolean dir) {
        final int request = selection;
        io.execute(new Runnable() { @Override public void run() {
            try {
                String tree, name = clean(wish), to = "";
                synchronized (Core.this) {
                    tree = get("folder");
                    if (request != selection || tree.isEmpty()) throw new FileNotFoundException();
                    if (!in.isEmpty()) { Info d = byPath.get(in); if (d == null || !in.endsWith("/")) throw new FileNotFoundException(); to = d.id; }
                    if (!dir) name = EXTENSION.matcher(name).replaceFirst("");
                    if (name.isEmpty()) { String n = dir ? "New folder" : "Untitled"; name = n; for (int k = 2; taken(in + name + (dir ? "" : ".md"), ""); k++) name = n + " " + k; }
                    if (!dir) name += ".md";
                    if (taken(in + name, "")) { out.event("problem", Json.quote("“" + name + "” is there already")); return; }
                }
                Info n = disk.make(tree, to, name, dir);
                n = at(n, in + n.name + (dir ? "/" : ""));
                if (!dir) requireEmpty(n.id);
                synchronized (Core.this) { if (request != selection) return; put(n); }
                if (!dir) { out.made(n.id); show(n, new byte[0], false, n); }
                out.event("made", Json.quote(n.path));
                again(request);
            } catch (IOException | RuntimeException e) { out.event("problem", Json.quote("It could not be made here: " + why(e))); }
        } });
    }

    /** Another name for a note, in the same folder. What is remembered about it goes along. */
    void rename(final String id, final String wish) {
        final int request = selection;
        io.execute(new Runnable() { @Override public void run() {
            try {
                Info i;
                String name = clean(wish), path;
                Title title;
                synchronized (Core.this) {
                    i = known(id);
                    if (request != selection || i == null) throw new FileNotFoundException();
                    if (name.isEmpty()) return;
                    if (!EXTENSION.matcher(name).find()) name += i.name.substring(i.name.lastIndexOf('.'));
                    path = up(i.path);
                    if (name.equals(i.name)) return;
                    if (taken(path + name, i.path)) { out.event("problem", Json.quote("“" + name + "” is there already")); return; }
                    title = titles.get(version(i));
                }
                Info n = disk.rename(id, name);
                n = at(n, path + n.name);
                if (!one(id).equals(one(n.id))) detach(unsaved(n.id));
                List<String> old = new ArrayList<>(Collections.singletonList(id));
                synchronized (Core.this) {
                    if (request == selection) {
                        take(i); put(n);
                        if (title != null) titles.put(version(n), title);
                    } else n = at(n, null);
                    if (at != null && one(at.id).equals(one(id))) { if (!at.id.equals(id)) old.add(at.id); at = n; } else if (request == selection && at != null && i.path.equals(at.path)) at = at(at, null);  // it may have been opened alone, by another address
                    for (String o : old) if (!o.equals(n.id)) carry(o, n);
                }
                // Clear any previous occupant once, before moving either address of the note.
                if (!old.contains(n.id)) out.made(n.id);
                for (String o : old) if (!o.equals(n.id)) out.moved(o, n.id);
                out.event("renamed", Json.quote(n.name));
                again(request); flush();
            } catch (IOException | RuntimeException e) { out.event("problem", Json.quote("It could not be renamed: " + why(e))); }
        } });
    }

    /** The place where one was reading, the recent files, the text that is not saved yet and the version before. */
    private void carry(String old, Info n) throws IOException {
        String place = get("at." + hash(old));
        if (!place.isEmpty()) { set("at." + hash(n.id), place); set("at." + hash(old), ""); }
        StringBuilder b = new StringBuilder();
        for (String r : get("recent").split("\n")) {
            String[] f = r.split("\t", -1);
            if (f.length == 3) b.append(b.length() > 0 ? "\n" : "").append(f[0].equals(old) ? n.id + "\t" + flat(n.name) + "\t" + f[2] : r);
        }
        set("recent", b.toString());
        if (get("last").equals(old)) set("last", n.id);
        File u = unsaved(old), v = unsaved(n.id);
        if (u.exists() && !u.equals(v)) {
            put(new File(v.getPath() + ".name"), (flat(n.name) + "\n" + n.id).getBytes(StandardCharsets.UTF_8));
            new File(u.getPath() + ".base").renameTo(new File(v.getPath() + ".base"));
            if (!u.renameTo(v)) throw new IOException("the unsaved text could not be moved");
            drop(u);
        }
        for (String s : new String[]{"", ".mine"}) new File(dir, "before/" + hash(old) + s).renameTo(new File(dir, "before/" + hash(n.id) + s));
    }

    /** Deletes a note, but only once a copy is inside the app, from where it can be brought back. */
    void remove(final String id) {
        final int request = selection;
        io.execute(new Runnable() { @Override public void run() {
            try {
                Info i;
                byte[] mine = null, original = null;
                boolean open;
                String from;
                synchronized (Core.this) {
                    i = known(id);
                    if (request != selection || i == null) throw new FileNotFoundException();
                    Info d = byPath.get(up(i.path));
                    from = flat(i.path) + "\n" + get("folder") + "\n" + (d == null ? "" : d.id);
                    open = at != null && one(at.id).equals(one(id));
                    if (open && dirty) { mine = currentBytes(); original = base; }
                }
                File draft = unsaved(id);
                if (!open && draft.exists()) {
                    mine = take(draft);
                    if (mine == null) throw new IOException("the unsaved changes cannot be read");
                }
                byte[] b = disk.read(id, 0);
                if (mine != null && !Arrays.equals(b, mine)) {
                    // Undo can restore only one version. Keep both intact until the conflict is resolved.
                    boolean unchanged = open ? Arrays.equals(original, b)
                            : Arrays.equals(take(new File(draft.getPath() + ".base")), hash(b).getBytes(StandardCharsets.UTF_8));
                    if (!unchanged) throw new IOException("the file also changed elsewhere. Open the note and resolve the changes first");
                    checkSize(mine);
                    b = mine;
                }
                long timestamp = System.currentTimeMillis();
                while (new File(dir, "deleted/" + timestamp).exists()) timestamp++;
                String key = "" + timestamp;
                File f = new File(dir, "deleted/" + key);
                put(new File(f.getPath() + ".name"), from.getBytes(StandardCharsets.UTF_8));
                put(f, b);
                if (request != selection) throw new IOException("the selected folder changed");
                disk.delete(id);
                synchronized (Core.this) {
                    if (request == selection) take(i);
                    forget(id); drop(unsaved(id));
                    if (open) {
                        // The deletion backup already contains this edit. Do not revive it if the name is reused.
                        // Anything typed during deletion still needs its own recovery copy.
                        if (pending != null && Arrays.equals(pending.text, b)) { pending.text = null; pending = null; }
                        base = null;
                        forget(at.id); drop(unsaved(at.id)); close();
                    }
                }
                String[] all = new File(dir, "deleted").list();
                if (all != null) { Arrays.sort(all); for (int k = 0; k < all.length - 40; k++) new File(dir, "deleted/" + all[k]).delete(); }  // the last twenty
                if (open) out.event("home", "null");
                out.event("deleted", Json.list(Arrays.asList(key, i.name)));
                again(request); flush();
            } catch (IOException | RuntimeException e) { out.event("problem", Json.quote("It was not deleted: " + why(e))); }
        } });
    }

    // Cross-folder recovery requires one explicit choice for this backup and this selection.
    private String offeredKey, offeredTree;

    void restore(String key) { recover(key, selection, false); }

    void restoreHere(String key, String tree) {
        final int request;
        synchronized (this) {
            if (offeredKey == null || !offeredKey.equals(key) || !offeredTree.equals(tree) || !tree.equals(get("folder"))) {
                out.event("problem", Json.quote("That recovery choice is no longer available. Try bringing the note back again."));
                return;
            }
            offeredKey = offeredTree = null;
            request = selection;
        }
        recover(key, request, true);
    }

    private void recover(final String key, final int request, final boolean redirect) {
        io.execute(new Runnable() { @Override public void run() {
            if (key == null || !key.matches("[0-9]{1,19}")) {
                out.event("problem", Json.quote("Invalid recovery entry"));
                return;
            }
            File f = new File(dir, "deleted/" + key);
            byte[] b = take(f), p = take(new File(f.getPath() + ".name"));
            if (b == null || p == null) { out.event("problem", Json.quote("It could not be brought back: " + why(new FileNotFoundException()))); return; }
            String[] from = new String(p, StandardCharsets.UTF_8).split("\n", -1);  // its path; since 0.4.2 also the address of the open folder, and of the one it was in
            String in = up(from[0]), name = from[0].substring(in.length()), tree, to;
            Info n = null;
            try {
                if (name.isEmpty() || name.equals(".") || name.equals("..")) throw new IOException("invalid recovery name");
                boolean here;
                synchronized (Core.this) {
                    if (request != selection) throw new IOException("the selected folder changed");
                    offeredKey = offeredTree = null;
                    tree = get("folder");
                    here = redirect || from.length < 2 || from[1].isEmpty() || from[1].equals(tree);
                    if (redirect || !here || !byPath.containsKey(in)) in = "";
                    to = in.isEmpty() ? "" : byPath.get(in).id;
                }
                if (here) n = disk.make(tree, to, name, false);
                else try {
                    n = disk.make(from[1], from.length < 3 ? "" : from[2], name, false);
                } catch (IOException | RuntimeException unavailable) {
                    synchronized (Core.this) {
                        if (tree.isEmpty() || request != selection) throw unavailable;
                        offeredKey = key; offeredTree = tree;
                        out.event("deleted", Json.list(Arrays.asList(key, name,
                                "The original folder is unavailable. The recovery copy is still in Emdillo.",
                                tree, get("folder.name"))));
                    }
                    return;
                }
                requireEmpty(n.id);
                if (redirect && request != selection) throw new IOException("the selected folder changed");
                try { disk.write(n.id, b); }
                catch (IOException | RuntimeException e) {
                    // Only remove an empty placeholder after a failed write. A later error could mean another writer has taken over.
                    try { if (disk.read(n.id, 1).length == 0) disk.delete(n.id); }
                    catch (IOException | RuntimeException ignored) { /* leave an unreadable file alone */ }
                    throw e;
                }
                if (!Arrays.equals(disk.read(n.id, 0), b)) throw new IOException("the file does not read back as it was written");
                Info now = disk.info(n.id);
                now = at(now, here ? in + now.name : null);
                synchronized (Core.this) {
                    if (request == selection && here) put(now);
                    else now = at(now, null);
                }
                show(now, b, false, now);
                if (here) again(request);
                f.delete(); new File(f.getPath() + ".name").delete();
            } catch (IOException | RuntimeException e) {
                out.event("deleted", Json.list(Arrays.asList(key, name, why(e))));  // the copy is still here, and can be asked for again
            }
        } });
    }

    // ---- words in the notes

    private volatile int looking;
    private static final int SEARCH_LIMIT = 1 << 20;
    private final LinkedHashMap<String, SearchText> texts = new LinkedHashMap<>(64, .75f, true);
    private long held;

    private static final class SearchText {
        final String text, lower;
        final long modified, size;
        SearchText(Info i, String s) {
            text = s; lower = s.toLowerCase(Locale.ROOT);
            modified = i.modified; size = i.size;
        }
        int length() { return text.length() + (text == lower ? 0 : lower.length()); }
    }

    private void forgetText(String id) {  // under the Core lock
        SearchText old = texts.remove(id);
        if (old != null) held -= old.length();
    }

    /** Notes whose text has these words, as they are found: address, path, title, the place, and what to look for there. An empty search only ends the one before. */
    void search(final String words, final int n) {
        final int request = selection;
        looking = n;
        final String[] w = words.trim().toLowerCase(Locale.ROOT).split("\\s+");
        if (w[0].isEmpty()) return;
        final String phrase = String.join(" ", w);
        slow.execute(new Runnable() { @Override public void run() {
            List<Info> all;
            synchronized (Core.this) { all = notes; }
            List<Json.Raw> l = new ArrayList<>();
            long t = System.nanoTime();
            int found = 0;
            for (Info i : all) {
                if (request != selection || looking != n) return;
                SearchText s;
                try { s = words(i); } catch (IOException | RuntimeException e) { continue; }
                if (s == null) continue;
                String[] c = cut(s.text, s.lower, w, phrase);
                if (c != null) {
                    String title;
                    synchronized (Core.this) { title = label(i); }
                    l.add(Json.raw(Json.list(Arrays.asList(i.id, i.path, title, c[0], c[1]))));
                    if (++found == 100) break;
                }
                if (!l.isEmpty() && System.nanoTime() - t > 150000000L) {
                    found(request, n, l, false); l.clear(); t = System.nanoTime();
                }
            }
            found(request, n, l, true);
        } });
    }

    private synchronized void found(int request, int n, List<Json.Raw> hits, boolean done) {
        if (request == selection && looking == n)
            out.event("found", Json.of("n", n, "l", Json.raw(Json.list(hits)), "done", done));
    }

    private SearchText words(Info i) throws IOException {
        if (i.size > SEARCH_LIMIT) return null;
        synchronized (this) {
            if (byPath.get(i.path) != i) return null;
            SearchText cached = texts.get(i.id);
            if (cached != null && cached.modified == i.modified && cached.size == i.size) return cached;
        }
        // Providers may report a stale or unknown file size. Never index a truncated note.
        byte[] bytes = disk.read(i.id, SEARCH_LIMIT + 1);
        if (bytes.length > SEARCH_LIMIT) return null;
        checkText(bytes);
        SearchText s = new SearchText(i, Doc.decode(bytes));
        synchronized (this) {
            if (byPath.get(i.path) != i) return null;  // replaced while reading
            if (i.modified == 0) return s;
            forgetText(i.id);
            texts.put(i.id, s);
            held += s.length();
            for (Iterator<SearchText> x = texts.values().iterator(); (held > 6 << 20 || texts.size() > 20000) && x.hasNext(); ) {
                held -= x.next().length(); x.remove();
            }
        }
        return s;
    }

    /** The place in a text where the words stand, together if they do somewhere; and the words to look for. Null if one of them is missing. */
    static String[] cut(String s, String[] w) {
        return cut(s, s.toLowerCase(Locale.ROOT), w, String.join(" ", w));
    }

    private static String[] cut(String s, String low, String[] w, String what) {
        int a = low.indexOf(what);
        if (a < 0) {
            what = w[0];
            for (String x : w) { if (low.indexOf(x) < 0) return null; if (x.length() > what.length()) what = x; }
            a = low.indexOf(what);
        }
        int z = a + what.length();
        if (low.length() != s.length()) {
            // In the root locale capital dotted I becomes two characters. Map the hit back to the original.
            int start = a, end = z;
            for (int i = s.indexOf('\u0130'); i >= 0 && i < end; i = s.indexOf('\u0130', i + 1)) {
                if (i < start) start--;
                if (i + 1 < end) end--;
            }
            a = start; z = end;
        }
        int from = Math.max(0, a - 36), to = Math.min(s.length(), z + 90);
        while (from > 0 && from < a && !Character.isWhitespace(s.charAt(from - 1))) from++;
        while (to < s.length() && to > z && !Character.isWhitespace(s.charAt(to))) to--;
        return new String[]{(from > 0 ? "… " : "") + Markdown.escape(plainly(s.substring(from, a))) + "<mark>" + Markdown.escape(s.substring(a, z)) + "</mark>" + Markdown.escape(plainly(s.substring(z, to))) + (to < s.length() ? " …" : ""), s.substring(a, z)};
    }

    private static String plainly(String s) { return s.replaceAll("[*_`#>|]+", "").replaceAll("\\s+", " "); }

    /** Where a link leads: a note in the folder is opened, and the answer is true. */
    boolean follow(String href) {
        Info n;
        synchronized (this) {
            if (at == null || at.path == null) return false;
            String x = resolve(at.path.contains("/") ? at.path.substring(0, at.path.lastIndexOf('/') + 1) : "", href);
            n = x == null ? null : byPath.get(x);
            if (n == null && x != null) n = byPath.get(x + ".md");
            if (n == null || !notes.contains(n)) return false;
        }
        openListed(n.id);
        return true;
    }

    /** The address of a picture that the page asks for. */
    synchronized String picture(String path) { Info i = byPath.get(path); return i == null ? null : i.id; }

    static String resolve(String here, String link) {
        String s = link.replaceAll("[?#].*$", "");
        if (s.isEmpty()) return null;
        try { s = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8"); } catch (UnsupportedEncodingException | IllegalArgumentException e) { /* as it is */ }
        ArrayDeque<String> up = new ArrayDeque<>();
        for (String p : (s.startsWith("/") ? s : here + s).split("/")) {
            if (p.isEmpty() || p.equals(".")) continue;
            if (!p.equals("..")) up.addLast(p); else if (up.pollLast() == null) return null;
        }
        StringBuilder b = new StringBuilder();
        for (String p : up) b.append(b.length() > 0 ? "/" : "").append(p);
        return b.toString();
    }

    private static String encode(String path) {
        try { return URLEncoder.encode(path, "UTF-8").replace("+", "%20").replace("%2F", "/"); } catch (UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }

    /** Folders before what follows them, C2 before C10, and letters as the language of the device has them. */
    static Comparator<Info> order() {
        final Collator c = letters();  // for one thread at a time
        return new Comparator<Info>() { @Override public int compare(Info x, Info y) {
            String[] a = x.path.split("/"), b = y.path.split("/");
            for (int i = 0; ; i++) {
                boolean la = i == a.length - 1, lb = i == b.length - 1;
                if (la != lb) return la ? -1 : 1;
                int r = natural(a[i], b[i], c);
                if (r != 0) return r;
                if (la) return 0;
            }
        } };
    }

    static Collator letters() { Collator c = Collator.getInstance(); c.setStrength(Collator.SECONDARY); c.setDecomposition(Collator.CANONICAL_DECOMPOSITION); return c; }

    static int natural(String a, String b, Collator c) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            int p = i, q = j;
            if (digit(a.charAt(i)) && digit(b.charAt(j))) {
                while (p < a.length() && a.charAt(p) == '0') p++;
                while (q < b.length() && b.charAt(q) == '0') q++;
                int s = p, t = q;
                while (p < a.length() && digit(a.charAt(p))) p++;
                while (q < b.length() && digit(b.charAt(q))) q++;
                int r = p - s != q - t ? (p - s) - (q - t) : a.substring(s, p).compareTo(b.substring(t, q));
                if (r != 0) return r;
            } else {
                while (p < a.length() && !digit(a.charAt(p))) p++;
                while (q < b.length() && !digit(b.charAt(q))) q++;
                int r = c.compare(a.substring(i, p), b.substring(j, q));
                if (r != 0) return r;
            }
            i = p; j = q;
        }
        int r = (a.length() - i) - (b.length() - j);
        return r != 0 ? r : a.compareTo(b);
    }

    private static boolean digit(char c) { return c >= '0' && c <= '9'; }
}
