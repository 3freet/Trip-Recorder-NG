package org.triprecorderng;

/**
 * For the shell helper: BYD's app switcher force-stops an app, which also takes its accessibility entry away, so
 * neither Android nor a wake would start it again. Tells when to look whether that happened: once each time the app
 * stops asking for data after it last said "Start without BYD's switch" is on. Pure logic, no Android types.
 */
final class QuitWatch {
    /** A running recorder asks several times a second; this long without it means it is not running. */
    static final long SILENT_MS = 5_000;

    /** The last request before the silence already looked into. */
    private long lookedAt;

    /** Takes one look: the time now, when the app last asked for data (0 if never), and whether the option is on. */
    boolean tick(long now, long lastAsked, boolean on) {
        if (!on || lastAsked == 0 || lastAsked == lookedAt || now - lastAsked < SILENT_MS) return false;
        lookedAt = lastAsked;
        return true;
    }
}
