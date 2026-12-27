package io.github.mkarpowi.mdink;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Markdown and the text of a document. Arguments: files with a list of real documents to try, one path a line. */
public class TextTest {
    static int bad;
    static void ok(String name, boolean x, Object got) { if (!x) { bad++; System.out.println("FAIL " + name + "\n     got: " + String.valueOf(got).replace("\n", "\\n")); } }
    static String html(String s) { StringBuilder b = new StringBuilder(); for (Markdown.Block x : Markdown.page(s, Markdown.Links.NONE).blocks) b.append(x.html); return b.toString(); }
    static void is(String md, String want) { String h = html(md); ok(md.replace("\n", "\\n"), h.equals(want), h); }
    static void has(String md, String part) { String h = html(md); ok(md.replace("\n", "\\n") + "  has " + part, h.contains(part), h); }
    static void not(String md, String part) { String h = html(md).toLowerCase(); ok(md.replace("\n", "\\n") + "  must not have " + part, !h.contains(part), h); }

    public static void main(String[] a) throws Exception {
        is("Hello *world* and **more**", "<p>Hello <em>world</em> and <strong>more</strong></p>");
        is("a $x_1 + y_1$ b", "<p>a <span class=\"tx\">x_1 + y_1</span> b</p>");
        is("It costs $5 and $6 today", "<p>It costs $5 and $6 today</p>"); is("a \\$5 b$ c", "<p>a $5 b$ c</p>"); is("`$x$`", "<p><code>$x$</code></p>");
        is("$a\\$b$", "<p><span class=\"tx\">a\\$b</span></p>"); is("$a*b$ and $c*d$", "<p><span class=\"tx\">a*b</span> and <span class=\"tx\">c*d</span></p>");
        is("$a <b$", "<p><span class=\"tx\">a &lt;b</span></p>"); is("so $$x$$ there", "<p>so <span class=\"tx d\">x</span> there</p>");
        is("$$\na = b\n\n- c\n=\n$$", "<div class=\"tx d\">a = b\n\n- c\n=</div>"); is("$$E=mc^2$$", "<div class=\"tx d\">E=mc^2</div>"); is("text\n$$\nx\n$$\nmore", "<p>text</p><div class=\"tx d\">x</div><p>more</p>");
        is("\\(x_1*y\\) and \\[z^2\\]", "<p><span class=\"tx\">x_1*y</span> and <span class=\"tx d\">z^2</span></p>"); is("\\[\nx\n\\]", "<div class=\"tx d\">x</div>"); is("\\(open", "<p>(open</p>");
        String dollars = String.join("", Collections.nCopies(30000, "$"));
        is("cost " + dollars + " and $x$", "<p>cost " + dollars + " and <span class=\"tx\">x</span></p>");
        String open = String.join("", Collections.nCopies(5000, "\\(x\\[y"));
        is("open " + open + "\n\n\\(x\\) and \\[a=b\\]", "<p>open " + open.replace("\\", "") + "</p><p><span class=\"tx\">x</span> and <span class=\"tx d\">a=b</span></p>");
        is("a \\(open \\[x=y\\]", "<p>a (open <span class=\"tx d\">x=y</span></p>");
        is("$$x$$, then words", "<p><span class=\"tx d\">x</span>, then words</p>"); is("> $$\n> x\n> $$", "<blockquote><div class=\"tx d\">x</div></blockquote>");
        has("| a | b |\n|:-:|--:|\n| $x$ | **2** |", "<td class=\"center\"><span class=\"tx\">x</span></td><td class=\"right\"><strong>2</strong></td>");
        has("- [ ] one\n- [x] two", "data-l=\"1\" checked>two</li>"); has("```python\nx<1\n```", "<pre data-lang=\"python\"><code>x&lt;1</code></pre>"); has("> [!NOTE]\n> hi", "<b class=\"at\">Note</b><p>hi</p>");
        has("a[^1]\n\n[^1]: note *b*", "id=\"md-fn-1\"><a class=\"back\" href=\"#fr-1\">1</a><div><p>note <em>b</em></p></div>"); has("~~old~~", "<del>old</del>"); has("3. a\n4. b", "<ol start=\"3\">"); has("line  \nnext", "<br>");
        has("[a][r]\n\n[r]: https://x.y/z", "<a href=\"https://x.y/z\">a</a>"); has("# A b!\n# A b!", "id=\"md-a-b-1\""); has("# Zażółć gęślą", "id=\"md-zażółć-gęślą\""); has("![alt *t*](https://x/y.png)", "<span class=\"pic\" role=\"link\" data-h=\"https://x/y.png\">alt t</span>");
        // nothing in a document can act
        not("<script>alert(1)</script>", "alert"); not("<script>alert(1)</script>", "<script"); not("a <img src=x onerror=alert(1)> b", "onerror"); not("[x](javascript:alert(1))", "javascript"); not("[x](java\tscript:alert(1))", "href=\"java"); not("<a href=\"javascript:x\">k</a>", "javascript");
        not("<a href=' JaVaScRiPt:x'>k</a>", "javascript"); not("<iframe src=x></iframe>", "iframe"); not("<div style=\"position:fixed\" onclick=x>t</div>", "style"); not("<div onclick=x>t</div>", "onclick"); not("<style>*{display:none}</style>\n\nx", "display"); not("<form action=x><input name=q></form>", "<form"); not("<form action=x><input name=q></form>", "<input");
        not("<meta http-equiv=refresh content=0>", "<meta"); not("<base href=//x>", "<base"); not("![x](data:text/html,<script>)", "<img"); not("<svg onload=x><a href=x>t</a></svg>", "svg"); not("<p>a\n<!--\nonclick\n-->b</p>", "onclick"); not("[a](\"onmouseover=x)", "\"onmouseover"); not("$\\href{javascript:x}{y}$ <b title=\"<img src=x onerror=1>\">t</b>", "onerror");
        has("<details><summary>More</summary>\n\nx\n\n</details>", "<details open><summary>More</summary></details>"); has("<p align=\"center\"><b>T</b></p>", "<p class=\"center\"><b>T</b></p>"); has("H<sub>2</sub>O and <kbd>Ctrl</kbd>", "H<sub>2</sub>O and <kbd>Ctrl</kbd>"); has("<div>\n<p>open", "</p></div></div>");
        is("a</div> b</p> c", "<p>a b c</p>"); is("a <b>c", "<p>a <b>c</b></p>"); is("<b>a *b</b> c*", "<p><b>a <em>b c</em></b></p>"); is("x <i><b>y</i> z</b>", "<p>x <i><b>y</b></i> z</p>"); is("- a</ul></li>\n- b", "<ul><li>a</li><li>b</li></ul>"); is("a<br>b<br/>c", "<p>a<br>b<br>c</p>"); is("x <img src=\"https://a/b.png\" alt=\"k\"> y <sup>2</sup>", "<p>x <span class=\"pic\" role=\"link\" data-h=\"https://a/b.png\">k</span> y <sup>2</sup></p>");
        // A rendered external link and its handoff to Android must agree.
        for (String url : new String[]{"https://example.org/a?x=1&y=two", "http://localhost:9000/",
                "HTTPS://example.org/", "https://żółw.pl/Łódź", "https://[::1]:8080/a", "tel:+4812345",
                "mailto:hello@example.org?subject=Good%20morning"}) {
            ok("ordinary external address", Markdown.external(url), url);
        }
        for (String url : new String[]{null, "", "https:path", "https://", "https:///folder", "https://:443",
                "https://example.org:65536", "https://name@example.org/", "https://%40example.org/",
                "https://example.org\\path", "https://site.test/a\nb", "https://example.org/\u202ename",
                "mailto://example.org", "tel://number", "//example.org", "content://notes/title", "file:///note.md",
                "https://example.org/" + String.join("", Collections.nCopies(8192, "a"))}) {
            ok("non-external or invalid address", !Markdown.external(url), url);
        }
        is("[empty]()", "<p>empty</p>");
        is("[file link](<My file.md>)", "<p><a href=\"My file.md\">file link</a></p>");
        is("[web](https://name@example.org/)", "<p>web</p>");
        not("![remote](https://name@example.org/x)", "data-h");
        not("<a data:href='https://example.org/'>caption</a>", "href");
        not("<img data_src='https://example.org/x' alt='local'>", "data-h");
        has("<p><a hidden HREF='https://example.org/' title='title'>caption</a></p>", "<a href=\"https://example.org/\" title=\"title\">caption</a>");
        String reference = "[link][r] ";
        String longTarget = "https://example.org/" + String.join("", Collections.nCopies(4096, "a"));
        String repeated = String.join("", Collections.nCopies(300, reference)) + "\n\n[r]: " + longTarget;
        String bounded = html(repeated);
        ok("reference destinations have a budget but link text remains", bounded.contains("<a href=")
                && bounded.contains("link link") && bounded.length() < 1100000, bounded.length());
        is("[ambiguous](<java script:word>)", "<p>ambiguous</p>");
        ok("spaces before a header colon", Markdown.title("---\ntitle   : Name\n---").equals("Name"), "");
        // the header
        Markdown.Page p = Markdown.page("---\nid: C1\ntitle: \"The *law*\" and $x$\nlist:\n  - a\n  - b\n---\n\nText.\n", Markdown.Links.NONE);
        ok("header", p.blocks.size() == 2 && p.blocks.get(0).kind.equals("f") && p.blocks.get(0).end == 6 && p.blocks.get(1).start == 8 && p.blocks.get(0).html.contains("<h1 id=") && p.blocks.get(0).html.contains("<dt>list</dt><dd>a, b</dd>"), p.blocks.get(0).html);
        ok("title", p.title.equals("\"The law\" and x"), p.title); ok("title of a list", Markdown.title("---\ntitle: 'It''s'\n---\n").equals("It's"), Markdown.title("---\ntitle: 'It''s'\n---\n")); ok("title from a heading", Markdown.title("x\n\n# Big *one* #\n").equals("Big *one*"), Markdown.title("x\n\n# Big *one* #\n"));
        ok("a rule is no header", !Markdown.page("---\n\ntext\n---\n", Markdown.Links.NONE).blocks.get(0).kind.equals("f"), ""); ok("json", Json.quote("a\"\\\n\u2028<\ud800x\ud83d\ude00").equals("\"a\\\"\\\\\\n\\u2028\\u003c\\ud800x\ud83d\ude00\""), Json.quote("a\"\\\n\u2028<\ud800x\ud83d\ude00"));
        String header = "\uFEFF ---\rid: 4\r\n...\n";
        String setext = "~~~\r# hidden\n~~~\r\nTitle\r===";
        ok("title across mixed endings", Markdown.title(header + setext).equals("Title"), Markdown.title(header + setext));
        ok("invalid header rewinds to the first heading", Markdown.title("---\n# H\n---\n# Other").equals("H"), "");
        String limit = "---\ntitle: T\n" + String.join("", Collections.nCopies(197, "#\n"));
        ok("header closes at line 200", Markdown.title(limit + "---").equals("T"), "");
        ok("header too long", Markdown.title(limit + "#\n---\n# H").equals("H"), "");
        p = Markdown.page(header + "\nHi\r\n\rBye", Markdown.Links.NONE);
        ok("mixed header keeps line numbers", p.blocks.size() == 3 && p.blocks.get(1).start == 4 && p.blocks.get(2).start == 6, p.blocks.size());

        String longTitle = "Learn" + String.join("", Collections.nCopies(2000, " ")) + "C#";
        ok("a long title with a literal hash", Markdown.title("## " + longTitle + " ###   \n").equals(longTitle), "");
        ok("a title without closing hashes", Markdown.title("# C#\n").equals("C#"), "");

        // editing leaves everything else alone
        Doc d = new Doc("one\r\n\r\ntwo\nthree\r\n\r\nfour".getBytes()); ok("edit", d.replace(2, 3, "two\nthree", "two\nTHREE\nmore") && d.text().equals("one\r\n\r\ntwo\nTHREE\r\nmore\r\n\r\nfour"), d.text());
        ok("stale", !d.replace(2, 3, "two\nthree", "x"), d.text()); d.step(true); ok("undo", d.text().equals("one\r\n\r\ntwo\nthree\r\n\r\nfour"), d.text()); d.step(false); ok("redo", d.text().contains("THREE"), d.text()); d.step(true);
        ok("remove", d.replace(2, 3, "two\nthree", "") && d.text().equals("one\r\n\r\nfour"), d.text()); d.step(true); ok("last line", d.replace(5, 5, "four", "five") && d.text().endsWith("\r\n\r\nfive"), d.text());
        for (String[] t : new String[][]{{"", "-1", "new\n"}, {"a", "0", "a\n\nnew\n"}, {"a\n", "0", "a\n\nnew\n"}, {"a\n\nb\n", "0", "a\n\nnew\n\nb\n"}, {"a\nb\n", "0", "a\n\nnew\n\nb\n"}, {"a\n\n", "0", "a\n\nnew\n\n"}, {"a\n", "-1", "new\n\na\n"}, {"a\n\n\n", "1", "a\n\nnew\n\n"}}) {
            d = new Doc(t[0].getBytes()); int at = d.insert(Integer.parseInt(t[1]), "new"); ok("insert into " + t[0], d.text().equals(t[2]) && d.source(at, at).equals("new"), d.text() + " at " + at); d.step(true); ok("and back", d.text().equals(t[0]), d.text());
        }
        String mixed = "a\r\nb\nc\r\nd\r\n";
        d = new Doc(mixed.getBytes());
        ok("whole-file edits keep unchanged interior endings", d.replace(0, 4, d.source(0, 4), "A\nb\nc\nD\n") && d.text().equals("A\r\nb\nc\r\nD\r\n"), d.text());
        d.step(true); ok("restore all endings", d.text().equals(mixed), d.text());
        for (int line : new int[]{0, 1}) {
            d = new Doc("a\r\nb\r\n".getBytes());
            int at = d.insert(line, "one\r\ntwo\rthree");
            Doc again = new Doc(d.bytes());
            ok("pasted line endings match after reopening", d.size() == again.size() && d.source(at, at + 2).equals("one\ntwo\nthree") && again.source(at, at + 2).equals(d.source(at, at + 2)), d.text());
            d.step(true); ok("undo paste", d.text().equals("a\r\nb\r\n"), d.text());
            d.step(false); ok("redo paste", d.text().equals(again.text()), d.text());
        }
        d = new Doc("- [ ] a\n1. [x] b\n> - [ ] c\n[ ] no".getBytes()); ok("ticks", d.tick(0) && d.tick(1) && d.tick(2) && !d.tick(3) && d.text().equals("- [x] a\n1. [ ] b\n> - [x] c\n[ ] no"), d.text());
        byte[] bom = "\uFEFF# T\n".getBytes(StandardCharsets.UTF_8); ok("byte order mark", Arrays.equals(new Doc(bom).bytes(), bom) && new Doc(bom).text().equals("# T\n"), ""); ok("other encodings are read only", new Doc(new byte[]{'z', (byte) 0xB3, 'o'}).foreign && new Doc(new byte[]{'z', (byte) 0xB3, 'o'}).text().equals("zło"), "");

        history();

        // any edit anywhere: the rest of the file stays, undo brings it all back, and the page is the same as when read afresh
        Random r = new Random(7); String[] bits = {"a\n", "\n", "\r\n", "# h\n", "- x\n", "$$\n", "```\n", "> q\r\n", "z", "| a |\n", "1. k\r\n", "\r"};
        for (int k = 0; k < 4000; k++) {
            StringBuilder b = new StringBuilder(); for (int i = r.nextInt(14); i > 0; i--) b.append(bits[r.nextInt(bits.length)]);
            d = new Doc(b.toString().getBytes()); String t0 = d.text(); ok("same bytes", t0.equals(b.toString()), b); int n = 0;
            for (int e = 0; e < 4; e++) {
                String t = d.text(); int x = r.nextInt(d.size()), y = x + r.nextInt(d.size() - x); String o = d.source(x, y), w = r.nextInt(5) == 0 ? "" : r.nextBoolean() ? "new\n\nlines" : o + "!";
                String head = String.join("", t.split("(?<=\n)|(?<=\r)(?!\n)", -1)); if (r.nextInt(3) == 0) { d.insert(x - 1, "ins"); ok("inserted", d.text().contains("ins"), d.text()); } else { ok("replaced", d.replace(x, y, o, w) && (w.isEmpty() || d.text().replaceAll("\r\n?", "\n").contains(w)), d.text()); }
                for (Markdown.Block q : Markdown.page(d.text(), Markdown.Links.NONE).blocks) ok("lines of a block", q.start <= q.end && q.end < d.size(), q.start + "-" + q.end + " of " + d.size() + " in " + d.text());
            }
            while (d.step(true) >= 0) n++;
            ok("all undone", d.text().equals(t0), d.text() + " / " + t0);
        }
        // real documents
        int files = 0, math = 0, untitled = 0; long time = 0, slow = 0; List<String> tex = new ArrayList<>();
        for (String list : a) for (String f : Files.readAllLines(Paths.get(list))) {
            if (f.isEmpty()) continue;
            byte[] raw = Files.readAllBytes(Paths.get(f)); d = new Doc(raw); if (!d.foreign) ok("bytes of " + f, Arrays.equals(d.bytes(), raw), "");
            long t = System.nanoTime(); p = Markdown.page(d.text(), Markdown.Links.NONE); t = System.nanoTime() - t; time += t; slow = Math.max(slow, t); files++; if (p.title.isEmpty()) untitled++;
            int last = -1; Set<Integer> seen = new HashSet<>();
            for (Markdown.Block x : p.blocks) {
                ok("order in " + f, x.start > last && x.end >= x.start, x.start + " after " + last); last = x.end; for (int i = x.start; i <= x.end; i++) seen.add(i);
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("class=\"tx( d)?\">([^<]*)<").matcher(x.html); while (m.find()) { math++; tex.add((m.group(1) == null ? "i" : "d") + m.group(2).replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&").replace("\n", " ")); }
            }
            for (int i = 0; i < d.size(); i++) if (!d.source(i, i).trim().isEmpty() && !seen.contains(i)) ok("every line is on the page, " + f, false, "line " + (i + 1) + ": " + d.source(i, i));
        }
        if (files > 0) { System.out.println(files + " real files, " + math + " formulas, " + untitled + " without a title; " + time / files / 1000 + " µs a file, slowest " + slow / 1000000 + " ms"); Files.write(Paths.get("formulas.txt"), new LinkedHashSet<>(tex)); }
        System.out.println("BAD " + bad); System.exit(bad > 0 ? 1 : 0);
    }

    static void history() {
        String half = String.join("", Collections.nCopies(5000, "a"));
        String[] versions = {half + half, half + "😅" + half, half + "😉" + half, "x" + half + "😉" + half, half, half + "!"};
        Doc d = new Doc((versions[0] + "\r\nend").getBytes(StandardCharsets.UTF_8));
        for (int i = 1; i < versions.length; i++) ok("edit long line", d.replace(0, 0, versions[i-1], versions[i]), i);
        for (int i = versions.length - 2; i >= 0; i--) ok("undo long line", d.step(true) == 0 && d.text().equals(versions[i] + "\r\nend"), i);
        for (int i = 1; i < versions.length; i++) ok("redo long line", d.step(false) == 0 && d.text().equals(versions[i] + "\r\nend"), i);

        String paragraph = half + half + half;
        d = new Doc(paragraph.getBytes(StandardCharsets.UTF_8));
        for (int i = 0; i < 320; i++) ok("small change to long line", d.put(0, 0, d.text(), paragraph + i), i);
        for (int i = 0; i < 320; i++) ok("small changes fit in history", d.step(true) == 0, i);
        ok("original long line", d.text().equals(paragraph), d.text().length());

        d = new Doc(new byte[0]);
        char[] chars = new char[256 * 1024];
        for (int i = 0; i < 20; i++) {
            Arrays.fill(chars, (char) ('a' + i));
            ok("large replacement", d.put(0, 0, d.text(), new String(chars)), i);
        }
        int kept = 0;
        while (d.step(true) >= 0) kept++;
        int restored = 'a' + 19 - kept;
        ok("history drops the oldest bulky changes", kept > 0 && kept < 20 && d.text().charAt(0) == restored, kept);
        ok("redo then branch", d.step(false) == 0 && d.put(0, 0, d.text(), "new") && !d.can(false), "");
        ok("undo branch", d.step(true) == 0 && d.text().charAt(0) == restored + 1, kept);
    }
}
