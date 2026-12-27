package io.github.mkarpowi.mdink;

import java.util.regex.Pattern;

/** Shared checks on the wire representation, before Android resolves a URI or the page reads a setting. */
final class Access {
    private Access() { }

    private static final Pattern AUTHORITY = Pattern.compile("(?:[0-9]{1,10}@)?[A-Za-z0-9_][A-Za-z0-9_.-]{0,254}");
    private static final Pattern SETTING = Pattern.compile("tree|theme|face|order|pin|dock|size\\.(compact|sideways|medium|expanded)|talk\\.(answers|claude|hello|mute|off|tongue|voice|voiceNotice|with|read\\.[a-z]{2,3})");
    private static final Pattern FONT = Pattern.compile("(?:font/BaskervilleF-[A-Za-z]+\\.otf|katex/fonts/KaTeX_[A-Za-z0-9_-]+\\.woff2)");

    static boolean clean(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); i++) if (Character.isISOControl(text.charAt(i))) return false;
        return true;
    }

    // SAF IDs are opaque and can include escaped slashes, spaces and Unicode. Do not decode them
    // or let literal tabs and line breaks turn a single address into multiple saved records.
    static boolean content(String id) {
        if (id == null || id.length() > 65536 || !id.startsWith("content://") || id.indexOf('\\') >= 0 || !clean(id)) return false;
        int end = 10;
        while (end < id.length() && "/?#".indexOf(id.charAt(end)) < 0) end++;
        return end < id.length() && id.charAt(end) == '/' && AUTHORITY.matcher(id).region(10, end).matches();
    }

    static boolean setting(String key) {
        return key != null && key.length() <= 32 && SETTING.matcher(key).matches();
    }

    static boolean readable(String key) {
        return setting(key) || "folder".equals(key) || "folder.name".equals(key) || "talk.models".equals(key) || "talk.mind".equals(key);
    }

    // Only the root can return HTML. No documents, policies or other bundled files as scripts.
    static String resourceType(String path, boolean main) {
        if (main) return "/".equals(path) ? "text/html" : null;
        if (path == null || path.length() < 2 || path.length() > 4096 + 5 || !path.startsWith("/") || !clean(path)) return null;
        String name = path.substring(1);
        switch (name) {
            case "page.css": case "katex/katex.min.css": return "text/css";
            case "page.js": case "diagram.js": case "highlight.min.js": case "katex/katex.min.js": return "text/javascript";
        }
        if (FONT.matcher(name).matches()) return name.endsWith(".otf") ? "font/otf" : "font/woff2";
        if (!name.startsWith("doc/") || name.indexOf('\\') >= 0 || name.endsWith("/") || name.contains("//")
                || name.contains("/./") || name.contains("/../")) return null;
        switch (name.substring(name.lastIndexOf('.') + 1).toLowerCase(java.util.Locale.ROOT)) {
            case "png": return "image/png";
            case "jpg": case "jpeg": return "image/jpeg";
            case "gif": return "image/gif";
            case "webp": return "image/webp";
            case "avif": return "image/avif";
            case "bmp": return "image/bmp";
            case "svg": return "image/svg+xml";
            default: return null;
        }
    }
}
