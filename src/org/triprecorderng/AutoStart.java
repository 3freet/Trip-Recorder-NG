package org.triprecorderng;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.provider.Settings;

/**
 * "Start without BYD's switch": {@link AutoStartService}, listed in the system's accessibility services, starts the
 * recorder at boot and after an update; the Vehicle data link's helper asks {@link AutoStartProvider} after a wake.
 * BYD's "Disable background Apps" switch stops neither. Offered only while the data link is on.
 */
final class AutoStart {
    static final String SERVICE_CLASS = "org.triprecorderng.AutoStartService";
    private static final String PERMISSION = "android.permission.WRITE_SECURE_SETTINGS";

    interface Done {
        /** {@code failure} is null when it worked. Called on a background thread. */
        void done(String failure);
    }

    /** True while it is being switched on. */
    static volatile boolean busy;

    private AutoStart() {}

    static boolean offered(Context c) {
        return Prefs.linkEnabled(c);
    }

    static boolean wanted(Context c) {
        return Prefs.autoStartService(c);
    }

    /**
     * Switched on and, as far as the app can tell, in place. Whether Android has the service running just now is not
     * asked: the car's ignition-off kill leaves it stopped, and then the helper is what starts the app.
     */
    static boolean working(Context c) {
        HelperLauncher.State link = HelperLauncher.state();
        return wanted(c) && offered(c) && listed(c)
                && link != HelperLauncher.State.FAILED && link != HelperLauncher.State.WAITING_FOR_APPROVAL;
    }

    /**
     * Switches it on: once, the permission to change secure settings is taken through the loopback ADB (the shell
     * user may give it), then the service is added to the list.
     */
    static void enable(Context ctx, final Done done) {
        final Context app = ctx.getApplicationContext();
        busy = true;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                String failure = enableNow(app);
                busy = false;
                done.done(failure);
            }
        }, "auto-start-on");
        t.setDaemon(true);
        t.start();
    }

    private static String enableNow(Context app) {
        try {
            if (!permitted(app)) {
                AdbLoopback.Result r = new AdbLoopback(app).runShell(
                        "pm grant --user 0 " + app.getPackageName() + " " + PERMISSION + " 2>&1", 20_000);
                Diag.log("auto start: grant: " + r.status + " " + r.detail + " | " + r.output.trim());
                if (r.status == AdbLoopback.Status.UNREACHABLE) {
                    return L.t("the car's network debugging (ADB) is not ready yet");
                }
                if (r.status == AdbLoopback.Status.WAITING_FOR_APPROVAL || r.status == AdbLoopback.Status.REFUSED) {
                    return L.t("debugging request was not accepted yet");
                }
                if (!permitted(app)) {
                    String why = r.status == AdbLoopback.Status.OK ? r.output.trim() : r.detail;
                    return why.isEmpty() ? "pm grant: " + r.status : why;
                }
            }
            Prefs.setAutoStartService(app, true);
            list(app, true);
            return null;
        } catch (Throwable t) {
            Diag.log("auto start: switching on failed", t);
            Prefs.setAutoStartService(app, false);
            return t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    static void disable(Context c) {
        boolean was = wanted(c);
        Prefs.setAutoStartService(c, false);
        if (!was && !listed(c)) return;
        Diag.log("auto start: switched off");
        try {
            list(c, false);
        } catch (Throwable t) {
            Diag.log("auto start: could not change the list", t);
            AutoStartService.turnOff();
        }
    }

    /**
     * At each start of the app with it on: puts a removed entry back (a force-stop removes it). An entry that is there
     * is left alone, also when the car's ignition-off kill left the service stopped: Android starts it again after the
     * next restart or update.
     */
    static void ensure(Context c) {
        try {
            if (!wanted(c)) return;
            if (!offered(c)) {
                disable(c);
                return;
            }
            if (!permitted(c)) {
                Diag.log("auto start: the permission to change secure settings is gone");
                return;
            }
            if (!listed(c)) list(c, true);
        } catch (Throwable t) {
            Diag.log("auto start: check failed", t);
        }
    }

    /** A start that came through the new way (the accessibility service or the helper). */
    static void startRecorder(Context c, String by) {
        if (!RecorderService.live.running) {
            Diag.log("auto start: recorder started by the " + by);
            Prefs.markStarterRan(c);
        }
        c.startForegroundService(new Intent(c, RecorderService.class));
    }

    static boolean listed(Context c) {
        return ServiceList.contains(read(c), c.getPackageName(), SERVICE_CLASS);
    }

    private static boolean permitted(Context c) {
        return c.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED;
    }

    private static String read(Context c) {
        String v = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return v == null ? "" : v;
    }

    /** Adds or removes our own entry, leaving the others' as they are. Turns accessibility on, never off. */
    private static synchronized void list(Context c, boolean add) {
        ContentResolver r = c.getContentResolver();
        String before = read(c);
        String after = add ? ServiceList.with(before, c.getPackageName(), SERVICE_CLASS)
                : ServiceList.without(before, c.getPackageName(), SERVICE_CLASS);
        Settings.Secure.putString(r, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, after);
        if (add && Settings.Secure.getInt(r, Settings.Secure.ACCESSIBILITY_ENABLED, 0) != 1) {
            Settings.Secure.putInt(r, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        }
        Diag.log("auto start: accessibility services " + before + " -> " + after);
    }
}
