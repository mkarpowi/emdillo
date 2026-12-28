package io.github.mkarpowi.mdink;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;

/** Talking with Claude, with a stand-in for Anthropic's server that answers as platform.claude.com/docs says. */
public class ClaudeTest {
    static int bad;
    static void ok(String what, boolean x, Object got) { if (!x) { bad++; System.out.println("FAIL " + what + "   got: " + got); } else System.out.println("ok   " + what); }

    static final String KEY = "sk-ant-test-0123456789abcdef", OTHER = "sk-ant-test-another-key-9999", NEXT = "sk-ant-test-the-next-key-0000";  // NEXT: from the same account as KEY
    static HttpServer s; static String at;
    static final Set<String> good = Collections.synchronizedSet(new HashSet<>(Arrays.asList(KEY, OTHER, NEXT)));
    static final List<Map<String, Object>> asked = Collections.synchronizedList(new ArrayList<>());
    static final List<String> heads = Collections.synchronizedList(new ArrayList<>()), lists = Collections.synchronizedList(new ArrayList<>());
    static volatile String fault = "", say = "", end = "end_turn"; static volatile int slow; static volatile boolean gone;
    static volatile CountDownLatch hold, came; static volatile String held = "";  // held: only this key waits
    static volatile boolean newer, nameless;  // a newer Haiku has come; Anthropic does not say whose key it is

    static void send(HttpExchange x, int code, String body) throws IOException { byte[] b = body.getBytes("UTF-8"); x.sendResponseHeaders(code, b.length == 0 ? -1 : b.length); if (b.length > 0) x.getResponseBody().write(b); x.close(); }
    static String no(String type, String why) { return Json.of("type", "error", "error", Json.raw(Json.of("type", type, "message", why)), "request_id", "req_1"); }
    static String model(String id, String name, String date, String effort, boolean fallback) {
        String line = id.replaceAll("[^a-z]|claude", "");
        return "{\"lifecycle\":\"" + (line.equals("haiku") && id.contains("-3") ? "retired" : "active") + "\",\"line\":\"" + line + "\",\"type\":\"model\",\"id\":\"" + id + "\",\"display_name\":\"" + name + "\",\"created_at\":\"" + date + "\",\"max_input_tokens\":1000000,\"max_tokens\":128000,\"capabilities\":{\"effort\":" + effort + "}" + (fallback ? ",\"allowed_fallback_models\":[\"claude-opus-4-8\"]" : "") + "}";
    }
    static void event(OutputStream o, String type, String json) throws IOException { o.write(("event: " + type + "\ndata: " + json + "\n\n").getBytes("UTF-8")); o.flush(); }

    static void server() throws Exception {
        s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.setExecutor(Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
        at = "http://127.0.0.1:" + s.getAddress().getPort();
        String all = "{\"supported\":true,\"low\":{\"supported\":true},\"medium\":{\"supported\":true},\"high\":{\"supported\":true}}", none = "{\"supported\":false,\"low\":{\"supported\":false},\"high\":{\"supported\":false}}";
        s.createContext("/v1/models", x -> {
            String beta = x.getRequestHeaders().getFirst("anthropic-beta");
            lists.add(x.getRequestHeaders().getFirst("Authorization") + " " + x.getRequestHeaders().getFirst("anthropic-version") + " " + beta);
            CountDownLatch h = hold;
            if (h != null && x.getRequestHeaders().getFirst("Authorization").endsWith(held)) { came.countDown(); try { h.await(6, TimeUnit.SECONDS); } catch (InterruptedException e) { /* */ } }
            String a = x.getRequestHeaders().getFirst("Authorization");
            if (a == null || !a.startsWith("Bearer ") || !good.contains(a.substring(7))) { send(x, 401, no("authentication_error", "invalid x-api-key")); return; }
            if (!nameless) x.getResponseHeaders().set("anthropic-organization-id", a.endsWith(OTHER) ? "org-two" : "org-one");
            if (fault.startsWith("models ")) { send(x, Integer.parseInt(fault.substring(7, 10)), fault.substring(11)); return; }
            if (fault.equals("no beta") && beta != null) { send(x, 400, no("invalid_request_error", "Unexpected value(s) for the `anthropic-beta` header.")); return; }
            boolean f = beta != null;
            boolean all1 = String.valueOf(x.getRequestURI().getQuery()).contains("lifecycle[]=retired");
            send(x, 200, "{\"data\":[" + (newer ? model("claude-haiku-9", "Claude Haiku 9", "2027-04-01T00:00:00Z", all, f) + "," : "") + String.join(",", model("claude-fable-9", "Claude Fable 9", "2027-03-01T00:00:00Z", all, f), model("claude-haiku-4-5-20251001", "Claude Haiku 4.5", "2025-10-15T00:00:00Z", none, false),
                    model("claude-opus-8", "Claude Opus 8", "2026-01-01T00:00:00Z", all, f), model("claude-opus-9", "Claude Opus 9", "2027-01-01T00:00:00Z", all, f), model("claude-sonnet-9", "Claude Sonnet 9", "2027-02-01T00:00:00Z", all, f)) + (all1 ? "," + model("claude-3-5-haiku-20241022", "Claude Haiku 3.5", "2024-10-22T00:00:00Z", none, false) : "") + "],\"has_more\":false}");
        });
        s.createContext("/v1/messages", x -> { try {
            String body = GptTest.read(x.getRequestBody()), a = x.getRequestHeaders().getFirst("Authorization");
            heads.add(a + " " + x.getRequestHeaders().getFirst("anthropic-version") + " " + x.getRequestHeaders().getFirst("anthropic-beta") + " " + x.getRequestHeaders().getFirst("User-Agent"));
            if (a == null || !good.contains(a.substring(7))) { send(x, 401, no("authentication_error", "invalid x-api-key")); return; }
            Map<String, Object> m = Json.read(body); asked.add(m);
            if (fault.startsWith("http ")) { send(x, Integer.parseInt(fault.substring(5, 8)), fault.substring(9)); return; }
            List<?> in = (List<?>) m.get("messages"); String t = (String) ((Map<?, ?>) in.get(in.size() - 1)).get("content"), q = t.substring(t.lastIndexOf('\n') + 1);
            String all1 = say.isEmpty() ? "You said: " + q + " \u017c\u00f3\u0142\u0107 \ud83d\ude42" : say.equals("nothing") ? "" : say;
            x.getResponseHeaders().set("Content-Type", "text/event-stream"); x.sendResponseHeaders(200, 0); OutputStream o = x.getResponseBody();
            event(o, "message_start", "{\"type\":\"message_start\",\"message\":{\"id\":\"msg_1\",\"role\":\"assistant\",\"content\":[],\"stop_reason\":null}}");
            event(o, "content_block_start", "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"\"}}");
            event(o, "ping", "{\"type\":\"ping\"}");
            event(o, "content_block_delta", "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"SECRET THOUGHT\"}}");
            event(o, "content_block_delta", "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"signature_delta\",\"signature\":\"abc\"}}");
            event(o, "content_block_stop", "{\"type\":\"content_block_stop\",\"index\":0}");
            event(o, "content_block_start", "{\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}");
            for (int i = 0; i < all1.length(); ) {
                int e = Math.min(all1.length(), i + 7); if (e < all1.length() && Character.isLowSurrogate(all1.charAt(e))) e++;
                event(o, "content_block_delta", "{\"type\":\"content_block_delta\",\"index\":1,\"delta\":" + Json.of("type", "text_delta", "text", all1.substring(i, e)) + "}"); i = e;
                if (fault.equals("cut") && i > 7) { x.close(); return; }
                if (fault.equals("fallback") && i > 7) { fault = ""; event(o, "content_block_stop", "{\"type\":\"content_block_stop\",\"index\":1}"); event(o, "content_block_start", "{\"type\":\"content_block_start\",\"index\":2,\"content_block\":{\"type\":\"fallback\",\"from\":{\"model\":\"claude-opus-9\"},\"to\":{\"model\":\"claude-opus-4-8\"}}}"); }
                if (slow > 0) Thread.sleep(slow);
            }
            if (fault.startsWith("stream ")) { event(o, "error", fault.substring(7)); x.close(); return; }
            event(o, "content_block_stop", "{\"type\":\"content_block_stop\",\"index\":1}");
            event(o, "something_new", "{\"type\":\"something_new\",\"delta\":{\"text\":\"NOT FOR US\"}}");
            event(o, "message_delta", "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"" + end + "\",\"stop_sequence\":null},\"usage\":{\"output_tokens\":15}}");
            event(o, "message_stop", "{\"type\":\"message_stop\"}"); x.close();
        } catch (InterruptedException e) { x.close(); } catch (IOException e) { gone = true; x.close(); } });
        s.start();
    }

    /** Stands in for the encrypted file. */
    static final class Box implements Claude.Safe {
        String s; boolean broken, full; int busy;  // busy: so many times it cannot be opened now
        @Override public boolean has() { return s != null; }
        @Override public String read() throws IOException { if (busy > 0) { busy--; throw new IOException("The key cannot be read"); } return broken ? "" : s; }
        @Override public void write(String t) throws IOException { if (full) throw new IOException("This device could not keep the key"); s = t; }
        @Override public void clear() { s = null; }
    }

    static final BlockingQueue<Map<String, Object>> EV = new LinkedBlockingQueue<>();
    static Map<String, Object> done() throws InterruptedException { for (Map<String, Object> m; (m = EV.poll(8, TimeUnit.SECONDS)) != null; ) if (Boolean.TRUE.equals(m.get("done"))) return m; return new HashMap<>(); }
    static Map<String, Object> last() { return asked.get(asked.size() - 1); }
    static List<?> messages() { return (List<?>) last().get("messages"); }
    static String all() { StringBuilder b = new StringBuilder(); for (Object o : messages()) b.append(((Map<?, ?>) o).get("role")).append(": ").append(((Map<?, ?>) o).get("content")).append("\n--\n"); return b.toString(); }
    static Map<String, Object> ask(Talk t, String q, String who) throws Exception { EV.clear(); t.ask(q, who, q.equals("hello") ? "first" : "", ""); return done(); }
    static String enter(Claude c, String key) { try { return "" + c.enter(key); } catch (IOException e) { return e.getMessage(); } }

    static void key(Path w) throws Exception {
        Box box = new Box(); File talks = w.resolve("talks").toFile(); talks.mkdirs();
        Claude c = new Claude(box, talks, at);
        ok("no key: not ready, nobody's", !c.ready() && c.owner().isEmpty() && c.cachedModels().equals("[]"), c.owner());
        int n = lists.size();
        ok("not a key at all: not sent anywhere", enter(c, "hello").startsWith("That is not a whole key") && enter(c, "two words that are long enough").startsWith("That is not a whole key") && enter(c, KEY + "\nX: y").startsWith("That is not a whole key") && lists.size() == n, lists);
        ok("a wrong key: told, and not kept", enter(c, "sk-ant-wrong-0000000000000").startsWith("Claude did not accept this key") && box.s == null && !c.ready(), box.s);
        String[][] no = {{"models 403 " + no("permission_error", "Not for you."), "Claude: Not for you"}, {"models 529 " + no("overloaded_error", "Overloaded"), "not available at the moment"}, {"models 400 " + no("invalid_request_error", "This API key is not scoped to a workspace."), "Claude: This API key is not scoped to a workspace"}, {"models 200 <html>", "does not understand"}, {"models 200 {}", "true"}};
        for (int i = 0; i < 4; i++) { fault = no[i][0]; String r = enter(c, KEY); ok("could not be tried: " + no[i][1], r.contains(no[i][1]) && !r.contains(KEY) && box.s == null, r); }
        fault = ""; box.full = true; ok("the device cannot keep it: not used either", enter(c, KEY).contains("could not keep the key") && !c.ready(), ""); box.full = false;
        ok("with blanks around it, as pasted", enter(c, "  " + KEY + " \n").equals("true") && c.ready() && box.s.endsWith("\n" + KEY), box.s);
        String owner = c.owner();
        ok("sent as Anthropic wants it, with the version", lists.get(lists.size() - 1).equals("Bearer " + KEY + " 2026-10-21 server-side-fallback-2026-07-01"), lists.get(lists.size() - 1));
        ok("whose it is does not tell the key", owner.length() == 36 && !owner.contains("sk-"), owner);
        ok("the newest of each family, Opus first", c.models().equals("[[\"claude-opus-9\",\"Claude Opus 9\",\"claude-opus-8\"],[\"claude-sonnet-9\",\"Claude Sonnet 9\"],[\"claude-haiku-4-5-20251001\",\"Claude Haiku 4.5\",\"claude-3-5-haiku-20241022\"],[\"claude-fable-9\",\"Claude Fable 9\"]]"), c.models());
        Claude again = new Claude(box, talks, at);
        ok("after a restart it is there", again.ready() && again.owner().equals(owner), again.owner());
        ok("the same key once more: the same conversations", enter(again, KEY).equals("true") && again.owner().equals(owner), "");
        Files.write(talks.toPath().resolve("x"), "old".getBytes());
        ok("another key: other conversations", enter(again, OTHER).equals("true") && !again.owner().equals(owner) && talks.list().length == 0, again.owner());
        box.broken = true; Claude moved = new Claude(box, talks, at);
        ok("a key that this device cannot open: as if there were none", !moved.ready() && moved.owner().isEmpty(), ""); box.broken = false;
        for (String junk : new String[]{"", "x", "x\n", "\nx"}) { Box b = new Box(); b.s = junk; ok("damaged: none", !new Claude(b, talks, at).ready(), junk); }
        // taken away while it is still being tried
        Box b2 = new Box(); Claude late = new Claude(b2, talks, at); came = new CountDownLatch(1); hold = new CountDownLatch(1);
        FutureTask<String> f = new FutureTask<>(() -> enter(late, KEY)); new Thread(f).start(); came.await(5, TimeUnit.SECONDS); late.leave(); CountDownLatch h = hold; hold = null; h.countDown();
        ok("not wanted any more meanwhile: not kept", f.get(8, TimeUnit.SECONDS).equals("false") && b2.s == null && !late.ready(), b2.s);
        again.leave(); ok("removed: gone, also after a restart", box.s == null && !again.ready() && !new Claude(box, talks, at).ready() && again.cachedModels().equals("[]"), box.s);
        fault = "no beta"; Claude plain = new Claude(new Box(), talks, at); ok("without that trial of Anthropic's it works too", enter(plain, KEY).equals("true") && plain.models().contains("claude-opus-9"), ""); fault = "";
    }

    static void talk(Path w) throws Exception {
        Core.Out out = (n, j) -> { if (n.equals("talk")) EV.add(Json.read(j)); };
        Core core = new Core(w.resolve("app").toFile(), new CoreTest.Files2(w), out, Runnable::run, Runnable::run);
        Path note = w.resolve("n.md"), two = w.resolve("m.md"); Files.write(note, "# T\n\nThe first one.\n\nLast.\n".getBytes()); Files.write(two, "# Two\n\nOther words.\n".getBytes());
        core.open(note.toString());
        File past = w.resolve("app/talks-claude").toFile(); Box box = new Box(); Claude c = new Claude(box, past, at);
        Account nobody = new Account(w.resolve("app/chatgpt").toFile(), at, at + "/v1"); Gpt g = new Gpt(nobody, w.resolve("app/talks").toFile());
        Minds m = new Minds(core, out, Runnable::run, g, c); Talk t = new Talk(core, out, m);
        ok("ChatGPT, until somebody chooses", !m.claude() && m.now() == g && !m.ready() && m.owner().isEmpty(), "");
        core.set("talk.voiceNotice", "1"); m.choose("claude");
        ok("Claude is chosen: the voice notice comes again, for it names who hears", m.claude() && m.now() == c && core.get("talk.voiceNotice").isEmpty(), "");
        ok("no key: Talk is not linked", t.begin(2, 2).contains("\"linked\":false"), ""); Map<String, Object> r = ask(t, "early", "||claude"); ok("asked without one: the way in", "out".equals(r.get("kind")) && Boolean.TRUE.equals(r.get("bad")), r);
        enter(c, KEY); ok("ready to talk", t.begin(2, 2).contains("\"linked\":true"), "");
        r = ask(t, "hello", "|quick|claude"); ok("an answer, letter for letter, without its thoughts", r.get("say").equals("You said: hello \u017c\u00f3\u0142\u0107 \ud83d\ude42") && Boolean.FALSE.equals(r.get("bad")), r);
        Map<String, Object> q = last();
        ok("as Anthropic wants it", q.get("model").equals("claude-opus-9") && q.get("max_tokens").equals(64000.0) && Boolean.TRUE.equals(q.get("stream")) && q.get("output_config").toString().equals("{effort=low}") && ((String) q.get("system")).contains("mdink-old") && q.get("fallbacks").equals("default") && q.get("cache_control").toString().equals("{type=ephemeral}") && q.keySet().equals(new HashSet<>(Arrays.asList("model", "max_tokens", "stream", "cache_control", "system", "messages", "output_config", "fallbacks"))), q.keySet());
        ok("with key, version and trial in the headers", heads.get(heads.size() - 1).equals("Bearer " + KEY + " 2026-10-21 server-side-fallback-2026-07-01 Emdillo"), heads.get(heads.size() - 1));
        ok("with the passage, the document and the marked words", all().contains("<passage>\nThe first one.") && all().contains("<document>") && all().contains("<highlighted>\nfirst"), all());
        say = "<mdink-old>first</mdink-old><mdink-new>1st</mdink-new>\nShorter."; r = ask(t, "shorter", "claude-opus-9|careful|claude"); ok("a change, and careful", t.text().equals("The 1st one.") && r.get("say").equals("Shorter.") && last().get("output_config").toString().equals("{effort=high}"), r);
        say = ""; ask(t, "and now", "claude-opus-9|careful|claude"); ok("the talk goes on, word for word", messages().size() == 3 && all().contains("assistant: <mdink-old>first") && ((Map<?, ?>) messages().get(2)).get("role").equals("user"), all());
        r = ask(t, "small", "claude-haiku-4-5-20251001|careful|claude"); ok("a model without effort or fallback gets neither", last().get("model").equals("claude-haiku-4-5-20251001") && !last().containsKey("output_config") && !last().containsKey("fallbacks") && heads.get(heads.size() - 1).contains(" null ") && messages().size() == 1, last().keySet());
        fault = "fallback"; say = "It begins here and goes on."; r = ask(t, "sticky", "|quick|claude"); ok("another model takes over in the middle: one answer", "It begins here and goes on.".equals(r.get("say")), r); say = ""; fault = "";
        t.keep(); t.begin(-1, -1); ask(t, "again", "|quick|claude"); ok("the next talk remembers", all().contains("They: hello") && all().contains("kept your last revision"), all());
        Files.write(new File(past, "probe").toPath(), new byte[0]); new File(past, "probe").delete();
        String kept = new String(Files.readAllBytes(past.listFiles()[0].toPath()), "UTF-8"); ok("what is kept on the device has no key in it", kept.startsWith("Session " + c.owner()) && !kept.contains("sk-ant"), kept);
        ok("ChatGPT's folder has nothing of it", !w.resolve("app/talks").toFile().exists() || w.resolve("app/talks").toFile().list().length == 0, "");
        core.open(two.toString()); t.begin(-1, -1); ask(t, "hm", "|quick|claude"); ok("another document knows nothing of it", !all().contains("They: ") && all().contains("Other words"), all()); core.open(note.toString());
        t.begin(-1, -1); t.fresh(); ask(t, "anew", "|quick|claude"); ok("a new conversation", !all().contains("They: "), all());

        String[][] no = {
            {"http 402 " + no("billing_error", "x"), "no credit", "limit"}, {"http 429 " + no("rate_limit_error", "x"), "reached a limit", "limit"}, {"http 413 " + no("request_too_large", "x"), "smaller passage", ""}, {"http 529 " + no("overloaded_error", "x"), "not available at the moment", ""}, {"http 500 oops", "not available at the moment", ""},
            {"http 400 " + no("invalid_request_error", "Your credit balance is too low to access the Anthropic API. Go to Plans & Billing."), "Claude: Your credit balance is too low", "limit"}, {"http 400 " + no("invalid_request_error", "You have reached your specified API usage limits. You will regain access on 2027-01-01 at 00:00 UTC."), "regain access on 2027-01-01", "limit"},
            {"http 400 " + no("invalid_request_error", "You have reached your specified workspace API usage limits."), "workspace API usage limits", "limit"}, {"http 400 " + no("invalid_request_error", "Something else."), "Claude: Something else", ""}, {"http 418 {}", "answered with 418", ""},
            {"stream " + no("overloaded_error", "Overloaded"), "not available at the moment", ""}, {"stream " + no("strange_error", "Odd."), "Claude: Odd", ""}, {"cut", "connection to Claude was lost", ""}};
        t.begin(2, 2);
        for (String[] x : no) { fault = x[0]; say = "<mdink-text>\nAll other.\n</mdink-text>"; String was = t.text(); r = ask(t, "no", "|quick|claude"); ok("told: " + x[1], String.valueOf(r.get("say")).contains(x[1]) && x[2].equals(r.get("kind")) && Boolean.TRUE.equals(r.get("bad")) && t.text().equals(was) && !String.valueOf(r.get("say")).contains("sk-ant"), r); }
        fault = "";
        for (String[] x : new String[][]{{"refusal", "declined to answer"}, {"max_tokens", "stopped before the end"}, {"model_context_window_exceeded", "smaller passage"}}) { end = x[0]; String was = t.text(); r = ask(t, "no", "|quick|claude"); ok("stopped by " + x[0], String.valueOf(r.get("say")).contains(x[1]) && Boolean.TRUE.equals(r.get("bad")) && t.text().equals(was), r); }
        end = "end_turn"; say = "nothing"; r = ask(t, "empty", "|quick|claude"); ok("no answer is told, not kept", String.valueOf(r.get("say")).contains("said nothing"), r); say = ""; r = ask(t, "well again", "|quick|claude"); ok("and it goes on after that", String.valueOf(r.get("say")).startsWith("You said: well again") && !all().contains("assistant: \n"), r);
        String before = t.text(); say = String.join("", Collections.nCopies(1000001, "x")); int was = asked.size(); s.removeContext("/v1/messages"); String big = say;
        s.createContext("/v1/messages", x -> { x.sendResponseHeaders(200, 0); OutputStream o = x.getResponseBody(); try { event(o, "content_block_delta", "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":" + Json.of("type", "text_delta", "text", big) + "}"); } catch (IOException e) { /* it hung up */ } x.close(); });
        r = ask(t, "too much", "|quick|claude"); ok("a huge answer is stopped", String.valueOf(r.get("say")).contains("Claude sent too much text") && t.text().equals(before), String.valueOf(r.get("say")).length()); say = ""; s.stop(0);
        server(); // a new address: a new connection, the same box
        Claude c2 = new Claude(box, past, at); m = new Minds(core, out, Runnable::run, g, c2); t = new Talk(core, out, m); t.begin(2, 2);
        slow = 40; say = String.join(" ", Collections.nCopies(80, "word")); EV.clear(); gone = false; t.ask("long", "|quick|claude", "", ""); Map<String, Object> part = EV.poll(5, TimeUnit.SECONDS);
        ok("it comes bit by bit", part != null && Boolean.FALSE.equals(part.get("done")) && String.valueOf(part.get("say")).startsWith("word"), part); long t0 = System.nanoTime(); t.hush(); ok("Stop is at once", System.nanoTime() - t0 < 300000000L, "");
        for (int i = 0; i < 50 && !gone; i++) Thread.sleep(50); ok("and the line is cut: no more is paid for than was said", gone, "");
        EV.clear(); t.begin(2, 2); t.ask("long", "|quick|claude", "", ""); part = EV.poll(5, TimeUnit.SECONDS); m.choose(""); slow = 0; say = ""; Thread.sleep(300);
        boolean more = false; for (Map<String, Object> e; (e = EV.poll()) != null; ) more |= Boolean.TRUE.equals(e.get("done")) && Boolean.FALSE.equals(e.get("bad")); ok("changing to ChatGPT ends Claude's answer", part != null && !more && !m.claude(), "");
        m.choose("claude"); t = new Talk(core, out, m); t.begin(2, 2); ask(t, "before", "|quick|claude");
        good.remove(KEY); r = ask(t, "revoked", "|quick|claude"); ok("a key that was deleted at Anthropic: enter a new one", "out".equals(r.get("kind")) && String.valueOf(r.get("say")).contains("Enter a new one") && !m.ready() && t.begin(2, 2).contains("\"linked\":false"), r);
        good.add(KEY); ok("the same one works again: the conversations are still there", enter(c2, KEY).equals("true") && m.ready(), ""); t.begin(2, 2); ask(t, "back", "|quick|claude"); ok("it remembers", all().contains("They: before"), all());
        // the key is removed exactly when the first part of an answer arrives
        Talk.Question p = new Talk.Question(); p.doc = Talk.key(note.toString()); p.all = true; p.text = p.words = "private question"; final Claude c3 = c2; BlockingQueue<Thread> worker = new LinkedBlockingQueue<>(); final StringBuilder heard = new StringBuilder();
        c2.ask(p, new Talk.Ear() { boolean first = true;
            public void hear(int id, String piece) { heard.append(piece); if (first) { first = false; c3.leave(); worker.add(Thread.currentThread()); } }
            public void again(int id) { } public void done(int id, String why, String kind) { heard.append("DONE").append(why); } });
        Thread active = worker.poll(5, TimeUnit.SECONDS); if (active != null) active.join(5000);
        ok("removing the key ends the answer and leaves nothing behind", active != null && !active.isAlive() && heard.length() <= 7 && past.list().length == 0 && box.s == null && !m.ready(), heard);
        enter(c2, KEY); m.moved("a", "b"); m.fresh("none"); t.begin(2, 2); s.stop(0); r = ask(t, "alone", "|quick|claude"); ok("no network", String.valueOf(r.get("say")).contains("connection to Claude was lost"), r); ok("a new key without a network", enter(c2, OTHER).contains("no connection to Claude") && box.s.endsWith(KEY), box.s);
    }

    // ---- what a review of 0.5.1 found

    /** Everything as the app puts it together, on this device's part of the network. */
    static final class App {
        final Box box = new Box(); final File past; final Core core; final Gpt gpt; Claude claude; Minds minds; Talk talk; final Path note, home;
        final BlockingQueue<String> said = new LinkedBlockingQueue<>(); final Core.Out out = (n, j) -> { if (n.equals("talk")) EV.add(Json.read(j)); else if (n.equals("account") || n.equals("models")) said.add(n + " " + j); };
        App(Path w) throws Exception {
            home = Files.createDirectory(w); note = w.resolve("n.md"); Files.write(note, "# T\n\nThe first one.\n".getBytes()); File app = w.resolve("app").toFile(); past = new File(app, "talks-claude"); app.mkdirs();
            Files.write(new File(app, "chatgpt").toPath(), "{\"email\":\"me@example.com\",\"refresh\":\"r\",\"client\":\"c\",\"sub\":\"s\",\"history\":\"h\"}".getBytes());
            core = new Core(app, new CoreTest.Files2(w), out, Runnable::run, Runnable::run); core.open(note.toString()); gpt = new Gpt(new Account(new File(app, "chatgpt"), at, at + "/v1"), new File(app, "talks")); start();
        }
        void start() { claude = new Claude(box, past, at); minds = new Minds(core, out, Runnable::run, gpt, claude); minds.choose("claude"); talk = new Talk(core, out, minds); said.clear(); }
        /** The next thing that the page hears about the account, or "" if it hears nothing. */
        String account(int ms) throws Exception { long end = System.nanoTime() + ms * 1000000L; for (String s; (s = said.poll(Math.max(0, end - System.nanoTime()), TimeUnit.NANOSECONDS)) != null; ) if (s.startsWith("account")) return s; return ""; }
        String typed(String key) throws Exception { said.clear(); minds.enter(key); account(5000); return account(8000); }
        int known() { String[] l = past.list(); return l == null ? 0 : l.length; }
        boolean has(String key) { return box.s != null && box.s.endsWith("\n" + key); }
        void chat(String q) throws Exception { talk.begin(-1, -1); ask(talk, q, "|quick|claude"); }
    }

    static void review(Path w) throws Exception {
        Files.createDirectory(w); App a = new App(w.resolve("refused"));
        ok("a key: said when it is tried and when it is good", a.typed(KEY).contains("\"in\":true") && a.minds.ready() && a.minds.kept(), ""); a.chat("before"); ok("something to remember", a.known() == 1 && a.claude.remembers(), a.known());
        good.remove(KEY); a.start(); a.talk.begin(-1, -1); a.minds.names(); String e = a.account(0);
        ok("refused after a restart: the page hears why, before anything is asked", e.contains("\"claude\":true") && e.contains(Claude.REFUSED) && !a.minds.ready(), e); a.minds.names(); ok("once", a.account(0).isEmpty(), "");
        Map<String, Object> r = ask(a.talk, "hm", "|quick|claude"); ok("and a question says the same", String.valueOf(r.get("say")).equals(Claude.REFUSED) && "out".equals(r.get("kind")), r);
        ok("the key and what was said are still here, and can be taken away", a.minds.kept() && a.known() == 1 && a.box.s != null, a.box.s); a.minds.leave();
        ok("Remove the key removes it, also when it is refused", a.box.s == null && a.known() == 0 && !a.minds.kept() && a.account(0).contains("\"in\":false"), a.box.s); good.add(KEY);

        a = new App(w.resolve("model")); a.typed(KEY); newer = true; a.start(); a.talk.begin(-1, -1); ask(a.talk, "hm", "claude-haiku-4-5-20251001|quick|claude");
        ok("a newer Haiku has come: it takes the place of the last one, not Opus", last().get("model").equals("claude-haiku-9"), last().get("model")); ask(a.talk, "hm", "claude-3-5-haiku-20241022|quick|claude"); ok("also of one that is retired", last().get("model").equals("claude-haiku-9"), last().get("model"));
        ok("the page can tell too", a.claude.cachedModels().contains("[\"claude-haiku-9\",\"Claude Haiku 9\",\"claude-haiku-4-5-20251001 claude-3-5-haiku-20241022\"]"), a.claude.cachedModels()); ask(a.talk, "hm", "claude-gone-1|quick|claude"); ok("of no known family: the first", last().get("model").equals("claude-opus-9"), last().get("model")); newer = false;

        a = new App(w.resolve("account")); a.typed(KEY); a.chat("before"); good.remove(KEY); a.minds.now().stop(); a.start(); a.minds.names(); e = a.typed(NEXT);
        ok("a new key from the same account: the conversations go on", e.contains("\"in\":true") && e.contains("\"anew\":false") && a.known() == 1, e); a.chat("after"); ok("it remembers", all().contains("They: before"), all()); good.add(KEY);
        e = a.typed(OTHER); ok("from another account: they are gone, and that is said", e.contains("\"anew\":true") && a.known() == 0, e); a.chat("fresh"); ok("nothing of them goes there", !all().contains("before"), all());
        a = new App(w.resolve("old")); a.typed(KEY); a.chat("before"); a.box.s = a.box.s.replaceFirst(" org-one\n", "\n"); ok("(a key as 0.5.1 kept it)", a.box.s.matches("[0-9a-f-]{36}\n" + KEY), a.box.s); a.start(); String owner = a.claude.owner(); a.minds.names();
        ok("an old key learns whose it is", a.box.s.equals(owner + " org-one\n" + KEY), a.box.s); e = a.typed(NEXT); ok("and hands its conversations on", a.known() == 1 && a.claude.owner().equals(owner), e);
        nameless = true; e = a.typed(KEY); ok("not known whose: they are gone, and that is said", e.contains("\"anew\":true") && a.known() == 0, e); nameless = false;

        a = new App(w.resolve("busy")); a.typed(KEY); a.chat("before"); owner = a.claude.owner(); a.start(); a.box.busy = 1;
        ok("the device cannot open the key just now", !a.minds.ready() && a.minds.kept(), ""); ok("the next time it can", a.minds.ready() && a.claude.owner().equals(owner), a.claude.owner());
        a.start(); a.box.busy = 1; a.minds.ready(); e = a.typed(KEY); ok("the same key typed again: nothing is lost", e.contains("\"anew\":false") && a.known() == 1 && a.claude.owner().equals(owner), e);
        a.start(); a.box.busy = 99; e = a.typed(OTHER); ok("while it cannot be opened, nothing takes its place", e.contains("cannot open the key") && a.known() == 1 && a.has(KEY), e); a.box.busy = 0; ok("and it is there afterwards", a.minds.ready() && a.claude.owner().equals(owner), "");

        a.box.full = true; good.remove(KEY); a.minds.names(); e = a.typed(OTHER); ok("a new key that cannot be kept: the old one and the conversations stay", e.contains("could not keep the key") && a.known() == 1 && a.has(KEY) && a.minds.kept(), e); a.box.full = false; good.add(KEY);

        a = new App(w.resolve("slow")); a.said.clear(); came = new CountDownLatch(1); held = KEY; hold = new CountDownLatch(1); long t0 = System.nanoTime(); a.minds.enter(KEY); boolean once = System.nanoTime() - t0 < 1000000000L; came.await(5, TimeUnit.SECONDS);
        ok("a key on a bad connection: nobody waits for it", once && a.account(1000).contains("\"coming\":true") && a.account(0).isEmpty(), ""); e = a.typed(OTHER); ok("the next key is tried at once, and counts", e.contains("\"in\":true") && a.has(OTHER), e);
        good.remove(KEY); hold.countDown(); ok("what becomes of the first is of no interest any more", a.account(700).isEmpty() && a.has(OTHER) && a.minds.ready(), a.box.s); good.add(KEY); hold = null; held = "";

        a.talk.begin(-1, -1); slow = 40; say = String.join(" ", Collections.nCopies(80, "word")); EV.clear(); a.talk.ask("long", "|quick|claude", "", ""); Map<String, Object> part = EV.poll(5, TimeUnit.SECONDS); a.typed(KEY); r = done();
        ok("another key in the middle of an answer: the question ends, and says why", part != null && "The key changed. Ask again".equals(r.get("say")) && Boolean.TRUE.equals(r.get("bad")) && "".equals(r.get("kind")), r); slow = 0; say = ""; r = ask(a.talk, "again", "|quick|claude"); ok("and the next one is answered", String.valueOf(r.get("say")).startsWith("You said: again"), r);
        a.talk.begin(-1, -1); slow = 20; say = String.join(" ", Collections.nCopies(20, "word")); EV.clear(); a.talk.ask("long", "|quick|claude", "", ""); EV.poll(5, TimeUnit.SECONDS); a.typed(NEXT); r = done(); ok("one from the same account does not disturb it", Boolean.FALSE.equals(r.get("bad")) && String.valueOf(r.get("say")).endsWith("word"), r); slow = 0; say = "";

        ok("Claude has no account name to show", a.minds.email().isEmpty(), a.minds.email()); a.minds.choose(""); ok("ChatGPT has", a.minds.email().equals("me@example.com") && a.minds.kept(), a.minds.email());
    }

    public static void main(String[] x) throws Exception { Path w = Files.createTempDirectory("claude"); server(); key(w); review(w.resolve("r")); talk(Files.createDirectory(w.resolve("t"))); System.out.println("BAD " + bad); System.exit(bad > 0 ? 1 : 0); }
}
