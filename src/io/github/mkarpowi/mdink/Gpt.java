package io.github.mkarpowi.mdink;

import java.io.File;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** ChatGPT, on the user's own plan. */
final class Gpt extends Chat {
    private final Account account;

    Gpt(Account account, File dir) { super("ChatGPT", dir); this.account = account; }

    @Override public boolean ready() { return account.ready(); }
    String email() { return account.email(); }
    @Override String owner() { return account.history(); }
    @Override void require(String owner) throws Account.Gone { account.require(owner); }

    @Override List<String[]> fetch(String owner) throws IOException {
        List<String[]> got = new ArrayList<>();
        Object l = Json.read(try1("/models", owner)).get("models");
        if (l instanceof List) for (Object o : (List<?>) l) {
            Map<?, ?> m = (Map<?, ?>) o;
            String levels = m.get("supported_reasoning_levels") instanceof List ? m.get("supported_reasoning_levels").toString() : "";
            if ("list".equals(m.get("visibility")) && m.get("slug") instanceof String) got.add(new String[]{(String) m.get("slug"), String.valueOf(m.get("display_name")), levels.contains("effort=low") ? "low" : "", levels.contains("effort=high") ? "high" : ""});
        }
        return got;
    }

    private String try1(String path, String owner) throws IOException {
        String k = account.key("", owner);
        try { return Account.get(account.api + path, k); } catch (Account.Failed e) { if (e.status != 401) throw e; return Account.get(account.api + path, account.key(k, owner)); }
    }

    @Override String plain(Account.Failed e) {
        switch (e.code) {
            case "subscription_sharing_usage_limit_exceeded": return "You have reached a limit of your ChatGPT plan, or the one set for Emdillo";
            case "subscription_sharing_user_not_eligible": return "Your ChatGPT plan cannot be used in other apps. It takes Plus or Pro";
            case "subscription_sharing_usage_unavailable": case "subscription_sharing_user_unavailable": return "ChatGPT cannot look up your plan at the moment. Try again in a while";
            default: return e.status == 503 || e.status == 502 || e.status == 500 ? "ChatGPT is not available at the moment. Try again in a while" : "ChatGPT: " + e.getMessage();
        }
    }

    @Override String kind(Account.Failed e) { return e.code.equals("subscription_sharing_usage_limit_exceeded") ? "limit" : ""; }

    @Override String reply(Talk.Question q, String[] m, List<String[]> said, Talk.Ear ear, int n, String owner) throws IOException {
        List<Json.Raw> input = new ArrayList<>();
        for (String[] x : said) input.add(Json.raw(Json.of("role", x[0], "content", x[1])));
        String effort = q.careful ? m[3] : m[2], body = Json.of("model", m[0], "instructions", q.rules, "input", Json.raw(Json.list(input)), "store", false, "stream", true, "reasoning", effort.isEmpty() ? null : Json.raw(Json.of("effort", effort)));
        if (effort.isEmpty()) body = body.replace(",\"reasoning\":null}", "}");
        String key = account.key("", owner);
        try { return stream(open(key), body, q.id, ear, n, owner); }
        catch (Account.Failed e) { if (e.status != 401) throw e; return stream(open(account.key(key, owner)), body, q.id, ear, n, owner); }
    }

    private HttpURLConnection open(String key) throws IOException { return Account.open(account.api + "/responses", key); }

    @Override void well(HttpURLConnection c) throws IOException { Account.well(c); }

    @Override String piece(Map<String, Object> m) throws IOException {
        String type = String.valueOf(m.get("type"));
        if (type.equals("response.output_text.delta") || type.equals("response.refusal.delta")) {
            if (!(m.get("delta") instanceof String)) throw new IOException("Invalid response");
            return (String) m.get("delta");
        }
        if (type.equals("response.completed")) return END;
        if (type.equals("response.incomplete")) throw new IOException("ChatGPT stopped before the end; your text is as it was");
        if (type.equals("response.failed") || type.equals("error")) {
            Object x = m.get("response") instanceof Map ? ((Map<?, ?>) m.get("response")).get("error") : m.get("error") instanceof Map ? m.get("error") : m;
            Map<?, ?> e = x instanceof Map ? (Map<?, ?>) x : m;
            throw new Account.Failed(200, String.valueOf(e.get("code")), e.get("message") instanceof String ? (String) e.get("message") : "it stopped without a reason");
        }
        return null;
    }
}
