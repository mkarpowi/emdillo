package io.github.mkarpowi.mdink;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The text of one file. Every line keeps its own ending, so a line that was not edited is written back byte for byte. */
final class Doc {
    // Count UTF-16 units with an allowance per line for the string and its references.
    private static final long HISTORY_LIMIT = 8L * 1024 * 1024;
    private long undoCost;

    private static final class Change {
        final int at; final List<String> out, in;
        final int prefix, suffix;
        final long cost;

        Change(int at, List<String> out, List<String> in) {
            this.at = at;
            int p = 0, q = 0;
            // A keystroke in a long paragraph should only keep the changed characters.
            if (out.size() == 1 && in.size() == 1) {
                String a = out.get(0), b = in.get(0);
                int n = Math.min(a.length(), b.length());
                if (n >= 4096) {
                    while (p < n && a.charAt(p) == b.charAt(p)) p++;
                    while (q < n - p && a.charAt(a.length() - 1 - q) == b.charAt(b.length() - 1 - q)) q++;
                    // Copying most of a replaced line would cost more than sharing the original.
                    if (p + q >= Math.max(a.length(), b.length()) / 2) {
                        out = Collections.singletonList(a.substring(p, a.length() - q));
                        in = Collections.singletonList(b.substring(p, b.length() - q));
                    } else p = q = 0;
                }
            }
            prefix = p; suffix = q;
            this.out = out; this.in = in;
            cost = cost(out) + cost(in);
        }

        private static long cost(List<String> lines) {
            long n = 24L * lines.size();
            for (String line : lines) n += line.length();
            return n;
        }
    }

    private final List<String> lines;
    private String cached;
    private final ArrayDeque<Change> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private String nl = "\n";
    private boolean bom;
    /** Not UTF-8: it can be read, but not written, since some letters may be guessed. */
    boolean foreign;

    /** Folder indexing needs just the text, without an editor and a copy of every line. */
    static String decode(byte[] b) { return decode(b, null); }

    private static String decode(byte[] b, Doc owner) {
        boolean bom = b.length > 2 && (b[0] & 255) == 0xEF && (b[1] & 255) == 0xBB && (b[2] & 255) == 0xBF;
        if (owner != null) owner.bom = bom;
        int skip = bom ? 3 : 0;
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(b, skip, b.length - skip)).toString();
        } catch (CharacterCodingException e) {
            if (owner != null) owner.foreign = true;
            return new String(b, Charset.forName("windows-1250"));
        }
    }

    Doc(byte[] b) {
        cached = decode(b, this);
        lines = split(cached);
        int crlf = 0, lf = 0, cr = 0;
        for (String l : lines) if (l.endsWith("\r\n")) crlf++; else if (l.endsWith("\n")) lf++; else if (l.endsWith("\r")) cr++;
        if (crlf > lf) nl = "\r\n"; if (cr > lf && cr > crlf) nl = "\r";
    }

    /** Lines with their endings; the last one has none, and may be empty. */
    private static List<String> split(String s) {
        List<String> out = new ArrayList<>();
        int a = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\n' && c != '\r') continue;
            boolean crlf = c == '\r' && i + 1 < s.length() && s.charAt(i + 1) == '\n';
            if (a == i) out.add(crlf ? "\r\n" : c == '\n' ? "\n" : "\r");
            else out.add(s.substring(a, i + (crlf ? 2 : 1)));
            if (crlf) i++;
            a = i + 1;
        }
        out.add(s.substring(a));
        return out;
    }

    private static int length(String l) {
        int n = l.length();
        while (n > 0 && (l.charAt(n - 1) == '\n' || l.charAt(n - 1) == '\r')) n--;
        return n;
    }

    private static String bare(String l) { return l.substring(0, length(l)); }

    String text() {
        if (cached != null) return cached;
        if (lines.size() == 1) return cached = lines.get(0);
        StringBuilder b = new StringBuilder();
        for (String l : lines) b.append(l);
        return cached = b.toString();
    }

    byte[] bytes() {
        byte[] t = text().getBytes(StandardCharsets.UTF_8);
        if (!bom) return t;
        byte[] b = Arrays.copyOf(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, t.length + 3);
        System.arraycopy(t, 0, b, 3, t.length);
        return b;
    }

    int size() { return lines.size(); }

    /** Lines a to z, both included, as the page sees them. */
    String source(int a, int z) {
        if (a == z && a >= 0 && a < lines.size()) return bare(lines.get(a));
        if (a == 0 && z == lines.size() - 1 && cached != null && cached.indexOf('\r') < 0) return cached;
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(a, 0); i <= z && i < lines.size(); i++) {
            String l = lines.get(i);
            if (i > a) b.append('\n');
            b.append(l, 0, length(l));
        }
        return b.toString();
    }

    private void change(int at, int gone, List<String> in) {
        for (int i = 0; i < in.size(); i++) if (in.get(i).equals("\n") && (i > 0 ? in.get(i - 1) : at > 0 ? lines.get(at - 1) : "").endsWith("\r")) in.set(i, "\r");
        while (at + gone < lines.size() && lines.get(at + gone).equals("\n") && (in.size() > 0 ? in.get(in.size() - 1) : at > 0 ? lines.get(at - 1) : "").endsWith("\r")) { in.add("\r"); gone++; }
        List<String> old = new ArrayList<>(lines.subList(at, at + gone));
        if (old.equals(in)) return;
        Change c = new Change(at, old, in);
        apply(at, gone, in);
        undo.push(c);
        undoCost += c.cost;
        // Even a single oversized replacement can always be undone.
        while (undo.size() > 1 && (undo.size() > 500 || undoCost > HISTORY_LIMIT)) undoCost -= undo.removeLast().cost;
        redo.clear();
    }

    private void apply(int at, int gone, List<String> in) {
        cached = null;
        int common = Math.min(gone, in.size());
        for (int i = 0; i < common; i++) lines.set(at + i, in.get(i));
        if (gone > common) lines.subList(at + common, at + gone).clear();
        if (in.size() > common) lines.addAll(at + common, in.subList(common, in.size()));
    }

    /** Puts new text where old was. If old is not at line a any more, nothing happens and the answer is false. */
    boolean replace(int a, int z, String old, String text) {
        if (a < 0 || z >= lines.size() || a > z || !source(a, z).equals(old)) return false;
        if (text.equals(old)) return true;
        int gone = z - a + 1;
        if (text.trim().isEmpty() && lines.size() > gone) {  // an emptied piece leaves no hole
            boolean above = a == 0 || bare(lines.get(a - 1)).trim().isEmpty(), below = z + 1 < lines.size() && bare(lines.get(z + 1)).trim().isEmpty();
            if (above && below && z + 2 < lines.size()) gone++;
            if (a + gone < lines.size()) { change(a, gone, new ArrayList<String>()); return true; }
        }
        putLines(a, z, text);
        return true;
    }

    /** Like replace, but line for line: only the lines that differ are touched, and the rest keep their endings. */
    boolean put(int a, int z, String old, String text) {
        if (a < 0 || z >= lines.size() || a > z || !source(a, z).equals(old)) return false;
        putLines(a, z, text);
        return true;
    }

    private static String[] normalized(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
    }

    private boolean same(int i, String s) {
        String l = lines.get(i);
        return length(l) == s.length() && l.startsWith(s);
    }

    /** Keep unchanged lines and their endings. Only retain the changed range for undo. */
    private void putLines(int a, int z, String text) {
        String[] n = normalized(text);
        int count = z - a + 1;
        int p = 0, q = 0;
        while (p < count && p < n.length && same(a + p, n[p])) p++;
        while (q < count - p && q < n.length - p && same(z - q, n[n.length - 1 - q])) q++;
        if (p == count && p == n.length) return;
        boolean last = z == lines.size() - 1 && q == 0;
        if (last && (p == n.length || p == count)) p--;  // the former or new final line changes its ending
        List<String> in = new ArrayList<>(n.length - p - q);
        for (int i = p; i < n.length - q; i++) {
            if (last && i == n.length - 1) in.add(n[i]);
            else if (i < count && a + i < lines.size() - 1 && same(a + i, n[i])) in.add(lines.get(a + i));
            else in.add(n[i] + nl);
        }
        change(a + p, count - p - q, in);
    }

    /** A new piece after line a (-1: at the top), with an empty line on either side. Returns the line where it starts. */
    int insert(int a, String text) {
        List<String> in = new ArrayList<>();
        int at = Math.min(a + 1, lines.size());
        boolean end = at == lines.size() || at == lines.size() - 1 && lines.get(at).isEmpty();
        if (end) {  // the last line has no ending of its own
            int gone = lines.size() - at;
            if (gone == 0) { at--; gone = 1; }
            String last = at < lines.size() ? lines.get(at) : "";
            if (!last.isEmpty()) in.add(last + nl);
            boolean gap = at > 0 && last.isEmpty() && !bare(lines.get(at - 1)).trim().isEmpty() || !last.trim().isEmpty();
            if (gap) in.add(nl);
            int start = at + in.size();
            for (String s : normalized(text)) in.add(s + nl);
            in.add("");
            change(at, gone, in);
            return start;
        }
        if (at > 0 && !bare(lines.get(at - 1)).trim().isEmpty()) in.add(nl);
        int start = at + in.size();
        for (String s : normalized(text)) in.add(s + nl);
        if (!bare(lines.get(at)).trim().isEmpty()) in.add(nl);
        change(at, 0, in);
        return start;
    }

    /** Ticks or unticks the task on a line. */
    boolean tick(int line) {
        if (line < 0 || line >= lines.size()) return false;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^([\\s>]*(?:[-*+]|\\d+[.)])\\s+(?:(?:[-*+]|\\d+[.)])\\s+)*\\[)([ xX])(\\][\\s\\S]*)$").matcher(lines.get(line));
        if (!m.matches()) return false;
        change(line, 1, new ArrayList<>(Arrays.asList(m.group(1) + (m.group(2).equals(" ") ? "x" : " ") + m.group(3))));
        return true;
    }

    /** Takes the last change back, or does it again. Returns the line it was at, or -1. */
    int step(boolean back) {
        ArrayDeque<Change> from = back ? undo : redo, to = back ? redo : undo;
        if (from.isEmpty()) return -1;
        Change c = from.pop();
        List<String> in = back ? c.out : c.in;
        if (c.prefix + c.suffix > 0) {
            String s = lines.get(c.at), part = in.get(0);
            StringBuilder b = new StringBuilder(c.prefix + part.length() + c.suffix);
            b.append(s, 0, c.prefix).append(part).append(s, s.length() - c.suffix, s.length());
            in = Collections.singletonList(b.toString());
        }
        apply(c.at, (back ? c.in : c.out).size(), in);
        undoCost += back ? -c.cost : c.cost;
        to.push(c);
        return c.at;
    }

    boolean can(boolean back) { return !(back ? undo : redo).isEmpty(); }

    int words() {
        int n = 0; boolean in = false;
        for (String l : lines) {
            for (int i = 0; i < l.length(); i++) {
                boolean w = Character.isLetterOrDigit(l.charAt(i)) || in && (l.charAt(i) == '\'' || l.charAt(i) == '’' || l.charAt(i) == '-');
                if (w && !in) n++;
                in = w;
            }
            in = false;
        }
        return n;
    }
}
