package io.github.mkarpowi.mdink;

import java.util.Collections;

/** Platform-independent checks shared by the Android full and offline variants. */
public final class AccessTest {
    private static int checks;
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    private static void invalid(String json) {
        try { Json.read(json); }
        catch (IllegalArgumentException expected) { checks++; return; }
        throw new AssertionError("accepted invalid JSON");
    }

    public static void main(String[] args) {
        for (String id : new String[]{"content://org.example.files/tree/dir%2Fhome/document/dir%2Fhome%2FA%20B.md",
                "content://10@org.example.file_provider/photo/3", "content://a/é?view=text#p"})
            check(Access.content(id), "valid content address");
        for (String id : new String[]{null, "", "content:", "content:///x", "content://example.org", "content://a:b/n",
                "file:///example.md", "http://example.org/document", "content://a?b/c", "content://#a/b",
                "content://a\\b/c", "content://a%2fb/c", "content://a@b/x", "content://a/b\nc", "content://a/b\tc",
                "content://a/b\0", "content://a/" + String.join("", Collections.nCopies(65536, "x"))})
            check(!Access.content(id), "invalid content address");

        check("text/html".equals(Access.resourceType("/", true)), "root document");
        for (String path : new String[]{"/page.js", "/diagram.js", "/highlight.min.js", "/katex/katex.min.js",
                "/page.css", "/katex/katex.min.css", "/katex/fonts/KaTeX_Size1-Regular.woff2",
                "/font/BaskervilleF-BoldItalic.otf", "/doc/a..b.jpg", "/doc/旅行/Day 1.PNG", "/doc/map.svg"}) {
            check(Access.resourceType(path, false) != null, path);
            check(Access.resourceType(path, true) == null, "resource as document");
        }
        for (String path : new String[]{null, "/", "/page.html", "/other.js", "/doc/a.js", "/doc/a.html",
                "/doc/a.md", "/doc/../a.svg", "/doc/a\\b.png", "/doc//a.bmp", "/doc/a\nb.jpg", "/font/other.otf",
                "/privacy.txt", "/notices.txt", "/katex/fonts/../katex.min.js"})
            check(Access.resourceType(path, false) == null, "invalid subresource");
        for (String k : new String[]{"folder", "folder.name", "talk.models", "talk.mind"})
            check(Access.readable(k) && !Access.setting(k), "read-only preference");
        for (String k : new String[]{"theme", "size.expanded", "talk.read.en", "talk.voiceNotice", "talk.claude", "tree"})
            check(Access.readable(k) && Access.setting(k), "user preference");
        for (String k : new String[]{null, "", "recent", "last", "at.test", "talk.private", "size.unknown"})
            check(!Access.readable(k) && !Access.setting(k), "private preference");

        check(Json.read(" {\"x\":-0.15e+2,\"ok\":true,\"s\":\"a\\/b\"}\t").get("x").equals(-15.0), "valid JSON");
        for (String json : new String[]{"{\"a\":null,\"a\":true}", "{\"a\":{\"b\":1,\"\\u0062\":2}}",
                "{\"a\":\"\\x31\"}", "{\"a\":\"\\u+012\"}", "{\"a\":\"\n\"}", "{}\0", "\f{}", "{\"n\":1e9999}",
                "{\"n\":01}", "{\"n\":+1}", "{\"n\":.5}", "{\"n\":2.}"}) invalid(json);
        invalid("{\"a\":[" + String.join(",", Collections.nCopies(100001, "0")) + "]}");
        System.out.println("Access and JSON checks passed: " + checks);
    }
}
