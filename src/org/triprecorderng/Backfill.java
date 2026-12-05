package org.triprecorderng;

import java.util.HashSet;
import java.util.Set;

/** The "run me once at a time, skip a trip already tried this run" guard {@link DriveSplit#backfill} and
 * {@link ShareAnalysis#backfill} each keep their own copy of. */
final class Backfill {
    private boolean running;
    private final Set<String> tried = new HashSet<>();

    /** True if this call may proceed (and is now the one running); false if another call already is. */
    synchronized boolean start() {
        if (running) return false;
        running = true;
        return true;
    }

    synchronized void finish() {
        running = false;
    }

    /** True the first time this id is seen in this run of the app (one that turns out to have no samples stays
     * unworked out; do not look at it again). */
    synchronized boolean addTried(String id) {
        return tried.add(id);
    }

    /** True once {@link #addTried} has seen this id, without adding it. */
    synchronized boolean wasTried(String id) {
        return tried.contains(id);
    }
}
