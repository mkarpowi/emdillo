package io.github.mkarpowi.mdink;

import java.io.*;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.Executor;

/** What a review found in 0.1.0, one check for each: with files in memory that can fail, change or be slow at the worst moment. */
public class ReviewTest {
    static int bad;
    static void ok(String name, boolean x, Object got) { System.out.println((x ? "ok   " : "FAIL ") + name + (x ? "" : "\n     got: " + String.valueOf(got).replace("\n", "\\n"))); if (!x) bad++; }

    static class Mem implements Core.Disk {
        final Map<String, String> f = new TreeMap<>(); long clock = 1; final Map<String, Long> time = new HashMap<>(); int failReads, walks; Exception walk; Runnable during;
        void put(String id, String s) { f.put(id, s); time.put(id, ++clock); }
        private byte[] b(String id) throws IOException { if (!f.containsKey(id)) throw new FileNotFoundException(id); return f.get(id).getBytes(StandardCharsets.UTF_8); }
        static String name(String id) { String s = id.replace("%2F", "/"); return s.substring(s.lastIndexOf('/') + 1); }
        @Override public Core.Info info(String id) throws IOException { return new Core.Info(id, name(id), null, time.getOrDefault(id, 0L), b(id).length, true); }
        @Override public boolean lasting(String id) { return true; }
        @Override public Core.Info make(String folder, String in, String name, boolean dir) throws IOException { throw new IOException("no"); }
        @Override public Core.Info rename(String id, String name) throws IOException { throw new IOException("no"); }
        @Override public void delete(String id) throws IOException { throw new IOException("no"); }
        @Override public byte[] read(String id, int limit) throws IOException { if (failReads > 0) { failReads--; throw new IOException("busy"); } byte[] b = b(id); return limit > 0 && b.length > limit ? Arrays.copyOf(b, limit) : b; }
        @Override public void write(String id, byte[] b) { put(id, new String(b, StandardCharsets.UTF_8)); Runnable r = during; during = null; if (r != null) r.run(); }
        @Override public List<Core.Info> walk(String folder) throws IOException {
            walks++;
            if (walk instanceof IOException) throw (IOException) walk; if (walk != null) throw (RuntimeException) walk;
            List<Core.Info> l = new ArrayList<>(); for (String id : f.keySet()) if (id.startsWith(folder + "/")) l.add(new Core.Info(id, name(id), id.substring(folder.length() + 1), time.get(id), b(id).length, true)); return l;
        }
    }

    static class Later implements Executor {
        final ArrayDeque<Runnable> q = new ArrayDeque<>(); boolean hold;
        @Override public void execute(Runnable r) { q.add(r); if (!hold) run(); }
        void run() { hold = true; while (!q.isEmpty()) q.poll().run(); hold = false; }
    }

    static Mem disk; static Later io, slow; static final List<String> ev = new ArrayList<>(); static File dir;
    static Core again() { io = new Later(); slow = new Later(); ev.clear(); return new Core(dir, disk, (n, j) -> ev.add(n + (j.equals("null") ? "" : " " + j)), io, slow); }
    static Core fresh() throws IOException { dir = Files.createTempDirectory("review").toFile(); disk = new Mem(); return again(); }
    static void saveAs(Core c, String id, String from) throws Exception { for (Method m : Core.class.getDeclaredMethods()) if (m.getName().equals("saveAs")) { if (m.getParameterCount() == 2) m.invoke(c, id, from); else m.invoke(c, id); } }
    static String text(Core c) { return c.source(0, -1); }
    static String html(String md) { StringBuilder b = new StringBuilder(); try { for (Markdown.Block k : Markdown.page(md, Markdown.Links.NONE).blocks) b.append(k.html); } catch (RuntimeException e) { b.append(e); } return b.toString(); }

    public static void main(String[] a) throws Exception {
        // The picker's provider can block and the user may select a different tree before it replies.
        fresh();
        List<String> queried = new ArrayList<>();
        disk = new Mem() {
            @Override public String folderName(String id) { queried.add(id); return "Label " + id; }
        };
        Core picker = again(); slow.hold = true;
        picker.folder("one", null); picker.folder("two", null);
        ok("provider labels stay off the picker callback", queried.isEmpty(), queried);
        slow.run();
        ok("only the latest tree supplies a label", queried.equals(Collections.singletonList("two")) && picker.get("folder.name").equals("Label two"), queried);

        // 2: odd words after the fence
        for (String s : new String[]{"{", "{}", " { ", "{.python}", "{r, echo=FALSE}", ".", "c++", "Python title=\"x\""}) ok("a fence with " + s, html("```" + s + "\nx\n```\n").contains("<pre") && html("```" + s + "\nx\n```\n").contains("x"), html("```" + s + "\nx\n```\n"));
        ok("its language", html("```{.python}\nx\n```\n").contains("data-lang=\"python\"") && html("```{r, echo=F}\nx\n```\n").contains("data-lang=\"r\""), html("```{.python}\nx\n```\n"));
        // 3: the last line has no ending
        Doc d = new Doc("a\nb\nc\nd".getBytes()); d.replace(1, 3, "b\nc\nd", "b\nc"); ok("a shorter end", d.text().equals("a\nb\nc") && d.size() == 3, d.text() + " in " + d.size()); d.insert(2, "e"); ok("and lines after it are counted right", d.text().equals("a\nb\nc\n\ne\n"), d.text());
        d = new Doc("a\nb".getBytes()); d.replace(0, 1, "a\nb", "a\nb\n\nc"); ok("a longer end", d.text().equals("a\nb\n\nc") && d.size() == 4, d.text());
        Random r0 = new Random(5); String[] bit = {"a", "b", "", "c"}; for (int k = 0; k < 20000; k++) {  // whatever is replaced: the lines are what they would be if the file were read afresh
            StringBuilder s0 = new StringBuilder(), s1 = new StringBuilder(); for (int i = r0.nextInt(5); i >= 0; i--) s0.append(bit[r0.nextInt(4)]).append(i > 0 ? r0.nextInt(3) == 0 ? "\r\n" : "\n" : ""); for (int i = r0.nextInt(5); i >= 0; i--) s1.append(bit[r0.nextInt(4)]).append(i > 0 ? "\n" : "");
            d = new Doc(s0.toString().getBytes()); int x = r0.nextInt(d.size()), y = x + r0.nextInt(d.size() - x), n0 = d.size(); String o = d.source(x, y), w0 = s1.toString(), head = x > 0 ? d.source(0, x - 1) + "\n" : "", tail = y + 1 < n0 ? "\n" + d.source(y + 1, n0 - 1) : ""; d.replace(x, y, o, w0); Doc e = new Doc(d.bytes());
            if (d.size() != e.size() || !d.source(0, d.size()).equals(e.source(0, e.size())) || !w0.trim().isEmpty() && !d.source(0, d.size()).equals(head + w0 + tail)) { ok("replacing", false, s0 + " [" + x + "-" + y + "] -> " + w0 + " gives " + d.text()); break; }
        }
        // 16, 17, 18
        ok("ids of the document are its own", html("# End\n\n[x](#end)[^1]\n\n[^1]: n\n").matches("(?s).*id=\"md-end\".*id=\"md-fr-.*id=\"md-fn-.*") && !html("# List\n").contains("id=\"list\""), html("# End\n\n[x](#end)[^1]\n\n[^1]: n\n"));
        for (String s : new String[]{"$$", "\\["}) { String h = html("Cost:\n\n" + s + "\n\nMore *words*.\n\n# Head\n"); ok("a " + s + " that nothing closes", h.contains("<em>words</em>") && h.contains("<h1"), h); }
        ok("a closed one after an open one", html("$$\n\na\n\n\\[ x \\]\n").contains("class=\"tx d\">x<"), html("$$\n\na\n\n\\[ x \\]\n")); ok("words after a formula", html("$$ x $$ is *it*\n").contains("is <em>it</em>") && html("$$\nx\n$$, so\n").contains(", so"), html("$$ x $$ is *it*\n")); ok("its full stop stays in it", html("$$\nx\n$$.\n").contains(">x.<"), html("$$\nx\n$$.\n"));
        StringBuilder deep = new StringBuilder(); for (int i = 0; i < 20000; i++) deep.append('>'); long t0 = System.nanoTime(); ok("very deep quotes", html(deep + " x\n\nend\n").contains("end"), ""); for (int i = 0; i < 3000; i++) deep.append("$$\n\n"); ok("and many open formulas", html(deep.substring(20000) + "$$\n\nend").contains("end") && System.nanoTime() - t0 < 8e9, (System.nanoTime() - t0) / 1000000 + " ms");

        // 4: the file could not be read for a moment, while another program changed it
        Core c = fresh(); disk.put("/n/a.md", "one\n"); c.open("/n/a.md"); c.edit(0, 0, "one", "mine"); disk.put("/n/a.md", "theirs\n"); disk.failReads = 1; c.save(false); ev.clear(); c.save(false); ok("a failed reading does not end in writing over theirs", disk.f.get("/n/a.md").equals("theirs\n") && ev.toString().contains("conflict"), disk.f + " " + ev);
        // 5: the same name and words elsewhere
        c = fresh(); disk.put("/x/README.md", "same\n"); disk.put("/n/README.md", "same\n"); c.open("/x/README.md"); c.folder("/n", "n"); c.edit(0, 0, "same", "changed"); c.save(false); ok("the file that was opened is the one that is written", disk.f.get("/x/README.md").equals("changed\n") && disk.f.get("/n/README.md").equals("same\n"), disk.f);
        c = fresh(); String p = "content://com.android.externalstorage.documents/", one = p + "document/primary%3AN%2Fa.md", tree = p + "tree/primary%3AN/document"; disk.put(one, "x\n"); disk.f.put(tree + "/primary%3AN%2Fa.md", "x\n"); disk.time.put(tree + "/primary%3AN%2Fa.md", 9L); c.open(one); c.folder(tree, "N"); ok("one file by two addresses: its place is known", c.page().contains("\"path\":\"primary%3AN%2Fa.md\"") && c.id().equals(one), c.page());
        // 6: closed by Android between "Save a copy" and the answer
        c = fresh(); disk.put("/n/a.md", "a\n"); disk.put("/n/b.md", "b\n"); c.open("/n/a.md"); c.edit(0, 0, "a", "a more"); c = again(); c.open("/n/b.md"); saveAs(c, "/n/copy.md", "/n/a.md"); ok("the copy is of the right document", disk.f.get("/n/copy.md").equals("a more\n"), disk.f); ok("and is shown", c.id().equals("/n/copy.md") && text(c).startsWith("a more"), c.id());
        // 7: another document is opened just while something is written
        c = fresh(); disk.put("/n/a.md", "a\n"); disk.put("/n/b.md", "b\n"); c.open("/n/a.md"); io.hold = true; c.open("/n/b.md"); c.edit(0, 0, "a", "a late"); io.run(); ok("the other is open", c.id().equals("/n/b.md"), c.id()); c.open("/n/a.md"); ok("late words are not lost", text(c).startsWith("a late"), text(c));
        c = fresh(); disk.put("/n/a.md", "a\n"); c.open("/n/a.md"); final Core c1 = c; disk.during = () -> c1.edit(0, 0, "a", "typed meanwhile"); saveAs(c, "/n/copy.md", "/n/a.md"); ok("nor what is typed while a copy is written", c.id().equals("/n/copy.md") && text(c).startsWith("typed meanwhile") && c.page().contains("\"dirty\":true"), text(c)); c.save(false); ok("it goes into the copy", disk.f.get("/n/copy.md").equals("typed meanwhile\n") && disk.f.get("/n/a.md").equals("a\n"), disk.f);
        // 9: the note is gone, the unsaved words are not
        c = fresh(); disk.put("/n/a.md", "a\n"); c.open("/n/a.md"); c.edit(0, 0, "a", "precious"); disk.f.remove("/n/a.md"); c = again(); c.open("/n/a.md", true); ok("unsaved words of a deleted note open", text(c).startsWith("precious"), ev + text(c)); c = again(); String r = c.recent(); ok("and are listed", r.contains("Not saved yet") && r.contains("a.md"), r);
        c.open(r.split("\"")[1]); saveAs(c, "/n/new.md", c.id()); ok("and can be saved elsewhere", "precious\n".equals(disk.f.get("/n/new.md")) && !c.recent().contains("Not saved yet"), disk.f + c.recent());
        c = fresh(); disk.put("/n/a.md", "a\n"); c.open("/n/a.md"); c.close(); disk.failReads = 1; c.open("/n/a.md"); ok("a moment's trouble does not make it forget", c.recent().contains("/n/a.md"), c.recent());
        // 13: tasks that moved
        c = fresh(); disk.put("/n/a.md", "- [ ] a\n\n- [ ] b\n"); c.open("/n/a.md"); c.page(); String q = c.edit(0, 2, "- [ ] a\n\n- [ ] b", "- [ ] a\n\n\n- [ ] b"); ok("tasks know their new lines", q.contains("data-l=\\\"3\\\""), q);
        // 14: what reached the file does not come back later
        c = fresh(); disk.put("/n/a.md", "a\n"); c.open("/n/a.md"); c.edit(0, 0, "a", "same words"); disk.put("/n/a.md", "same words\n"); c = again(); c.open("/n/a.md"); disk.put("/n/a.md", "newer\n"); c = again(); c.open("/n/a.md"); ok("an old safety copy stays away", text(c).startsWith("newer"), text(c));
        // 19, 20, 21, 22, 24: the folder
        c = fresh(); disk.put("/n/sub/a.md", "a\n"); disk.put("/n/sub/b.md", "b\n"); c.folder("/n", "n"); c.open("/n/sub/a.md"); ok("its place", c.page().contains("\"path\":\"sub/a.md\""), c.page()); c.folder("/n/sub", "sub"); ok("its place in another folder", c.page().contains("\"path\":\"a.md\"") && c.page().contains("\"next\":[\"/n/sub/b.md\""), c.page());
        disk.walk = new IOException("busy"); c.folder("/n/sub", "sub"); ok("a failed look keeps the folder", c.get("folder").equals("/n/sub"), c.get("folder")); disk.walk = new SecurityException("no"); c.folder("/n/sub", "sub"); ok("unless it may not be read", c.get("folder").isEmpty(), c.get("folder"));
        disk.walk = new SecurityException("no"); slow.hold = true; c.folder("/old", "old"); c.folder("/n", "n"); Runnable first = slow.q.poll(); first.run(); disk.walk = null; slow.run(); ok("a late answer about the old folder changes nothing", c.get("folder").equals("/n") && c.files().contains("sub/a.md"), c.get("folder") + c.files());
        for (int i = 0; i < 4; i++) { StringBuilder s = new StringBuilder("---\ntitle: Zażółć\n---\n" + "xxxx".substring(i)); while (s.length() < 6000) s.append("ż€"); disk.put("/n/z" + i + ".md", s.toString()); } c.folder("/n", "n"); ok("titles of long files", c.files().split("Zażółć", -1).length == 5, c.files());
        c = fresh(); disk.put("/n/a.md", "a\n"); c.open("/n/a.md"); c.edit(0, 0, "a", "a b"); c.folder("/n", "n"); ok("with unsaved words too, and the same address", c.page().contains("\"path\":\"a.md\"") && text(c).startsWith("a b") && c.id().equals("/n/a.md"), c.page());
        io.hold = true; for (int i = 0; i < 9; i++) c.check(); ok("checks do not pile up", io.q.size() == 1, io.q.size()); io.run();
        // the window never waits for a long document
        final Core c2 = c; final boolean[] got = {false}; Thread w = new Thread(() -> { c2.get("theme"); got[0] = true; }); synchronized (c2) { w.start(); w.join(1500); } ok("a setting is there at once", got[0], "it waited");
        listedAndCreated();
        staleFolders();
        textAndRecords();
        queuedChanges();
        slowStorage();
        failedDraft();
        copyAndRestore();
        reusedAddress();
        longTitle();
        deletedDrafts();
        refreshPage();
        searchAndRendering();
        System.out.println("BAD " + bad); System.exit(bad > 0 ? 1 : 0);
    }

    static void listedAndCreated() throws Exception {
        String active = "/n/a.md", other = "/n/b.md", hidden = "/other/c.md";
        Core c = fresh();
        disk.put(active, "original"); disk.put(other, "keep"); disk.put(hidden, "unlisted");
        c.folder("/n", "n"); c.openListed(active); c.edit(0, 0, "original", "draft");
        int turn = c.turn();
        c.openListed(hidden); c.openListed(active + "?not-listed"); c.openListed("unsaved:!"); c.openListed(null);
        ok("the page can open a listed note but cannot ask for another arbitrary address",
                c.turn() == turn && text(c).equals("draft") && !c.recent().contains(hidden), ev);
        c.createFromPicker(other, ""); c.createFromPicker(other, active);
        ok("a nonempty picker result cannot be opened as new or overwritten",
                c.turn() == turn && text(c).equals("draft") && disk.f.get(other).equals("keep"), ev);
        c = again(); c.openListed(active);
        ok("the listed draft survives a rejected copy and a restart", text(c).equals("draft"), ev);
        disk.f.remove(active); c.open(active); String lost = c.id();
        c.open(other); c.openListed(lost);
        ok("the page can reopen a recovery entry", lost.startsWith("unsaved:") && text(c).equals("draft"), ev);
        disk.put("/copy.md", ""); c.createFromPicker("/copy.md", lost);
        ok("a new empty destination takes the recovered copy", disk.f.get("/copy.md").equals("draft"), disk.f);
        disk.put("/fresh.md", ""); c.createFromPicker("/fresh.md", "");
        ok("a new empty note from the picker is available", c.id().equals("/fresh.md") && text(c).isEmpty(), ev);

        String single = "content://docs/document/f%2Fa.md", tree = "content://docs/tree/f/document/f%2Fa.md";
        disk.put(single, "original"); c.open(single); c.edit(0, 0, "original", "draft");
        for (String alias : new String[]{tree + "?source=files", tree + "#item", single + "/", tree + "/?a=b#item"}) {
            disk.put(alias, ""); ev.clear(); c.createFromPicker(alias, single);
            ok("an alternate URI still identifies the original document", disk.f.get(alias).isEmpty()
                    && c.id().equals(single) && ev.toString().contains("different file"), ev);
        }
        fresh();
        disk = new Mem() {
            @Override public Core.Info make(String folder, String in, String name, boolean dir) {
                return new Core.Info(other, "b.md", null, 0, 0, true);
            }
        };
        c = again(); disk.put(other, "existing note"); c.folder("/n", "n");
        File backup = new File(dir, "deleted/77");
        Files.write(backup.toPath(), "restored".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(backup + ".name").toPath(), "restore.md".getBytes(StandardCharsets.UTF_8));
        c.restore("77"); c.make("", "new.md", false);
        ok("a provider reporting zero bytes cannot substitute an existing note for a new file",
                !c.has() && disk.f.get(other).equals("existing note") && backup.exists(), ev);
    }

    static void staleFolders() throws Exception {
        String a = "/n/a.md", image = "/n/pic.png";
        Core c = fresh();
        disk.put(a, "# Old\n\n![alt](pic.png)"); disk.put(image, "image"); disk.put("/m/b.md", "# New");
        c.folder("/n", "n"); c.openListed(a); c.search("Old", 1);
        disk.walk = new SecurityException("revoked"); ev.clear(); c.folder("/n", "n"); c.search("Old", 2);
        ok("revoked tree loses its document list, search cache, picture access and location",
                !c.files().contains(a) && !ev.toString().contains("Old") && c.picture("pic.png") == null
                && c.get("folder.name").isEmpty() && !c.page(true).contains("/doc/")
                && text(c).startsWith("# Old") && ev.contains("files"), ev);

        fresh();
        final List<String> creates = new ArrayList<>();
        disk = new Mem() {
            @Override public Core.Info make(String folder, String in, String name, boolean dir) throws IOException {
                creates.add(folder); return super.make(folder, in, name, dir);
            }
        };
        c = again(); disk.put(a, "# Old"); disk.put("/m/b.md", "# New");
        c.folder("/n", "n"); ev.clear(); io.hold = true; slow.hold = true;
        c.make("", "queued", false); c.openListed(a); c.search("New", 7);
        c.folder("/m", "m");
        slow.q.removeLast().run(); slow.run(); io.run();
        ok("queued create, page open and search cannot cross a folder switch",
                creates.isEmpty() && !c.has() && !ev.toString().contains("found ") && c.files().contains("New"), ev);
    }

    static void textAndRecords() throws Exception {
        String a = "/n/text.md", b = "/n/other.md";
        Core c = fresh(); disk.put(a, "unchanged"); c.open(a);
        disk.put(b, "x".repeat(8192) + "\0hidden"); ev.clear();
        c.open(b); c.folder("/n", "n"); c.search("hidden", 7);
        ok("binary data after a long prefix cannot enter the editor or body search",
                text(c).equals("unchanged") && !ev.toString().contains("hidden"), ev);
        ok("an edit cannot make text unreadable on next open",
                c.edit(0, 0, "unchanged", "bad\0").contains("\"no\"")
                && c.insert(0, "\0").contains("\"no\"") && text(c).equals("unchanged"), text(c));
        ok("invalid insertion offsets do not change the document",
                c.insert(Integer.MAX_VALUE, "x").contains("\"no\"")
                && c.insert(-2, "x").contains("\"no\"") && text(c).equals("unchanged"), text(c));
        ok("the page can use the line count to append at the end",
                !c.insert(1, "more").contains("\"no\"") && text(c).equals("unchanged\n\nmore\n"), text(c));
        boolean refused = false;
        try { new Core.Info(a + "\nextra", "text.md", null, 0, 0, false); }
        catch (IllegalArgumentException expected) { refused = true; }
        ok("record separators cannot become another stored address", refused, "");
    }

    static void queuedChanges() throws Exception {
        String a = "/n/a.md", b = "/n/b.md";
        Core c = fresh();
        disk.put(a, "first"); disk.put(b, "second");
        c.open(b); c.edit(0, 0, "second", "draft"); c.open(a);
        int turn = AgainTest.turn(c);
        io.hold = true;
        c.open(b); c.save(turn, true); c.reload(turn);
        io.run();
        ok("queued save and reload cannot affect the next file", disk.f.get(b).equals("second") && text(c).equals("draft"), disk.f);
        c.reload(turn);
        ok("the previous page cannot discard the current draft", text(c).equals("draft"), text(c));
        io.hold = true;
        c.reload(AgainTest.turn(c)); c.edit(0, 0, "draft", "newer"); io.run();
        ok("reload cannot discard edits made after the request", text(c).equals("newer"), text(c));

        disk.put(b, "external"); ev.clear(); c.save(false);
        ok("conflicting write asks first", ev.contains("conflict"), ev);
        disk.put(b, "a third version"); ev.clear(); c.save(true);
        ok("confirmation does not cover a later external change", disk.f.get(b).equals("a third version") && ev.contains("conflict"), ev);
        c.save(true);
        ok("confirming the current version works", disk.f.get(b).equals("newer"), disk.f);
        c.edit(0, 0, "newer", "next draft");
        disk.during = () -> disk.put(b, "other program");
        c.save(false); ev.clear(); c.save(false);
        ok("retry after failed verification protects another writer", ev.contains("conflict") && disk.f.get(b).equals("other program"), ev);
        c = again(); c.open(b); ev.clear(); c.save(false);
        ok("also after restarting", ev.contains("conflict") && disk.f.get(b).equals("other program"), ev);

        c.open(a); turn = AgainTest.turn(c);
        disk.put(a, "different text"); CoreTest.look(c);
        ok("an insert on an obsolete view is refused", c.insert(turn, 0, "old edit").contains("\"no\"") && text(c).equals("different text"), text(c));
        disk.time.put(a, 0L); CoreTest.look(c);
        c.edit(0, 0, "different text", "unsaved"); disk.put(a, "changed"); disk.time.put(a, 0L);
        ev.clear(); CoreTest.look(c); CoreTest.look(c);
        ok("providers without timestamps warn once per external version", ev.equals(Collections.singletonList("conflict")), ev);
        Files.delete(new File(dir, "unsaved/" + Core.hash(a.getBytes(StandardCharsets.UTF_8)) + ".base").toPath());
        c = again(); c.open(a); ev.clear(); c.save(false);
        ok("a draft with missing metadata asks before replacing the file", ev.contains("conflict") && disk.f.get(a).equals("changed"), ev);
    }

    static void slowStorage() throws Exception {
        String a = "/n/a.md", b = "/n/b.md", copy = "/n/copy.md";
        Core c = fresh();
        disk.put(a, "0"); disk.put(b, "other");
        c.open(a); io.hold = true;
        for (int i = 0; i < 200; i++) c.edit(0, 0, "" + i, "" + (i + 1));
        ok("rapid edits share one waiting draft", io.q.size() == 1, io.q.size());
        c.open(a); c.edit(0, 0, "200", "latest"); io.run();
        ok("a queued reopen sees the latest edit", text(c).equals("latest"), text(c));
        c = again(); c.open(a);
        ok("that edit also survives restart", text(c).equals("latest"), text(c));
        io.hold = true; c.open(a); c.edit(0, 0, "latest", "late"); io.run();
        ok("even the first edit after a queued reopen is visible", text(c).equals("late"), text(c));
        io.hold = true;
        c.edit(0, 0, "late", "typo"); c.step(true); c.save(false); io.run();
        ok("undo replaces the pending snapshot too", "late".equals(disk.f.get(a)), disk.f);

        final List<String> created = new ArrayList<>();
        final Core writing = new Core(dir, disk, new Core.Out() {
            public void event(String name, String json) { }
            public void made(String id) { created.add(id); }
        }, io, slow);
        writing.open(a); int previous = writing.turn();
        disk.during = () -> writing.edit(0, 0, "late", "during copy");
        io.hold = true; writing.saveAs(copy, a); writing.open(b); io.run();
        ok("a verified copy starts with its own conversation", created.equals(Collections.singletonList(copy)), created);
        ok("the previous view cannot read the next note", writing.source(previous, 0, -1) == null, writing.id());
        c = again(); c.open(a);
        ok("an edit during a copy does not reappear on the original", text(c).equals("late"), text(c));
        c.open(copy);
        ok("that edit goes to the copy after switching notes", text(c).equals("during copy"), text(c));
        c.save(false);
        ok("the copy keeps the correct base", "during copy".equals(disk.f.get(copy)), disk.f);

        io.hold = true;
        for (int i = 1; i <= 100; i++) { c.set("option", "" + i); c.flush(); }
        ok("only one state write waits for storage", io.q.size() == 1, io.q.size()); io.run();
        c = again();
        ok("the newest setting is persisted", c.get("option").equals("100"), c.get("option"));

        c.open(b); io.hold = true;
        c.open(a); c.open(b); c.edit(0, 0, "other", "latest"); io.run();
        ok("rapid switches back to the same note see late typing", text(c).equals("latest"), text(c));
        io.hold = true;
        c.open(a); c.saveAs("/n/new.md", b); c.edit(0, 0, "latest", "newest"); io.run();
        ok("a queued copy also sees typing from the previous page", "newest".equals(disk.f.get("/n/new.md")), disk.f);
        c.open(a); io.hold = true;
        c.open(a); c.edit(0, 0, "late", "recovered"); disk.f.remove(a); io.run();
        ok("a late edit survives reopening a missing file", text(c).equals("recovered") && c.id().startsWith("unsaved:"), c.id());
        c = again(); c.open(a);
        ok("the missing file's late edit also survives restart", text(c).equals("recovered"), text(c));
    }

    static void failedDraft() throws Exception {
        String a = "/n/a.md", b = "/n/b.md";
        for (boolean late : new boolean[]{false, true}) {
            Core c = fresh(); disk.put(a, "old"); disk.put(b, "other"); c.open(a);
            c.edit(0, 0, "old", "first");
            File block = new File(dir, "unsaved/" + Core.hash(a.getBytes(StandardCharsets.UTF_8)) + ".new");
            Files.createDirectory(block.toPath());  // prevent an atomic draft write
            if (late) { io.hold = true; c.open(b); }
            c.edit(0, 0, "first", "latest");
            if (late) io.run(); else c.open(b);
            ok("failed safety copy keeps the only current text open, late=" + late,
                    c.id().equals(a) && text(c).equals("latest") && ev.toString().contains("problem"), ev + text(c));
            ev.clear(); disk.failReads = 1; c.save(false);
            ok("a failed save warns when there is no current safety copy", ev.toString().contains("in memory"), ev);
            Files.delete(block.toPath());
            if (late) c.edit(0, 0, "latest", "retried"); else c.save(false);
            c.open(b);
            ok("a successful write allows switching again", c.id().equals(b), c.id());
            c = again(); c.open(a);
            ok("the latest text survives restart after retry", text(c).equals(late ? "retried" : "latest"), text(c));
        }
    }

    static void copyAndRestore() throws Exception {
        String a = "content://p/document/n%2Fa.md", alias = "content://p/tree/n/document/n%2Fa.md";
        Core c = fresh(); disk.put(a, "old"); c.open(a); c.edit(0, 0, "old", "mine");
        disk.put(alias, "theirs"); c.saveAs(alias, a);
        ok("a copy to an alias cannot bypass conflict detection", disk.f.get(alias).equals("theirs")
                && c.id().equals(a) && ev.toString().contains("problem"), disk.f);

        for (boolean overwritten : new boolean[]{false, true}) {
            fresh();
            disk = new Mem() {
                @Override public Core.Info make(String folder, String in, String name, boolean dir) throws IOException {
                    put(name, ""); return info(name);
                }
                @Override public void delete(String id) { f.remove(id); }
                @Override public boolean lasting(String id) { throw new SecurityException("permission expired"); }
            };
            c = again();
            File backup = new File(dir, "deleted/77");
            Files.write(backup.toPath(), "restored".getBytes(StandardCharsets.UTF_8));
            Files.write(new File(backup + ".name").toPath(), "recover.md".getBytes(StandardCharsets.UTF_8));
            if (overwritten) disk.during = () -> disk.put("recover.md", "someone else");
            c.restore("77");
            if (overwritten) ok("a competing write during restore keeps both versions",
                    "someone else".equals(disk.f.get("recover.md")) && backup.exists(), disk.f);
            else ok("a failure remembering the restored file cannot delete its contents",
                    "restored".equals(disk.f.get("recover.md")), disk.f);
        }
    }

    static void reusedAddress() throws Exception {
        String a = "/n/a.md", b = "/n/b.md";
        for (String action : new String[]{"create", "copy", "rename"}) {
            fresh();
            disk = new Mem() {
                @Override public Core.Info rename(String id, String name) throws IOException {
                    put(a, f.remove(id)); return info(a);
                }
            };
            Core c = again(); disk.put(a, "old"); disk.put(b, "other");
            c.open(a); c.edit(0, 0, "old", "private draft"); c.open(b); disk.f.remove(a);
            if (action.equals("create")) { disk.put(a, ""); c.fresh(a); }
            if (action.equals("copy")) { disk.put(a, ""); c.saveAs(a, b); }
            if (action.equals("rename")) { c.folder("/n", "n"); c.edit(0, 0, "other", "renamed"); c.rename(b, "a"); }
            String expected = action.equals("create") ? "" : action.equals("copy") ? "other" : "renamed";
            c = again(); c.open(a);
            ok(action + " at a reused address never inherits another note's draft", text(c).equals(expected), text(c));
            String first = c.recent().split("\"")[1];
            c.open(first);
            ok(action + " keeps the previous draft recoverable separately",
                    first.startsWith("unsaved:") && text(c).equals("private draft"), c.recent());
        }
    }

    static void longTitle() throws Exception {
        Core c = fresh();
        String a = "/n/a.md", title = "# " + "x".repeat(255) + "😀" + "y".repeat(20000);
        disk.put(a, title); c.open(a); c.folder("/n", "n");
        ok("a long heading stays intact in the note", text(c).equals(title), text(c).length());
        ok("a long heading cannot inflate recent files or the title cache",
                c.recent().length() < 512 && c.files().length() < 512 && new File(dir, "titles").length() < 512,
                c.recent().length() + " " + c.files().length());
        ok("shortened labels end on a character boundary", c.recent().contains("x…") && c.files().contains("x…"), c.recent().length());
    }

    static void deletedDrafts() throws Exception {
        String a = "/n/a.md";
        Core c = fresh(); disk.put(a, "original"); c.open(a);
        io.hold = true; c.open(a); c.edit(0, 0, "original", "edit"); c.step(true); disk.f.remove(a); io.run();
        c = again(); c.open(a);
        ok("an undo before the provider disappears still leaves a recovery copy", text(c).equals("original"), text(c));

        fresh();
        disk = new Mem() {
            @Override public void delete(String id) { f.remove(id); if (during != null) during.run(); }
        };
        final Core deleting = again();
        disk.put(a, "original"); deleting.folder("/n", "n"); deleting.open(a);
        io.hold = true; deleting.remove(a); deleting.edit(0, 0, "original", "archived"); io.run();
        File[] backups = new File(dir, "deleted").listFiles(f -> !f.getName().endsWith(".name"));
        ok("the deletion backup contains the queued edit", backups.length == 1
                && new String(Files.readAllBytes(backups[0].toPath()), StandardCharsets.UTF_8).equals("archived"), ev);
        disk.put(a, "new occupant"); deleting.open(a);
        ok("a new file cannot inherit a deleted note's pending edit", text(deleting).equals("new occupant"), text(deleting));
        deleting.folder("/n", "n");
        disk.during = () -> deleting.edit(0, 0, "new occupant", "typed during deletion");
        deleting.remove(a);
        c = again(); c.open(a);
        ok("edits newer than the deletion backup remain recoverable", text(c).equals("typed during deletion"), text(c));
    }

    static void refreshPage() throws Exception {
        String a = "/n/sub/a.md", image = "/n/sub/pic.png";
        Core c = fresh(); disk.put(a, "# A\n\n![alt](pic.png)"); c.open(a);
        String full = c.page(true);
        ok("an unchanged page omits HTML and a fresh page resends it", c.page().contains("\"html\":{}") && full.equals(c.page(true)), full);
        disk.put(image, "image"); c.folder("/n", "n");
        String page = c.page();
        ok("the folder can resolve a picture after the page was drawn", page.contains("/doc/sub/pic.png"), page);
        disk.f.remove(image); c.folder("/n", "n"); page = c.page();
        ok("a disappeared picture is redrawn", !page.contains("\"html\":{}") && !page.contains("/doc/sub/pic.png"), page);
        disk.put(a, "# Changed"); CoreTest.look(c);
        page = c.page();
        ok("external edits invalidate page metadata", page.contains("\"title\":\"Changed\"") && page.contains("\"words\":1"), page);
        c.edit(0, 0, "# Changed", "# Next"); c.save(false); c.seen(7);
        page = c.page();
        ok("reused layout still reports live state", page.contains("\"dirty\":false") && page.contains("\"at\":7") && page.contains("\"undo\":true"), page);
        disk.put(a, "\0binary"); CoreTest.look(c);
        ok("an external binary replacement is not loaded", text(c).equals("# Next"), text(c));
        c.edit(0, 0, "# Next", "# Mine"); c.reload();
        ok("reload refuses binary data before discarding a draft", text(c).equals("# Mine"), text(c));
        disk.put(a, "# Next"); c = again(); c.open(a);
        ok("that draft survives restart", text(c).equals("# Mine"), text(c));
    }

    static void searchAndRendering() throws Exception {
        Core c = fresh();
        String a = "/n/a.md";
        disk.put(a, "same\n\nsame\n\nthird");
        c.open(a); c.page();
        c.edit(2, 2, "same", "other");
        String page = c.step(true);
        ok("undo resends the removed duplicate block", page.contains("\"0.1\":\"") && !page.contains("third"), page);
        c.edit(4, 4, "third", "fourth"); page = c.step(true);
        ok("a retired block is sent again on undo", page.contains("third") && !page.contains("same"), page);
        c.close();  // count title updates separately from locating an open file in its folder
        for (int i = 0; i < 1000; i++) disk.put("/n/n" + i + ".md", "# Title " + i);
        slow.hold = true;
        c.folder("/a", "a"); c.folder("/b", "b"); c.folder("/n", "n");
        ev.clear(); slow.run();
        ok("superseded walks skip provider access", disk.walks == 1, disk.walks);
        ok("title updates are batched and the final one is visible", Collections.frequency(ev, "files") <= 7 && c.files().contains("Title 999"), ev);
        c.open(a);
        ev.clear(); c.search("third", 1);
        ok("first search reads the original", ev.toString().contains("\\u003cmark>third"), ev);
        disk.clock = disk.time.get(a) - 1;  // a provider whose time does not change on a same-length edit
        c.edit(4, 4, "third", "fresh"); c.save(false); ev.clear(); c.search("fresh", 2);
        ok("same-size save invalidates cached text even with a coarse clock", ev.toString().contains("fresh"), ev);
        String[] hit = Core.cut("İstanbul İSTANBUL Café", new String[]{"café"});
        ok("lowercase expansion keeps offsets in the original text", hit != null && hit[1].equals("Café"), Arrays.toString(hit));
        hit = Core.cut("İstanbul", new String[]{"i\u0307stanbul"});
        ok("the expansion may be in the match", hit != null && hit[1].equals("İstanbul"), Arrays.toString(hit));
    }
}
