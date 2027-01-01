package com.jkbootup.objects.api;

import com.jkbootup.objects.service.ApiException;

/** One range of a Range header, as {@code from} (included) and {@code to} (excluded). */
record ByteRange(long from, long to, boolean partial) {

    /** A header that is not understood counts as absent, as HTTP asks; a range behind the end of the object is an error. */
    static ByteRange parse(String header, long size) {
        ByteRange all = new ByteRange(0, size, false);
        if (header == null || !header.matches("bytes=(\\d{1,18}-\\d{0,18}|-\\d{1,18})")) return all;
        String[] p = header.substring(6).split("-", 2);
        long from, to;
        if (p[0].isEmpty()) {
            from = Math.max(0, size - Long.parseLong(p[1]));
            to = size;
        } else {
            from = Long.parseLong(p[0]);
            long last = p[1].isEmpty() ? Long.MAX_VALUE - 1 : Long.parseLong(p[1]);
            if (last < from) return all;
            to = Math.min(size, last + 1);
        }
        if (from >= to) throw new ApiException(416, "InvalidRange", "the object has " + size + " bytes");
        return new ByteRange(from, to, true);
    }
}
