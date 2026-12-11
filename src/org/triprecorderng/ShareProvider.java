package org.triprecorderng;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.UriMatcher;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Process;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Read-only interface for a program running as Android's shell user (uid 2000, the user of {@code adb shell}) on
 * this head unit to read the trip and charging data this app has recorded, routes included. Nothing is sent over
 * the network; this only answers a local {@code content://} query from the same device. Off until the user turns
 * on "Share trip data with the shell user" in Setting ({@link Prefs#shareShell}). Meant for another program on
 * the head unit, running as the shell user, to integrate with this app's data; a permitted query logs which path
 * was asked for (never the data, and not a refused one) to the app's own diagnostic log, at most one line a
 * minute per path, with a count of how many times it was asked for in that stretch, so steady polling cannot
 * fill the log while the user can still tell whether and when something has been reading through it.
 *
 * <p>This is a contract, not the database: every column here is mapped from {@link TripDb} inside this class, so
 * the database is free to change without breaking a reader. Raw values are exactly as the app stores them (times
 * in ms since the epoch, distances in km, speeds in km/h, energy in kWh, fuel in litres, positions in decimal
 * degrees); a value the app never recorded for that row is a null column, not zero. Computed values are taken
 * from the same app code the trip and charging pages use ({@link Trip}, {@link Charge}, {@link TripEnergy} via
 * {@link EnergyLoader}, {@link Cost}), so a reader never has to recompute anything, and never recomputes
 * differently from what the pages show.
 *
 * <p>Left out as internal bookkeeping, not facts about a trip: the trip's running accumulators
 * {@code journey_acc} and {@code journey_last} (the car's own journey counter and its last reading, kept only so
 * a restart of the app can carry on mid-trip). Everything else {@link TripDb} stores is in the contract below.
 *
 * <p>{@code schema} in {@code info} is this contract's version, starting at 1. A later change that only adds a
 * column or a path keeps the number; anything that changes the meaning of an existing column or removes one
 * raises it.
 *
 * <h3>Paths</h3>
 * <ul>
 * <li>{@code info} &ndash; one row: {@code schema} (int), {@code app_version} (text, this build's version name),
 *     {@code trips}, {@code charges}, {@code points}, {@code charge_points}, {@code events} (int, row counts),
 *     {@code newest_update_ms} (int, the largest {@code last_update_ms} over trips and charges, 0 if there is
 *     neither), {@code recording} (0/1, whether a trip is open right now), {@code computed_ms} (int, see below),
 *     {@code cost_shown} (0/1, {@link Cost#enabled}: whether the app shows a cost at all; while this is 0 a reader
 *     should hide every cost figure in this contract: {@code cost_total} / {@code cost_driving} /
 *     {@code cost_electric} / {@code cost_fuel}, charges' {@code cost}, {@code stats_days} / {@code stats_months}'
 *     {@code cost} and {@code attainment}'s {@code total_cost}), {@code min_mode_km} (real,
 *     {@link TripEnergy#MIN_MODE_KM}: the least
 *     distance in a mode -- hybrid, electric -- for a figure over it to mean anything), {@code currency} (text,
 *     {@link Prefs#currency}: what every cost figure in this contract is in).
 * <li>{@code trips?since=<ms>&limit=<n>} &ndash; trips with {@code last_update_ms} greater than {@code since}
 *     (default 0), ordered by {@code last_update_ms} then {@code id}, at most {@code limit} rows (default 500, at
 *     most 1000). A trip still being recorded is included, and is answered again, with a later
 *     {@code last_update_ms}, as it grows.
 * <li>{@code charges?since=<ms>&limit=<n>} &ndash; the same paging over charges.
 * <li>{@code points?trip=<id>&after=<ts>&limit=<n>} &ndash; a trip's recorded points with {@code ts} greater than
 *     {@code after} (default 0), ordered by {@code ts}, at most {@code limit} rows (default 500, at most 5000).
 * <li>{@code events?trip=<id>} &ndash; a trip's hard acceleration / braking events, ordered by {@code ts}.
 * <li>{@code event_types} &ndash; what an event's {@code type} means: {@code type}, {@code name}.
 * <li>{@code charge_points?charge=<id>&after=<ts>&limit=<n>} &ndash; a charge's recorded points, the same paging
 *     as {@code points}.
 * <li>{@code ids} &ndash; {@code kind} ({@code "trip"} or {@code "charge"}) and {@code id}, for every trip and
 *     charge that exists; lets a reader notice one it had was deleted here.
 * <li>{@code advice_types} &ndash; {@code code} and {@code text} (English), the tip behind each code
 *     {@code trips.advice} can hold.
 * <li>{@code speed_bands} &ndash; {@code index} and {@code name}, the speed bands of {@code trips.kwh_per_100km_by_band}.
 * <li>{@code stats_days?offset=<n>&limit=<n>} &ndash; one row for every calendar day that has at least one trip,
 *     oldest first, at most {@code limit} rows (default 500, at most 1000) after skipping {@code offset}
 *     (default 0, at most 2147483647). The Statistics page's own sums and ready figures for that day. The list is
 *     worked out afresh at every query and {@code info} does not say how long it is: the newest rows (the ones the
 *     Statistics page charts) come last, so read to the end; a trip deleted or restored, or a time-zone change,
 *     between two pages shifts the rows after it, so read in one query where possible or key rows by {@code day}.
 * <li>{@code stats_months?offset=<n>&limit=<n>} &ndash; the same, one row per calendar month.
 * <li>{@code attainment} &ndash; the Attainment page's level, records and totals, one row per figure listed
 *     below (not every line of the page: its "% driven electric" is not among them).
 * </ul>
 *
 * <p>{@code info.computed_ms} is the time (ms) of the last change that can change a computed column below for a
 * row already recorded, without that row's own {@code last_update_ms} changing: a new build's first start, a
 * change in Setting of anything a computed column uses (an energy price, the currency), or a one-time backfill on
 * older trips finishing ({@code seconds_above_100} / {@code climb_m} / {@code descent_m} /
 * {@code kwh_per_100km_by_band}, or the driving/parked split by {@link DriveSplit}). A reader that sees it change
 * rereads the lists.
 *
 * <p>{@code stats_days}, {@code stats_months} and {@code attainment} are worked out from all trips at every query,
 * and their rows for past days change without any row of theirs saying so: when a trip is added, changes or is
 * deleted (an older trip's deletion need not move {@code newest_update_ms}), when {@code computed_ms} moves, and
 * when the head unit's time zone changes (every trip is placed again; nothing in {@code info} moves). Re-read them
 * whenever {@code info.trips}, {@code newest_update_ms} or {@code computed_ms} changes and when the time zone
 * changes, or simply on every refresh.
 *
 * <h3>Columns of a trip row</h3>
 * Raw, from the {@code trips} table: {@code id}, {@code start_ms}, {@code end_ms}, {@code last_update_ms},
 * {@code ended} (0/1), {@code mode} ({@code "ignition"} or {@code "motion"}), {@code distance_km} (the distance
 * shown: the car's journey counter when it was available, else the speed-integrated figure),
 * {@code speed_integrated_km} (always the speed-integrated figure, a few percent above the real distance),
 * {@code odo_start_km}, {@code odo_end_km}, {@code moving_s}, {@code idle_s}, {@code max_speed_kmh},
 * {@code soc_start_pct}, {@code soc_end_pct}, {@code elec_start_kwh}, {@code elec_end_kwh}, {@code hard_accel},
 * {@code hard_brake} (counts), {@code start_lat}, {@code start_lon}, {@code end_lat}, {@code end_lon},
 * {@code fuel_start_l}, {@code fuel_end_l}, {@code ev_start_km}, {@code ev_end_km}, {@code hev_start_km},
 * {@code hev_end_km}, {@code drive_kwh}, {@code drive_s} (energy and time of the driving alone, as last worked
 * out by {@link DriveSplit}; null until that has run for this trip).
 * <p>Computed, as the trip's own pages show them: {@code duration_s}, {@code driving_s}, {@code parked_s},
 * {@code avg_speed_kmh}, {@code odo_delta_km}, {@code energy_kwh} (whole-trip net), {@code drive_energy_kwh},
 * {@code parked_energy_kwh}, {@code kwh_per_100km} (driving only), {@code whole_kwh_per_100km} (parked time
 * included), {@code fuel_l}, {@code fuel_per_100km}, {@code ev_km}, {@code hev_km}, {@code soc_used_pct},
 * {@code hybrid} (0/1, the engine drove a good part of the way), {@code electric_kwh_per_100km},
 * {@code hybrid_l_per_100km}, {@code charged_pct}, {@code charged_kwh} (what the engine and regeneration put
 * back into the battery while driving), {@code energy_traced} (0/1, whether the figures above came from the full
 * battery-trace replay or, not ready yet for a very fresh hybrid trip, only the counters-only estimate),
 * {@code cost_total}, {@code cost_driving}, {@code currency}, {@code score} ({@link Stats#score}, null under 0.5
 * km), {@code advice} ({@link Advice#codesForTrip}, codes joined by commas, see {@code advice_types}; empty when
 * the trip's page shows none), {@code distance_source} ({@code "trip_counter"} or {@code "speed"}, which of them
 * {@code distance_km} came from), {@code seconds_above_100} (null under 2 points), {@code climb_m},
 * {@code descent_m} (the Elevation chart's summary, null without altitude), {@code kwh_per_100km_by_band} (the
 * Efficiency chart's bars, see {@code speed_bands}, numbers joined by commas with an empty place for a band with
 * no value, null where the chart shows none). The last four need every point of the trip, so they are worked out
 * once, when the trip ends (null until then, and for a trip still being recorded), not at every query.
 * {@code cost_electric} ({@link Cost#elec}), {@code cost_fuel} ({@link Cost#fuel}): the trip page's "Electricity
 * cost" / "Fuel cost", null where the page shows neither (see {@code info.cost_shown}).
 *
 * <h3>Columns of a charge row</h3>
 * Raw: {@code id}, {@code start_ms}, {@code end_ms}, {@code last_update_ms}, {@code ended}, {@code soc_start_pct},
 * {@code soc_end_pct}, {@code kwh_signal} (the car's own reading; null where it never gives one for that charge,
 * but {@code 0.0} where it reported exactly zero &ndash; a real reading, not a missing one),
 * {@code max_power_kw}, {@code gun} (2 AC, 3 DC, 4 both, 0 unknown, as the car reports it), {@code lat},
 * {@code lon}, {@code partial} (0 seen in full, 1 part missed, 2 only the before/after levels are known, the unit
 * having slept through it).
 * <p>Computed: {@code duration_s}, {@code soc_gained_pct}, {@code type_name} ({@code "AC"}, {@code "DC"},
 * {@code "AC+DC"} or empty), {@code partial_flag}, {@code window_only} (0/1, decoded from {@code partial}),
 * {@code energy_kwh} (the car's own signal when it gives a usable one, else the percentage gained times kWh per
 * percent learned from this app's own trips), {@code energy_is_estimate} (0/1), {@code cost}, {@code currency}.
 *
 * <h3>Columns of a point</h3>
 * {@code ts}, {@code lat}, {@code lon}, {@code alt}, {@code gps_speed_kmh}, {@code car_speed_kmh} (null where the
 * vehicle data link was not giving one), {@code bearing_deg}, {@code soc_pct}, {@code elec_kwh} (the last two
 * null on an older trip recorded before the battery trace was kept).
 *
 * <h3>Columns of an event</h3>
 * {@code ts}, {@code type} (0 hard acceleration, 1 hard braking &ndash; see {@code event_types}), {@code lat},
 * {@code lon}, {@code value_ms2} (the acceleration reached, m/s&sup2;).
 *
 * <h3>Columns of a charge point</h3>
 * {@code ts}, {@code soc_pct}, {@code power_kw}.
 *
 * <h3>Columns of a {@code stats_days} / {@code stats_months} row</h3>
 * {@code day} (text, {@code "YYYY-MM-DD"}) or {@code month} (text, {@code "YYYY-MM"}), {@code start_ms} (int, ms:
 * that day's or month's local midnight / first day). Sums over the trips that started in it, with the same
 * per-trip conditions {@link Stats#series} uses where it adds the same thing up: {@code trips},
 * {@code distance_km}, {@code drive_s} (the sum of {@code trips.driving_s}, not of {@code trips.drive_s}: a trip
 * whose driving/parked split is not known yet counts its whole duration), {@code energy_kwh} / {@code energy_km}
 * (the sum of {@code trips.drive_energy_kwh}, not {@code trips.energy_kwh}, and of the distance, over the trips
 * of at least 0.5 km that have one), {@code electric_kwh} / {@code electric_km} (the same, over the trips
 * {@link Stats#electricOnly} counts as electric), {@code score_sum} / {@code scored}, {@code cost} /
 * {@code cost_trips}, {@code fuel_l} / {@code fuel_trips}, {@code hybrid_fuel_l} / {@code hybrid_km},
 * {@code co2_kg} / {@code co2_trips} (as {@link Stats#co2Avoided}, but not clamped to 0 here -- see below). Then
 * the ready figures {@link Stats#series} itself gives for the period, null where it shows nothing:
 * {@code kwh_per_100km}, {@code electric_kwh_per_100km} (not an aggregate of {@code trips.electric_kwh_per_100km}),
 * {@code score_avg}, {@code l_per_100km_hybrid}.
 *
 * <p>Every ready figure is the sum of its numerator over the sum of its denominator (e.g. {@code kwh_per_100km}
 * = {@code energy_kwh / energy_km * 100}; {@code l_per_100km_hybrid} needs {@code hybrid_km} to be at least
 * {@code info.min_mode_km}), so adding up a range of days' sums and dividing gives what {@code series} would show
 * for that whole range. {@code co2_kg} is likewise left unclamped per day/month so that it can be summed over a
 * range first; only the sum over the whole range a reader cares about should then be floored at 0, matching
 * {@link Stats#co2Avoided}'s own total. The Statistics page's side card is not this: over the bars it shows,
 * leaving out those at 0 or below, it gives the total (distance, trips, cost, fuel) or the lowest (the other
 * charts), the plain average of the bars, and the highest.
 *
 * <p>Where a daylight-saving change falls at local midnight, the Statistics chart, for up to two weeks after it (a
 * year on the monthly chart), starts its bars from before the change at 01:00 instead of midnight, while these
 * rows always follow the real calendar day, so there the two can differ. On a day whose midnight happens twice,
 * {@code start_ms} is the second one, so the trips of that day's first hour start before it: place a trip by its
 * local date, not by comparing it with {@code start_ms}.
 *
 * <h3>Columns of an {@code attainment} row</h3>
 * {@code key} (text, stable), {@code title} (text, the English title the page shows -- more than one row can
 * share a title, where the page shows them under one heading), {@code value} (real,
 * null where the page shows nothing), {@code unit} (text), {@code text} (text, null for most rows), {@code trip}
 * (text, the trip id behind a record, else null), {@code at_ms} (int, that trip's {@code start_ms}, else null),
 * {@code mode} (text, {@code "electric"} or {@code "hybrid"} as the page's prefix, else null), {@code count} (int,
 * a row's own count where the page keeps one, else null):
 * <ul>
 * <li>the level: {@code level} ({@code value} the level's number from 1, {@code count} how many levels there
 *     are, {@code text} the level's English name), {@code total_km}, {@code km_to_next_level} (null at the top
 *     level), {@code level_fraction} (0 to 1).
 * <li>records, each with its {@code trip} and {@code at_ms}: {@code longest_trip} (km), {@code longest_drive}
 *     (s: the trip with the longest driving time, shown -- as the page shows it -- as its whole
 *     {@code duration_s}),
 *     {@code top_speed} (km/h), {@code most_efficient} (kWh/100km), {@code most_efficient_electric} (kWh/100km,
 *     {@code mode} always {@code "electric"}), {@code best_fuel_economy} (L/100km, {@code mode} always
 *     {@code "hybrid"}), {@code best_score} (points).
 * <li>totals: {@code total_trips}, {@code total_drive_s}, {@code total_cost} ({@code unit} the currency),
 *     {@code fuel_used_l} ({@code count} the trips it is over), {@code fuel_economy_hybrid} (L/100km, null where
 *     the page shows "--"; from {@link Stats#totals}, the sums the page itself shows, which are not quite
 *     {@code stats_days}/{@code stats_months}'s {@code hybrid_fuel_l} / {@code hybrid_km} -- see the paragraph
 *     below), {@code co2_avoided_kg} ({@code count} the trips it is over), {@code co2_trees_per_year}
 *     ({@code count} null: the same trips as {@code co2_avoided_kg}'s; the page shows both on the one row).
 * </ul>
 *
 * <p>{@code fuel_economy_hybrid} and {@code stats_days}/{@code stats_months}'s {@code hybrid_fuel_l} /
 * {@code hybrid_km} look like the same idea but are not quite: {@link Stats#series} counts a trip toward them
 * once it has a fuel reading and at least 1 km in hybrid mode, fuel included even where it is 0; the Attainment
 * page's own total ({@link Stats#totals}) additionally requires the fuel burned to be a real, non-zero amount
 * ({@link Stats#burnedFuel}). Both then need {@code info.min_mode_km} of hybrid distance in all before showing a
 * figure. This is the pages' own choice, not a difference this contract introduces; both are shared exactly as
 * each page works them out.
 */
public final class ShareProvider extends ContentProvider {
    static final String AUTHORITY = "org.triprecorderng.share";
    static final int SCHEMA = 1;

    static final int DEFAULT_LIMIT = 500;
    static final int MAX_LIMIT_POINTS = 5000;
    static final int MAX_LIMIT_OTHER = 1000;

    private static final int INFO = 1, TRIPS = 2, CHARGES = 3, POINTS = 4, EVENTS = 5, EVENT_TYPES = 6,
            CHARGE_POINTS = 7, IDS = 8, ADVICE_TYPES = 9, SPEED_BANDS = 10, STATS_DAYS = 11, STATS_MONTHS = 12,
            ATTAINMENT = 13;

    private static final UriMatcher MATCHER = new UriMatcher(UriMatcher.NO_MATCH);

    static {
        MATCHER.addURI(AUTHORITY, "info", INFO);
        MATCHER.addURI(AUTHORITY, "trips", TRIPS);
        MATCHER.addURI(AUTHORITY, "charges", CHARGES);
        MATCHER.addURI(AUTHORITY, "points", POINTS);
        MATCHER.addURI(AUTHORITY, "events", EVENTS);
        MATCHER.addURI(AUTHORITY, "event_types", EVENT_TYPES);
        MATCHER.addURI(AUTHORITY, "charge_points", CHARGE_POINTS);
        MATCHER.addURI(AUTHORITY, "ids", IDS);
        MATCHER.addURI(AUTHORITY, "advice_types", ADVICE_TYPES);
        MATCHER.addURI(AUTHORITY, "speed_bands", SPEED_BANDS);
        MATCHER.addURI(AUTHORITY, "stats_days", STATS_DAYS);
        MATCHER.addURI(AUTHORITY, "stats_months", STATS_MONTHS);
        MATCHER.addURI(AUTHORITY, "attainment", ATTAINMENT);
    }

    @Override public boolean onCreate() {
        // a shell query can cold-start this provider on its own, before RecorderService or MainActivity has run
        // in this process; without this, Diag.log below would silently skip the file (Diag.file still null)
        Context c = getContext();
        if (c != null) Diag.init(c);
        return true;
    }

    @Override public String getType(Uri uri) {
        return null;
    }

    /** {@code projection}, {@code selection}, {@code args} and {@code sort} are accepted but ignored: every
     * column documented above is always returned, and rows keep the order each path documents. */
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        checkAccess();
        logQuery(uri.getLastPathSegment());
        switch (MATCHER.match(uri)) {
            case INFO: return info();
            case TRIPS: return trips(uri);
            case CHARGES: return charges(uri);
            case POINTS: return points(uri);
            case EVENTS: return events(uri);
            case EVENT_TYPES: return eventTypes();
            case CHARGE_POINTS: return chargePoints(uri);
            case IDS: return ids();
            case ADVICE_TYPES: return adviceTypes();
            case SPEED_BANDS: return speedBands();
            case STATS_DAYS: return periods(uri, false);
            case STATS_MONTHS: return periods(uri, true);
            case ATTAINMENT: return attainment();
            default: return null;
        }
    }

    /** The two rules, checked before anything else and in this order: who is asking, then whether sharing is on. */
    private void checkAccess() {
        if (Binder.getCallingUid() != Process.SHELL_UID) {
            throw new SecurityException("only the shell user may read this");
        }
        Context ctx = getContext();
        if (ctx == null || !Prefs.shareShell(ctx)) {
            throw new SecurityException("sharing is off");
        }
    }

    private static final long LOG_INTERVAL_MS = 60_000;
    private static final Map<String, long[]> LOG_STATE = new HashMap<>();

    /** Logs at most one line a minute per path, naming the path and how many queries it stood for, so a reader
     * polling every path every few seconds cannot fill the diagnostic log. */
    private static void logQuery(String path) {
        String key = path == null ? "" : path;
        long now = System.currentTimeMillis();
        synchronized (LOG_STATE) {
            long[] s = LOG_STATE.get(key);
            if (s == null) {
                s = new long[2];
                LOG_STATE.put(key, s);
            }
            s[0]++;
            if (s[1] == 0 || now - s[1] >= LOG_INTERVAL_MS) {
                Diag.log("share: " + path + " queried (" + s[0] + "x)");
                s[0] = 0;
                s[1] = now;
            }
        }
    }

    private Context ctx() {
        Context c = getContext();
        if (c == null) throw new IllegalStateException("no context");
        return c;
    }

    private static Object num(double v) {
        return Double.isNaN(v) ? null : v;
    }

    // ---- info ------------------------------------------------------------------------------------------------
    private Cursor info() {
        TripDb db = TripDb.get(ctx());
        String version;
        try {
            version = ctx().getPackageManager().getPackageInfo(ctx().getPackageName(), 0).versionName;
        } catch (Throwable t) {
            version = "";
        }
        MatrixCursor c = new MatrixCursor(new String[]{"schema", "app_version", "trips", "charges", "points",
                "charge_points", "events", "newest_update_ms", "recording", "computed_ms", "cost_shown",
                "min_mode_km", "currency"}, 1);
        c.addRow(new Object[]{SCHEMA, version, db.tripCount(), db.chargeCount(), db.pointCount(),
                db.chargePointCount(), db.eventCount(), db.newestUpdateMs(), db.lastOpen() != null ? 1 : 0,
                Prefs.computedMs(ctx()), Cost.enabled(ctx()) ? 1 : 0, TripEnergy.MIN_MODE_KM, Prefs.currency(ctx())});
        return c;
    }

    // ---- trips -------------------------------------------------------------------------------------------------
    private static final String[] TRIP_COLS = {
            "id", "start_ms", "end_ms", "last_update_ms", "ended", "mode", "distance_km", "speed_integrated_km",
            "odo_start_km", "odo_end_km", "moving_s", "idle_s", "max_speed_kmh", "soc_start_pct", "soc_end_pct",
            "elec_start_kwh", "elec_end_kwh", "hard_accel", "hard_brake", "start_lat", "start_lon", "end_lat",
            "end_lon", "fuel_start_l", "fuel_end_l", "ev_start_km", "ev_end_km", "hev_start_km", "hev_end_km",
            "drive_kwh", "drive_s",
            // computed, as the trip's own pages show them
            "duration_s", "driving_s", "parked_s", "avg_speed_kmh", "odo_delta_km", "energy_kwh",
            "drive_energy_kwh", "parked_energy_kwh", "kwh_per_100km", "whole_kwh_per_100km", "fuel_l",
            "fuel_per_100km", "ev_km", "hev_km", "soc_used_pct", "hybrid", "electric_kwh_per_100km",
            "hybrid_l_per_100km", "charged_pct", "charged_kwh", "energy_traced", "cost_total", "cost_driving",
            "currency",
            // computed, worked out here from the same stored data a reader would otherwise have to copy the
            // app's rules to get
            "score", "advice", "distance_source", "seconds_above_100", "climb_m", "descent_m",
            "kwh_per_100km_by_band", "cost_electric", "cost_fuel"};

    private Cursor trips(Uri uri) {
        long since = ShareQuery.parseSince(uri.getQueryParameter("since"));
        int limit = ShareQuery.parseLimit(uri.getQueryParameter("limit"), DEFAULT_LIMIT, MAX_LIMIT_OTHER);
        Context ctx = ctx();
        String currency = Prefs.currency(ctx);
        List<Trip> trips = TripDb.get(ctx).tripsSince(since, limit);
        MatrixCursor c = new MatrixCursor(TRIP_COLS, trips.size());
        for (Trip t : trips) {
            TripEnergy e = EnergyLoader.get(ctx, t);
            c.addRow(new Object[]{t.id, t.startMs, t.endMs, t.lastUpdateMs, t.ended ? 1 : 0, t.mode, t.distanceKm,
                    t.speedKm, num(t.odoStartKm), num(t.odoEndKm), t.movingSec, t.idleSec, t.maxSpeedKmh,
                    num(t.socStart), num(t.socEnd), num(t.elecStart), num(t.elecEnd), t.hardAccel, t.hardBrake,
                    num(t.startLat), num(t.startLon), num(t.endLat), num(t.endLon), num(t.fuelStart),
                    num(t.fuelEnd), num(t.evStart), num(t.evEnd), num(t.hevStart), num(t.hevEnd),
                    num(t.driveKwh), num(t.driveSec),
                    t.durationSec(), t.drivingSec(), t.parkedSec(), num(t.avgSpeedKmh()), num(t.odometerDeltaKm()),
                    num(t.energyUsed()), num(t.driveEnergy()), num(t.parkedEnergy()), num(t.energyPer100Km()),
                    num(t.wholeEnergyPer100Km()), num(t.fuelUsed()), num(t.fuelPer100Km()), num(t.evKm()),
                    num(t.hevKm()), num(t.socUsed()), e.hybrid ? 1 : 0, num(e.electricKwhPer100),
                    num(e.hybridLPer100), num(e.chargedPct), num(e.chargedKwh), e.traced ? 1 : 0,
                    num(Cost.total(t, ctx)), num(Cost.driving(t, ctx)), currency,
                    num(Stats.score(t)), String.join(",", Advice.codesForTrip(t)),
                    ShareQuery.distanceSource(t.journeyAcc), num(t.secondsAbove100), num(t.climbM),
                    num(t.descentM), t.bandKwh, num(Cost.elec(t, ctx)), num(Cost.fuel(t, ctx))});
        }
        return c;
    }

    // ---- charges -----------------------------------------------------------------------------------------------
    private static final String[] CHARGE_COLS = {
            "id", "start_ms", "end_ms", "last_update_ms", "ended", "soc_start_pct", "soc_end_pct", "kwh_signal",
            "max_power_kw", "gun", "lat", "lon", "partial",
            "duration_s", "soc_gained_pct", "type_name", "partial_flag", "window_only", "energy_kwh",
            "energy_is_estimate", "cost", "currency"};

    private Cursor charges(Uri uri) {
        long since = ShareQuery.parseSince(uri.getQueryParameter("since"));
        int limit = ShareQuery.parseLimit(uri.getQueryParameter("limit"), DEFAULT_LIMIT, MAX_LIMIT_OTHER);
        Context ctx = ctx();
        TripDb db = TripDb.get(ctx);
        String currency = Prefs.currency(ctx);
        double kwhPerPct = Charge.kwhPerPercent(db.all());
        List<Charge> charges = db.chargesSince(since, limit);
        MatrixCursor c = new MatrixCursor(CHARGE_COLS, charges.size());
        for (Charge ch : charges) {
            c.addRow(new Object[]{ch.id, ch.startMs, ch.endMs, ch.lastUpdateMs, ch.ended ? 1 : 0,
                    num(ch.socStart), num(ch.socEnd), num(ch.kwhSignal), num(ch.maxPowerKw), ch.gun,
                    num(ch.lat), num(ch.lon), ch.windowOnly ? 2 : ch.partial ? 1 : 0,
                    ch.durationSec(), num(ch.socGained()), ch.typeName(), ch.partial ? 1 : 0,
                    ch.windowOnly ? 1 : 0, num(ch.energyKwh(kwhPerPct)), ch.energyIsEstimate() ? 1 : 0,
                    num(Cost.charge(ch, kwhPerPct, ctx)), currency});
        }
        return c;
    }

    // ---- points --------------------------------------------------------------------------------------------
    private static final String[] POINT_COLS = {
            "ts", "lat", "lon", "alt", "gps_speed_kmh", "car_speed_kmh", "bearing_deg", "soc_pct", "elec_kwh"};

    private Cursor points(Uri uri) {
        String tripId = ShareQuery.requireId(uri.getQueryParameter("trip"), "trip");
        long after = ShareQuery.parseSince(uri.getQueryParameter("after"));
        int limit = ShareQuery.parseLimit(uri.getQueryParameter("limit"), DEFAULT_LIMIT, MAX_LIMIT_POINTS);
        List<double[]> pts = TripDb.get(ctx()).pointsAfter(tripId, after, limit);
        MatrixCursor c = new MatrixCursor(POINT_COLS, pts.size());
        for (double[] p : pts) {
            c.addRow(new Object[]{(long) p[0], p[1], p[2], p[3], p[4], num(p[5]), p[6], num(p[7]), num(p[8])});
        }
        return c;
    }

    // ---- events ----------------------------------------------------------------------------------------------
    private static final String[] EVENT_COLS = {"ts", "type", "lat", "lon", "value_ms2"};

    private Cursor events(Uri uri) {
        String tripId = ShareQuery.requireId(uri.getQueryParameter("trip"), "trip");
        List<double[]> ev = TripDb.get(ctx()).events(tripId);
        MatrixCursor c = new MatrixCursor(EVENT_COLS, ev.size());
        for (double[] e : ev) {
            c.addRow(new Object[]{(long) e[0], (int) e[1], num(e[2]), num(e[3]), num(e[4])});
        }
        return c;
    }

    private Cursor eventTypes() {
        MatrixCursor c = new MatrixCursor(new String[]{"type", "name"}, 2);
        c.addRow(new Object[]{0, "hard_accel"});
        c.addRow(new Object[]{1, "hard_brake"});
        return c;
    }

    // ---- charge points -------------------------------------------------------------------------------------
    private static final String[] CHARGE_POINT_COLS = {"ts", "soc_pct", "power_kw"};

    private Cursor chargePoints(Uri uri) {
        String chargeId = ShareQuery.requireId(uri.getQueryParameter("charge"), "charge");
        long after = ShareQuery.parseSince(uri.getQueryParameter("after"));
        int limit = ShareQuery.parseLimit(uri.getQueryParameter("limit"), DEFAULT_LIMIT, MAX_LIMIT_POINTS);
        List<double[]> pts = TripDb.get(ctx()).chargePointsAfter(chargeId, after, limit);
        MatrixCursor c = new MatrixCursor(CHARGE_POINT_COLS, pts.size());
        for (double[] p : pts) {
            c.addRow(new Object[]{(long) p[0], num(p[1]), num(p[2])});
        }
        return c;
    }

    // ---- ids -------------------------------------------------------------------------------------------------
    private Cursor ids() {
        List<String[]> rows = TripDb.get(ctx()).ids();
        MatrixCursor c = new MatrixCursor(new String[]{"kind", "id"}, rows.size());
        for (String[] r : rows) c.addRow(new Object[]{r[0], r[1]});
        return c;
    }

    // ---- advice types, speed bands -----------------------------------------------------------------------------
    private Cursor adviceTypes() {
        MatrixCursor c = new MatrixCursor(new String[]{"code", "text"}, Advice.CODES.length);
        for (String code : Advice.CODES) c.addRow(new Object[]{code, Advice.english(code)});
        return c;
    }

    private Cursor speedBands() {
        String[] names = TripAnalysis.BAND_NAMES;
        MatrixCursor c = new MatrixCursor(new String[]{"index", "name"}, names.length);
        for (int i = 0; i < names.length; i++) c.addRow(new Object[]{i, names[i]});
        return c;
    }

    // ---- stats_days, stats_months ------------------------------------------------------------------------------
    private static final String[] PERIOD_SUM_COLS = {
            "trips", "distance_km", "drive_s", "energy_kwh", "energy_km", "electric_kwh", "electric_km",
            "score_sum", "scored", "cost", "cost_trips", "fuel_l", "fuel_trips", "hybrid_fuel_l", "hybrid_km",
            "co2_kg", "co2_trips",
            // ready, exactly as Stats.series gives them
            "kwh_per_100km", "electric_kwh_per_100km", "score_avg", "l_per_100km_hybrid"};

    private static final String[] DAY_COLS = prepend("day", "start_ms", PERIOD_SUM_COLS);
    private static final String[] MONTH_COLS = prepend("month", "start_ms", PERIOD_SUM_COLS);

    private static String[] prepend(String a, String b, String[] rest) {
        String[] out = new String[rest.length + 2];
        out[0] = a;
        out[1] = b;
        System.arraycopy(rest, 0, out, 2, rest.length);
        return out;
    }

    private Cursor periods(Uri uri, boolean monthly) {
        int offset = ShareQuery.parseOffset(uri.getQueryParameter("offset"));
        int limit = ShareQuery.parseLimit(uri.getQueryParameter("limit"), DEFAULT_LIMIT, MAX_LIMIT_OTHER);
        Context ctx = ctx();
        TimeZone tz = TimeZone.getDefault();
        List<ShareStats.Period> all = ShareStats.periods(ctx, TripDb.get(ctx).all(), monthly, tz);
        int from = Math.min(offset, all.size());
        int to = Math.min(from + limit, all.size());
        List<ShareStats.Period> page = all.subList(from, to);
        SimpleDateFormat fmt = new SimpleDateFormat(monthly ? "yyyy-MM" : "yyyy-MM-dd", Locale.US);
        fmt.setTimeZone(tz);
        MatrixCursor c = new MatrixCursor(monthly ? MONTH_COLS : DAY_COLS, page.size());
        for (ShareStats.Period p : page) {
            c.addRow(new Object[]{fmt.format(new Date(p.startMs)), p.startMs, p.trips, p.distanceKm, p.driveS,
                    p.energyKwh, p.energyKm, p.electricKwh, p.electricKm, p.scoreSum, p.scored, p.cost, p.costTrips,
                    p.fuelL, p.fuelTrips, p.hybridFuelL, p.hybridKm, p.co2Kg, p.co2Trips,
                    num(p.kwhPer100Km), num(p.electricKwhPer100Km), num(p.scoreAvg), num(p.lPer100KmHybrid)});
        }
        return c;
    }

    // ---- attainment ---------------------------------------------------------------------------------------------
    private Cursor attainment() {
        Context ctx = ctx();
        List<ShareStats.AttainmentRow> rows = ShareStats.attainment(ctx, TripDb.get(ctx).all());
        MatrixCursor c = new MatrixCursor(new String[]{"key", "title", "value", "unit", "text", "trip", "at_ms",
                "mode", "count"}, rows.size());
        for (ShareStats.AttainmentRow r : rows) {
            c.addRow(new Object[]{r.key, r.title, num(r.value), r.unit, r.text, r.trip, r.atMs, r.mode, r.count});
        }
        return c;
    }

    // ---- read only -------------------------------------------------------------------------------------------
    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("read only");
    }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read only");
    }

    @Override public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read only");
    }
}
