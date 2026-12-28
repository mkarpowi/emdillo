package io.github.mkarpowi.mdink;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** The real page in a real browser, with the real Core: is anything cut off, covered or off the screen? LookTest CHROME [page.css to look at instead] */
public class LookTest {
    static final Map<String, One> all = new ConcurrentHashMap<>();
    static Path here, w; static String css;

    /** One window of the page, with a Core of its own. */
    static class One {
        final List<String> ev = new ArrayList<>(), asked = new ArrayList<>(); final FakeMind mind = new FakeMind(); final Core core; final Talk talk; final Path note;
        One(String id, String state) throws IOException {
            Path notes = Files.createDirectories(w.resolve(id + "/notes")), from = here.resolve("publication/art/samples/Field notes");
            try (DirectoryStream<Path> d = Files.newDirectoryStream(from)) { for (Path p : d) Files.copy(p, notes.resolve(p.getFileName().toString())); }
            core = new Core(w.resolve(id + "/app").toFile(), new CoreTest.Files2(notes), (n, j) -> ev.add(n + "\t" + j), Runnable::run, Runnable::run);
            talk = new Talk(core, (n, j) -> ev.add(n + "\t" + j), mind);
            mind.claude = state.equals("claude") || state.equals("refused"); mind.key = state.equals("claude"); mind.refused = state.equals("refused");
            mind.in = state.equals("gpt"); mind.mail = mind.in ? "a.rather.long.address.of.somebody@department.university.example" : "";
            core.set("talk.mind", mind.claude ? "claude" : ""); core.set("talk.models", mind.ready() ? mind.names() : "[]");
            core.folder(notes.toString(), "Field notes"); note = notes.resolve("Route.md"); core.open(note.toString());
        }
        synchronized String call(String[] x) throws Exception { return x[1].equals("file") ? "=" + new String(Files.readAllBytes(note), "UTF-8") : PageTest.call(x, core, talk, mind, ev, asked, false); }
        synchronized String events() { String s = String.join("\n", ev); ev.clear(); return s; }
    }

    static void send(HttpExchange e, int code, String type, byte[] b) throws IOException { e.getResponseHeaders().set("Content-Type", type); e.getResponseHeaders().set("Cache-Control", "no-store"); e.sendResponseHeaders(code, b.length == 0 ? -1 : b.length); if (b.length > 0) e.getResponseBody().write(b); e.close(); }
    static String type(String p) { return p.endsWith(".js") ? "text/javascript; charset=utf-8" : p.endsWith(".css") ? "text/css; charset=utf-8" : p.endsWith(".html") ? "text/html; charset=utf-8" : "application/octet-stream"; }

    public static void main(String[] a) throws Exception {
        here = Paths.get(System.getProperty("mdink")); w = Files.createTempDirectory("look"); css = a.length > 1 ? a[1] : "";
        final CountDownLatch end = new CountDownLatch(1); final int[] n = {0, 0};
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); ExecutorService pool = Executors.newFixedThreadPool(4); s.setExecutor(pool);
        s.createContext("/", new HttpHandler() { @Override public void handle(HttpExchange e) throws IOException {
            String p = e.getRequestURI().getPath(), q = String.valueOf(e.getRequestURI().getQuery()); byte[] in = Account.all(e.getRequestBody());
            try {
                if (p.equals("/call")) {
                    String[] x = new String(in, "UTF-8").split("\t", -1), y = new String[x.length]; for (int i = 0; i < x.length; i++) y[i] = URLDecoder.decode(x[i], "UTF-8");
                    One o = all.get(q); String r; y[0] = "call"; try { r = o.call(y); } catch (Exception f) { r = "!!" + (f.getCause() == null ? f : f.getCause()); }
                    send(e, 200, "text/plain; charset=utf-8", (URLEncoder.encode(r, "UTF-8") + "\n" + URLEncoder.encode(o.events(), "UTF-8")).replace("+", "%20").getBytes("UTF-8"));
                } else if (p.equals("/say")) {
                    String l = new String(in, "UTF-8"); synchronized (n) { if (l.equals("end")) end.countDown(); else { n[l.startsWith("ok") ? 0 : 1]++; System.out.println(l); } } send(e, 200, "text/plain", new byte[0]);
                } else if (p.equals("/")) send(e, 200, type(".html"), "<!doctype html><meta charset=\"utf-8\"><body><script src=\"/look.js\"></script>".getBytes("UTF-8"));
                else if (p.equals("/app.js")) send(e, 200, type(p), ("parent.bridge(window,'" + q.replaceAll("[^\\w-]", "") + "')").getBytes("UTF-8"));  // a file, as the page does not allow scripts within it
                else if (p.equals("/page")) {
                    String id = q.substring(q.indexOf('.') + 1); all.put(id, new One(id, q.substring(0, q.indexOf('.')))); String h = new String(Files.readAllBytes(here.resolve("assets/page.html")), "UTF-8"), at = "<script src=\"/page.js\">";
                    if (!h.contains(at)) throw new IOException("page.html has no " + at); send(e, 200, type(".html"), h.replace(at, "<script src=\"/app.js?" + id + "\"></script>" + at).getBytes("UTF-8"));
                } else {
                    Path f = p.equals("/look.js") ? here.resolve("tests/look.js") : p.equals("/page.css") && !css.isEmpty() ? Paths.get(css) : here.resolve("assets" + p).normalize();
                    boolean is = Files.isRegularFile(f) && (p.equals("/look.js") || p.equals("/page.css") || f.startsWith(here.resolve("assets"))); send(e, is ? 200 : 404, type(p), is ? Files.readAllBytes(f) : new byte[0]);
                }
            } catch (Exception f) { System.out.println("FAIL the test itself, at " + p + ": " + f); synchronized (n) { n[1]++; } send(e, 500, "text/plain", new byte[0]); }
        } });
        s.start();
        Process c = new ProcessBuilder(a[0], "--headless", "--no-sandbox", "--disable-gpu", "--disable-dev-shm-usage", "--no-first-run", "--window-size=1400,1200", "--user-data-dir=" + w.resolve("chrome"), "--remote-debugging-port=0", "http://127.0.0.1:" + s.getAddress().getPort() + "/")  // no sandbox: it is not there in proot, and nothing but Emdillo's own page is opened
                .redirectErrorStream(true).redirectOutput(w.resolve("chrome.log").toFile()).start();
        if (!end.await(150, TimeUnit.SECONDS)) { System.out.println("FAIL Chrome did not reach the end" + (c.isAlive() ? "" : ": " + new String(Files.readAllBytes(w.resolve("chrome.log")), "UTF-8"))); n[1]++; }
        c.destroy(); if (!c.waitFor(5, TimeUnit.SECONDS)) c.destroyForcibly().waitFor(); s.stop(0); pool.shutdownNow();
        if (n[0] == 0) { System.out.println("FAIL nothing was tested"); n[1]++; }
        try (java.util.stream.Stream<Path> t = Files.walk(w)) { t.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        System.out.println(n[0] + " ok, BAD " + n[1]); System.exit(n[1] > 0 ? 1 : 0);
    }
}
