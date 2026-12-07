package com.jkbootup.sync.core;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.regex.Pattern;

/** File paths inside a user's space: absolute, '/'-separated, case-sensitive, Unicode NFC. Folders are implied by the paths, there are no folder records. */
public final class Paths {
    public static final Pattern DEVICE = Pattern.compile("[A-Za-z0-9._-]{1,32}");

    private Paths() {}

    /** @throws IllegalArgumentException with a message fit for the client */
    public static String normalize(String raw) {
        if (raw == null || raw.isEmpty()) throw new IllegalArgumentException("path is required");
        String p = Normalizer.normalize(raw, Normalizer.Form.NFC);
        if (p.length() > 1024) throw new IllegalArgumentException("path is longer than 1024 characters");
        if (!p.startsWith("/")) throw new IllegalArgumentException("path must start with /");
        if (p.endsWith("/")) throw new IllegalArgumentException("path must name a file, not a folder");
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (c < 0x20 || c == 0x7f || c == '\\') throw new IllegalArgumentException("path contains a control character or backslash");
        }
        for (String seg : p.substring(1).split("/", -1)) {
            if (seg.isEmpty()) throw new IllegalArgumentException("path has an empty segment");
            if (seg.equals(".") || seg.equals("..")) throw new IllegalArgumentException("path may not contain . or ..");
            if (seg.length() > 255) throw new IllegalArgumentException("a path segment is longer than 255 characters");
        }
        return p;
    }

    /** {@code /docs/report.txt} → {@code /docs/report (conflicted copy from laptop 2026-12-07).txt}; {@code attempt} 2.. adds a number. */
    public static String conflictedCopy(String path, String device, LocalDate day, int attempt) {
        int slash = path.lastIndexOf('/');
        String dir = path.substring(0, slash + 1), name = path.substring(slash + 1);
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
        return dir + stem + " (conflicted copy from " + device + " " + day + (attempt > 1 ? " " + attempt : "") + ")" + ext;
    }
}
