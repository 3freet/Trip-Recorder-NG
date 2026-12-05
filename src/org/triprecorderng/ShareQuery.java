package org.triprecorderng;

/**
 * The parameter parsing for {@link ShareProvider}'s paths: pure logic, no Android types, so it can be checked
 * with a plain {@code javac}/{@code java} run outside the SDK as well as from the provider itself.
 */
final class ShareQuery {
    private ShareQuery() {}

    /** The "limit" parameter, {@code def} if absent, {@code max} at most; a bad value throws. */
    static int parseLimit(String s, int def, int max) {
        if (s == null) return def;
        int n;
        try {
            n = Integer.parseInt(s);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("limit: " + s);
        }
        if (n <= 0 || n > max) throw new IllegalArgumentException("limit: " + s);
        return n;
    }

    /** The "since" / "after" parameter, 0 if absent; a bad value throws. */
    static long parseSince(String s) {
        if (s == null) return 0;
        long v;
        try {
            v = Long.parseLong(s);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("since/after: " + s);
        }
        if (v < 0) throw new IllegalArgumentException("since/after: " + s);
        return v;
    }

    /** A required id parameter ("trip" or "charge"); missing or blank throws. */
    static String requireId(String s, String name) {
        if (s == null || s.isEmpty()) throw new IllegalArgumentException(name + ": missing");
        return s;
    }
}
