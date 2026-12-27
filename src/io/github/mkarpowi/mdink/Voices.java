package io.github.mkarpowi.mdink;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;

/** The device's voices, put in order and given names. Speech engines have only codes for them, such as en-us-x-iol-local. */
final class Voices {
    // Recheck after a permission dialog or a delay on the main thread.
    static boolean mayListen(Core core, String requested, String current) {
        return !requested.isEmpty() && requested.equals(current) && "1".equals(core.get("talk.voiceNotice"))
                && !"1".equals(core.get("talk.mute")) && !"1".equals(core.get("talk.off"));
    }

    /** End of the next utterance. Look back only in this chunk, preferring a complete sentence. */
    static int until(String text, int start) {
        int limit = Math.min(start + 1500, text.length());
        if (limit == text.length()) return limit;
        int space = -1;
        for (int i = limit; i >= start + 500; i--) {
            if (!Character.isWhitespace(text.charAt(i))) continue;
            if (space < 0) space = i;
            char c = text.charAt(i - 1);
            if (c == '.' || c == '?' || c == '!') return i;
        }
        if (space >= 0) return space;
        return Character.isHighSurrogate(text.charAt(limit - 1)) ? limit - 1 : limit;
    }

    static final class One {
        final String code; final Locale place; final int quality; final boolean far;  // far: made on its maker's computers
        One(String code, Locale place, int quality, boolean far) { this.code = code; this.place = place; this.quality = quality; this.far = far; }
    }

    /** Some engines say eng where others say en. */
    static String tongue(Locale l) { try { return l.getISO3Language(); } catch (MissingResourceException e) { return l.getLanguage(); } }

    private static String land(Locale l) { try { return l.getISO3Country(); } catch (MissingResourceException e) { return l.getCountry(); } }

    private static String name(Locale l) {
        for (String c : Locale.getISOCountries()) if (!l.getCountry().isEmpty() && land(new Locale("", c)).equals(land(l))) return new Locale("", c).getDisplayCountry(Locale.ENGLISH);
        return "Voice";
    }

    /** Those that read this language: [[code, "United States 2, uses the internet"], ...]. Its own country first; in each, the best ones that work without the internet. */
    static String list(List<One> all, final Locale want) {
        final Map<String, String> names = new HashMap<>();
        List<One> l = new ArrayList<>();
        for (One v : all) if (tongue(v.place).equals(tongue(want)) && !v.code.endsWith("-language")) {  // Google's name for "whichever is usual"
            l.add(v);
            if (!names.containsKey(land(v.place))) names.put(land(v.place), name(v.place));
        }
        Collections.sort(l, new Comparator<One>() { @Override public int compare(One a, One b) {
            String x = land(a.place), y = land(b.place);
            if (!x.equals(y)) return x.equals(land(want)) ? -1 : y.equals(land(want)) ? 1 : (names.get(x) + x).compareTo(names.get(y) + y);
            return a.far != b.far ? (a.far ? 1 : -1) : a.quality != b.quality ? b.quality - a.quality : a.code.compareTo(b.code);
        } });
        List<Json.Raw> r = new ArrayList<>();
        Map<String, Integer> n = new HashMap<>();
        for (One v : l) {
            String k = names.get(land(v.place));
            int i = n.containsKey(k) ? n.get(k) + 1 : 1;
            n.put(k, i);
            r.add(Json.raw(Json.list(Arrays.asList(v.code, k + " " + i + (v.far ? ", uses the internet" : "")))));
        }
        return Json.list(r);
    }
}
