package org.triprecorderng;

import android.content.Context;
import android.content.SharedPreferences;

/** Small app settings. */
final class Prefs {
    private Prefs() {}

    /** True when this copy of the app runs in the main Android user (not BYD's secondary-display user). */
    static boolean isMainUser() {
        return android.os.Process.myUid() / 100000 == 0;
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("triprecng", Context.MODE_PRIVATE);
    }

    /** Boot counter of the Android system (changes on every real restart); -1 if unavailable. */
    static int currentBootCount(Context c) {
        try {
            return android.provider.Settings.Global.getInt(c.getContentResolver(), "boot_count", -1);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Called by the boot receiver: remembers that the system delivered the start broadcast this boot. */
    static void markBootReceiverRan(Context c) {
        sp(c).edit().putInt("boot_seen_v2", currentBootCount(c)).apply();
    }

    /**
     * Notes the first run after an install or update. BYD resets the app's "disable background"
     * switch whenever the package is installed or replaced, so the boot at which that happened
     * cannot show whether auto-start works.
     */
    static void noteRun(Context c) {
        try {
            long updated = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime;
            SharedPreferences p = sp(c);
            if (p.getLong("last_update", -1) != updated) {
                p.edit().putLong("last_update", updated).putInt("update_boot", currentBootCount(c)).apply();
            }
        } catch (Throwable ignored) {
            // cosmetic only
        }
    }

    static final int AUTOSTART_OK = 0;
    static final int AUTOSTART_UNKNOWN = 1;
    static final int AUTOSTART_BLOCKED = 2;

    /**
     * Did the car start the app by itself after the last restart? A start through "Start without BYD's switch" this
     * boot settles it, as that switch does not depend on BYD's. Otherwise an install or update in the current boot
     * comes first: BYD switched its "Disable background Apps" setting back on then, so what the earlier start of this
     * boot showed no longer counts, and nothing is confirmed until the next restart.
     */
    static int autoStartHealth(Context c) {
        SharedPreferences p = sp(c);
        int starterBoot = autoStartService(c) ? p.getInt("starter_boot", -2) : -2;
        return healthFor(currentBootCount(c), p.getInt("boot_seen_v2", -2), p.getInt("update_boot", -2), starterBoot);
    }

    /**
     * The decision itself: current boot count, the boot at which the start broadcast last arrived, the boot of the
     * last install, the boot at which "Start without BYD's switch" last started the recorder.
     */
    static int healthFor(int boot, int broadcastBoot, int installBoot, int starterBoot) {
        if (boot < 0) return AUTOSTART_UNKNOWN;
        if (starterBoot == boot) return AUTOSTART_OK;
        if (installBoot == boot) return AUTOSTART_UNKNOWN;
        if (broadcastBoot == boot) return AUTOSTART_OK;
        return AUTOSTART_BLOCKED;
    }

    /** The user's choice of "Start without BYD's switch" (see {@link AutoStart}). Off by default. */
    static boolean autoStartService(Context c) {
        return sp(c).getBoolean("auto_start_service", false);
    }

    static void setAutoStartService(Context c, boolean on) {
        sp(c).edit().putBoolean("auto_start_service", on).apply();
    }

    /** Called when "Start without BYD's switch" started the recorder. */
    static void markStarterRan(Context c) {
        sp(c).edit().putInt("starter_boot", currentBootCount(c)).apply();
    }

    static boolean linkConsented(Context c) {
        return sp(c).getBoolean("link_consent", false);
    }

    static void setLinkConsented(Context c) {
        sp(c).edit().putBoolean("link_consent", true).apply();
    }

    /** How long the question about the Vehicle data link stays quiet after it was asked. */
    private static final long LINK_QUESTION_EVERY_MS = 7L * 24 * 60 * 60 * 1000;

    /**
     * Whether it is time to ask about the Vehicle data link: the first opening after an install or an update (they
     * change the package's update time), and again after a week; never at every opening.
     */
    static boolean linkQuestionDue(Context c) {
        SharedPreferences p = sp(c);
        if (p.getLong("link_asked_for", -1) != installStamp(c)) return true;
        return System.currentTimeMillis() - p.getLong("link_asked_at", 0) >= LINK_QUESTION_EVERY_MS;
    }

    static void setLinkAsked(Context c) {
        sp(c).edit().putLong("link_asked_for", installStamp(c)).putLong("link_asked_at", System.currentTimeMillis()).apply();
    }

    private static long installStamp(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Whether the optional "vehicle data link" (ADB helper) is switched on. Off by default. */
    static boolean linkEnabled(Context c) {
        return sp(c).getBoolean("link_enabled", false);
    }

    static void setLinkEnabled(Context c, boolean on) {
        sp(c).edit().putBoolean("link_enabled", on).apply();
    }

    /** Whether each finished trip is also written to the backup folder. On by default. */
    static boolean autoBackup(Context c) {
        return sp(c).getBoolean("auto_backup", true);
    }

    static void setAutoBackup(Context c, boolean on) {
        sp(c).edit().putBoolean("auto_backup", on).apply();
    }

    /** The last battery level the recorder saw and when ({percent, wall ms}), or null if never. */
    static double[] lastSoc(Context c) {
        SharedPreferences p = sp(c);
        if (!p.contains("last_soc_wall")) return null;
        return new double[]{Double.longBitsToDouble(p.getLong("last_soc_bits", 0)), p.getLong("last_soc_wall", 0)};
    }

    static void setLastSoc(Context c, double soc, long wallMs) {
        sp(c).edit().putLong("last_soc_bits", Double.doubleToLongBits(soc)).putLong("last_soc_wall", wallMs).apply();
    }

    /** Real distance over integrated speedometer distance; starts at the measured default and is refined. */
    static double speedScale(Context c) {
        String s = sp(c).getString("speed_scale", "");
        try {
            double v = Double.parseDouble(s);
            return v >= 0.85 && v <= 1.1 ? v : JourneyTracker.DEFAULT_SCALE;
        } catch (NumberFormatException e) {
            return JourneyTracker.DEFAULT_SCALE;
        }
    }

    static void setSpeedScale(Context c, double v) {
        sp(c).edit().putString("speed_scale", String.valueOf(v)).apply();
    }

    /** Whether the Tweaks screen's "keep data roaming on" is switched on. Off by default. */
    static boolean keepRoaming(Context c) {
        return sp(c).getBoolean("keep_roaming", false);
    }

    static void setKeepRoaming(Context c, boolean on) {
        sp(c).edit().putBoolean("keep_roaming", on).apply();
    }

    /** Whether the Tweaks screen's "keep AVAS off" is switched on. Off by default. */
    static boolean keepAvasOff(Context c) {
        return sp(c).getBoolean("keep_avas_off", false);
    }

    static void setKeepAvasOff(Context c, boolean on) {
        sp(c).edit().putBoolean("keep_avas_off", on).apply();
    }

    /** Whether the Tweaks screen's blind-spot cameras (a side camera in a window while a turn signal is on) are on. Off by default. */
    static boolean blindSpot(Context c) {
        return sp(c).getBoolean("blind_spot", false);
    }

    static void setBlindSpot(Context c, boolean on) {
        sp(c).edit().putBoolean("blind_spot", on).apply();
    }

    /** What the blind-spot window shows: {@link SideCamera#VIEW_SIDE} (the car's own side view, rebuilt) or the fisheye. */
    static int blindSpotView(Context c) {
        return sp(c).getInt("blind_spot_view", SideCamera.VIEW_SIDE);
    }

    static void setBlindSpotView(Context c, int view) {
        sp(c).edit().putInt("blind_spot_view", view).apply();
    }

    /** Whether the picture is the fisheye while the car is in P, whatever {@link #blindSpotView} says. Off by default. */
    static boolean blindSpotFisheyeInPark(Context c) {
        return sp(c).getBoolean("blind_spot_fisheye_park", false);
    }

    static void setBlindSpotFisheyeInPark(Context c, boolean on) {
        sp(c).edit().putBoolean("blind_spot_fisheye_park", on).apply();
    }

    /** Whether the left signal's picture goes to the instrument cluster instead of the centre screen. Off by default. */
    static boolean blindSpotCluster(Context c) {
        return sp(c).getBoolean("blind_spot_cluster", false);
    }

    static void setBlindSpotCluster(Context c, boolean on) {
        sp(c).edit().putBoolean("blind_spot_cluster", on).apply();
    }

    /** Whether the blind-spot pictures only show while the speed is inside {@link #blindSpotSpeedRange}. Off by default: any speed. */
    static boolean blindSpotSpeedLimit(Context c) {
        return sp(c).getBoolean("blind_spot_speed_limit", false);
    }

    static void setBlindSpotSpeedLimit(Context c, boolean on) {
        sp(c).edit().putBoolean("blind_spot_speed_limit", on).apply();
    }

    /** The lowest and the highest speed, in km/h, at which the blind-spot pictures show up; a highest speed of {@link SpeedRange#TOP} has no limit. */
    static int[] blindSpotSpeedRange(Context c) {
        SharedPreferences p = sp(c);
        return SpeedRange.clamp(p.getInt("blind_spot_speed_min", SpeedRange.DEFAULT_MIN),
                p.getInt("blind_spot_speed_max", SpeedRange.DEFAULT_MAX));
    }

    static void setBlindSpotSpeedRange(Context c, int min, int max) {
        int[] r = SpeedRange.clamp(min, max);
        sp(c).edit().putInt("blind_spot_speed_min", r[0]).putInt("blind_spot_speed_max", r[1]).apply();
    }

    /** Where the blind-spot window was last left on the centre screen, as {x, y} in 2560 x 1440 pixels, or null. */
    static int[] blindSpotPlace(Context c) {
        SharedPreferences p = sp(c);
        if (!p.contains("blind_spot_x")) return null;
        return new int[]{p.getInt("blind_spot_x", 0), p.getInt("blind_spot_y", 0)};
    }

    static void setBlindSpotPlace(Context c, int x, int y) {
        sp(c).edit().putInt("blind_spot_x", x).putInt("blind_spot_y", y).apply();
    }

    /** Whether the modem is rebooted by itself when both mobile connections are down with no signal. Off by default. */
    static boolean autoModemReboot(Context c) {
        return sp(c).getBoolean("auto_modem_reboot", false);
    }

    static void setAutoModemReboot(Context c, boolean on) {
        sp(c).edit().putBoolean("auto_modem_reboot", on).apply();
    }

    /** Whether the Tweaks screen's daytime running lights tweak (off while the gearbox is in P) is on. Off by default. */
    static boolean daytimeLightsOffWhenParked(Context c) {
        return sp(c).getBoolean("daytime_lights_off_parked", false);
    }

    static void setDaytimeLightsOffWhenParked(Context c, boolean on) {
        sp(c).edit().putBoolean("daytime_lights_off_parked", on).apply();
    }

    /** Whether trips store their GPS route and event positions. On by default. */
    static boolean recordRoute(Context c) {
        return sp(c).getBoolean("record_route", true);
    }

    static void setRecordRoute(Context c, boolean on) {
        sp(c).edit().putBoolean("record_route", on).apply();
    }

    /**
     * Whether {@link ShareProvider} answers the shell user's (adb shell) read-only queries for the trip and
     * charging data this app has recorded, routes included. Off by default.
     */
    static boolean shareShell(Context c) {
        return sp(c).getBoolean("share_shell", false);
    }

    static void setShareShell(Context c, boolean on) {
        sp(c).edit().putBoolean("share_shell", on).apply();
    }

    /**
     * The time (ms) of the last change that can change a computed column of {@link ShareProvider} for a row
     * already recorded, without that row's own {@code last_update_ms} changing: a new build's first start, a
     * change in Setting of anything a computed column uses (an energy price, the currency), or {@link
     * ShareAnalysis#backfill} or {@link DriveSplit#backfill} finishing some of its one-time work. A reader that sees
     * it change rereads the lists.
     */
    static long computedMs(Context c) {
        return sp(c).getLong("computed_ms", 0);
    }

    static void touchComputedMs(Context c) {
        sp(c).edit().putLong("computed_ms", System.currentTimeMillis()).apply();
    }

    /** Bumps {@link #computedMs} the first time a build with this version name runs: its computed columns may be
     * worked out differently from an older build's. Safe to call on every start. */
    static void noteVersionForComputed(Context c) {
        String v;
        try {
            v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return;
        }
        if (v == null) return;
        SharedPreferences p = sp(c);
        if (!v.equals(p.getString("computed_version", null))) {
            p.edit().putString("computed_version", v).apply();
            touchComputedMs(c);
        }
    }

    // ---- energy prices for the cost calculator: what the user typed, NaN if nothing (Cost applies defaults) ----
    static double elecPriceSet(Context c) {
        return price(c, "price_elec");
    }

    static double fuelPriceSet(Context c) {
        return price(c, "price_fuel");
    }

    private static double price(Context c, String key) {
        String s = sp(c).getString(key, "");
        try {
            double v = Double.parseDouble(s);
            return v > 0 ? v : Double.NaN;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    static String currency(Context c) {
        return sp(c).getString("price_currency", "OMR");
    }

    /** "stable", "dev", or "" when never chosen (then the update check follows the installed build's channel). */
    static String updateChannel(Context c) {
        return sp(c).getString("update_channel", "");
    }

    static void setUpdateChannel(Context c, String channel) {
        sp(c).edit().putString("update_channel", channel).apply();
    }

    // ---- the auto-start reminder: "Don't show again" still reminds on every 15th opening ----------

    static final int MUTED_REMINDER_EVERY = 15;

    static boolean autoStartAlertMuted(Context c) {
        return sp(c).getBoolean("autostart_alert_muted", false);
    }

    /** Muting (or un-muting) starts the count of openings from zero. */
    static void setAutoStartAlertMuted(Context c, boolean muted) {
        sp(c).edit().putBoolean("autostart_alert_muted", muted).putInt("autostart_muted_opens", 0).apply();
    }

    /** True when this opening, the n-th since the count started, is the one that reminds again. */
    static boolean mutedReminderDue(int openingsBefore) {
        return openingsBefore + 1 >= MUTED_REMINDER_EVERY;
    }

    /**
     * Counts one opening of the app while the reminder is muted. Returns true on every 15th opening
     * (the count then starts again), when the reminder must be shown after all.
     */
    static boolean countMutedOpening(Context c) {
        int before = sp(c).getInt("autostart_muted_opens", 0);
        boolean due = mutedReminderDue(before);
        sp(c).edit().putInt("autostart_muted_opens", due ? 0 : before + 1).apply();
        return due;
    }

    /** Empty text clears a price, which then falls back to the default. */
    static void setPrices(Context c, String elec, String fuel, String currency) {
        sp(c).edit().putString("price_elec", elec).putString("price_fuel", fuel)
                .putString("price_currency", currency.isEmpty() ? "OMR" : currency).apply();
        touchComputedMs(c);
    }
}
