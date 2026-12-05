package org.triprecorderng;

import android.content.Context;

import java.util.List;

/**
 * The share interface's point-based figures for a trip (seconds above 100 km/h, climb and descent, kWh per 100 km
 * by speed band): working them out needs every point of the trip, which would be slow to do at every share query
 * for a page of trips, so they are worked out once, when the trip ends, and kept with it like {@link DriveSplit}'s
 * split.
 */
final class ShareAnalysis {
    private ShareAnalysis() {}

    /** Works a trip's figures out from its (already fetched) raw stored points and sets them on it (does not
     * save); pure, so it can be checked outside the SDK too. */
    static void compute(Trip t, List<double[]> rawPoints) {
        List<double[]> pts = TripAnalysis.holdStill(rawPoints);
        t.secondsAbove100 = pts.size() < 2 ? Double.NaN : TripAnalysis.secondsAbove(pts, 100);
        double[] cd = TripAnalysis.climbDescent(TripAnalysis.altitude(pts));
        t.climbM = cd == null ? Double.NaN : cd[0];
        t.descentM = cd == null ? Double.NaN : cd[1];
        t.bandKwh = ShareQuery.bandsToText(TripAnalysis.consumptionByBand(pts));
    }

    private static final Backfill guard = new Backfill();

    /** True once a trip has been tried this run (worked out, or found to still have fewer than 2 points) --
     * lets a caller that polls often (e.g. a trip list refreshed every few seconds) stop asking for a trip
     * {@link #backfill} already gave up on this run. */
    static boolean alreadyTried(String tripId) {
        return guard.wasTried(tripId);
    }

    /**
     * Works these figures out for the ended trips that have none yet (older trips, restored ones), from their
     * stored samples. Returns how many were done, or -1 if another run was already in progress (nothing done by
     * this call, but there may be more to pick up later). Safe to call from several places.
     *
     * <p>Re-reads each trip (and re-checks it still needs this) inside a lock shared with {@link DriveSplit}, so
     * this and {@link DriveSplit#backfill} can never both write a trip from a snapshot that is missing the
     * other's just-computed figures -- {@link TripDb#upsert} replaces the whole row, so that would otherwise
     * revert whichever ran first. The same re-check also means a trip deleted after this method read it (e.g.
     * discarded as too short) is not written back.
     */
    static int backfill(Context ctx) {
        if (!guard.start()) return -1;
        int done = 0;
        try {
            TripDb db = TripDb.get(ctx);
            for (Trip t : db.all()) {
                if (!t.ended || !Double.isNaN(t.secondsAbove100)) continue;
                if (!guard.addTried(t.id)) continue;
                synchronized (db) {
                    Trip fresh = db.get(t.id);
                    if (fresh == null || !Double.isNaN(fresh.secondsAbove100)) continue;
                    List<double[]> pts = db.points(fresh.id);
                    if (pts.size() < 2) continue;
                    compute(fresh, pts);
                    db.upsert(fresh);
                    done++;
                }
            }
        } catch (Throwable x) {
            Diag.log("share analysis backfill failed", x);
        } finally {
            guard.finish();
        }
        if (done > 0) {
            Diag.log("share analysis worked out for " + done + " trip(s)");
            Prefs.touchComputedMs(ctx);
        }
        return done;
    }
}
