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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
 *     {@code cost_shown} (0/1, {@link Cost#enabled}: whether the app shows a cost at all; a reader should hide
 *     {@code cost_total} / {@code cost_driving} / {@code cost_electric} / {@code cost_fuel} / charges' {@code cost}
 *     the same way while this is 0).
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
 * </ul>
 *
 * <p>{@code info.computed_ms} is the time (ms) of the last change that can change a computed column below for a
 * row already recorded, without that row's own {@code last_update_ms} changing: a new build's first start, a
 * change in Setting of anything a computed column uses (an energy price, the currency), or the one-time backfill
 * of {@code seconds_above_100} / {@code climb_m} / {@code descent_m} / {@code kwh_per_100km_by_band} on an older
 * trip finishing. A reader that sees it change rereads the lists.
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
 */
public final class ShareProvider extends ContentProvider {
    static final String AUTHORITY = "org.triprecorderng.share";
    static final int SCHEMA = 1;

    static final int DEFAULT_LIMIT = 500;
    static final int MAX_LIMIT_POINTS = 5000;
    static final int MAX_LIMIT_OTHER = 1000;

    private static final int INFO = 1, TRIPS = 2, CHARGES = 3, POINTS = 4, EVENTS = 5, EVENT_TYPES = 6,
            CHARGE_POINTS = 7, IDS = 8, ADVICE_TYPES = 9, SPEED_BANDS = 10;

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
                "charge_points", "events", "newest_update_ms", "recording", "computed_ms", "cost_shown"}, 1);
        c.addRow(new Object[]{SCHEMA, version, db.tripCount(), db.chargeCount(), db.pointCount(),
                db.chargePointCount(), db.eventCount(), db.newestUpdateMs(), db.lastOpen() != null ? 1 : 0,
                Prefs.computedMs(ctx()), Cost.enabled(ctx()) ? 1 : 0});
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
