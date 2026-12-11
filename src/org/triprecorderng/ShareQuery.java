package org.triprecorderng;

/**
 * Parameter parsing and small derived values for {@link ShareProvider}'s paths: pure logic, no Android types, so
 * it can be checked with a plain {@code javac}/{@code java} run outside the SDK as well as from the provider and
 * {@link TripDb} themselves.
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

    /** The "offset" parameter, 0 if absent; a bad value throws. */
    static int parseOffset(String s) {
        if (s == null) return 0;
        int v;
        try {
            v = Integer.parseInt(s);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("offset: " + s);
        }
        if (v < 0) throw new IllegalArgumentException("offset: " + s);
        return v;
    }

    /** "trip_counter" when a trip's shown distance came from the car's journey counter, else "speed". */
    static String distanceSource(double journeyAccKm) {
        return JourneyTracker.trusted(journeyAccKm) ? "trip_counter" : "speed";
    }

    /** A speed-band array (one entry per {@code TripAnalysis.BAND_NAMES}, NaN where a band has no value), joined
     * by commas with an empty place for a NaN entry, as {@code Trip.bandKwh} and the share interface's
     * {@code kwh_per_100km_by_band} both hold it. Null stays null (no array at all, not merely one with nothing
     * in it). */
    static String bandsToText(double[] bands) {
        if (bands == null) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bands.length; i++) {
            if (i > 0) sb.append(',');
            if (!Double.isNaN(bands[i])) sb.append(bands[i]);
        }
        return sb.toString();
    }
}
