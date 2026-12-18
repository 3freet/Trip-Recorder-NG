package org.triprecorderng;

/**
 * For the shell helper, which outlives the car's kill of the app at ignition-off: tells when the head unit has just
 * woken (the ignition came back, or the unit slept), so the helper can make sure the recorder is running again.
 * Pure logic, no Android types.
 */
final class WakeWatch {
    /**
     * When to look, after a wake: soon, then twice more in case that start did not happen or did not last. The first
     * look leaves the car's data a moment to settle and needs the ignition read as on.
     */
    static final long[] CHECK_AFTER_MS = {3_000, 15_000, 60_000};
    private static final long SLEPT_MS = 5_000;

    private long lastElapsed = -1;
    private long lastUptime;
    private Boolean wasOn;
    private long wokeAt = -1;
    private int next;

    /**
     * Takes one look at the two clocks (elapsed counts deep sleep, uptime does not) and the power level (NaN or 255
     * when unreadable). True when it is time to make sure the recorder runs: never while the ignition reads off.
     */
    boolean tick(long elapsed, long uptime, double power) {
        boolean known = !Double.isNaN(power) && power != 255;
        boolean on = known && TripEnd.ignitionOn(power);
        boolean woke = lastElapsed >= 0 && (elapsed - lastElapsed) - (uptime - lastUptime) > SLEPT_MS;
        if (known) {
            if (Boolean.FALSE.equals(wasOn) && on) woke = true;
            wasOn = on;
        }
        lastElapsed = elapsed;
        lastUptime = uptime;
        if (woke) {
            wokeAt = elapsed;
            next = 0;
        }
        if (wokeAt < 0 || next >= CHECK_AFTER_MS.length || elapsed - wokeAt < CHECK_AFTER_MS[next]) return false;
        boolean first = next == 0;
        next++;
        return first ? on : !known || on;
    }
}
