package org.triprecorderng;

import android.content.Context;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeMap;

/**
 * The Statistics and Attainment pages' own figures, for the share interface: a calendar day/month rollup matching
 * {@link Stats#series}'s formulas (so a reader that adds up a range of days gets what {@code series} would give
 * for that range), and the Attainment page's records/totals/level as one row per figure. The records, CO2 total,
 * level, level fraction and the Total list's sums come from {@link Stats} itself, as the page gets them. Four
 * parts are copies that must be kept in step by hand: {@link #periods} repeats {@code series}'s per-trip
 * conditions ({@code series} only gives one metric over a fixed 14-day / 12-month window), the per-trip CO2 term
 * repeats {@link Stats#co2Avoided}'s (which only gives a clamped whole total), {@code LEVEL_NAMES_EN} repeats
 * {@link Stats#levelName}'s English, and {@code modeOf} repeats {@code AttainmentPage}'s record prefix.
 */
final class ShareStats {
    private ShareStats() {}

    /** One calendar day's or month's sums, and the ready figures worked out from them (NaN where {@link
     * Stats#series} would show nothing for that period). */
    static final class Period {
        long startMs;
        int trips;
        double distanceKm;
        double driveS;
        double energyKwh, energyKm;
        double electricKwh, electricKm;
        double scoreSum;
        int scored;
        double cost;
        int costTrips;
        double fuelL;
        int fuelTrips;
        double hybridFuelL, hybridKm;
        double co2Kg;
        int co2Trips;
        double kwhPer100Km = Double.NaN;
        double electricKwhPer100Km = Double.NaN;
        double scoreAvg = Double.NaN;
        double lPer100KmHybrid = Double.NaN;
    }

    /**
     * Every calendar day (or, {@code monthly}, month) that has at least one trip, oldest first, in time zone
     * {@code tz} (read once by the caller, so a zone change in the middle cannot split one query across two zones).
     * Each trip is placed by {@link Stats#startOf}, the same split {@code series} uses, except where a
     * daylight-saving change falls at local midnight (see docs/share-provider.md). The four ready figures are null
     * (NaN) exactly where their denominator is the one {@code series} itself would show as "no data" for a
     * period (it returns 0 there, for a continuous chart; a reader of a range should treat a 0 denominator the
     * same way after summing).
     */
    static List<Period> periods(Context ctx, List<Trip> trips, boolean monthly, TimeZone tz) {
        Map<Long, Period> buckets = new TreeMap<>();
        Calendar cal = Calendar.getInstance(tz);
        for (Trip t : trips) {
            long key = Stats.startOf(t.startMs, monthly, cal).getTimeInMillis();
            Period p = buckets.get(key);
            if (p == null) {
                p = new Period();
                p.startMs = key;
                buckets.put(key, p);
            }
            p.trips++;
            p.distanceKm += t.distanceKm;
            p.driveS += t.drivingSec();
            double e = t.driveEnergy();
            if (!Double.isNaN(e) && t.distanceKm >= 0.5) {
                p.energyKwh += e;
                p.energyKm += t.distanceKm;
                if (Stats.electricOnly(t)) {
                    p.electricKwh += e;
                    p.electricKm += t.distanceKm;
                }
            }
            double sc = Stats.score(t);
            if (!Double.isNaN(sc)) {
                p.scoreSum += sc;
                p.scored++;
            }
            double c = Cost.total(t, ctx);
            if (!Double.isNaN(c)) {
                p.cost += c;
                p.costTrips++;
            }
            double f = t.fuelUsed();
            double h = t.hevKm();
            if (!Double.isNaN(f)) {
                p.fuelL += f;
                p.fuelTrips++;
            }
            if (!Double.isNaN(f) && !Double.isNaN(h) && h >= 1) {
                p.hybridFuelL += f;
                p.hybridKm += h;
            }
            double energyUsed = t.energyUsed();
            if (!Double.isNaN(f) && !Double.isNaN(energyUsed) && t.distanceKm >= 0.5) {
                // same formula as Stats.co2Avoided, per trip; the max(0, ...) it applies to the whole-history
                // total is NOT applied here, so a reader can sum any range of these first and clamp once after
                p.co2Kg += t.distanceKm * Stats.PETROL_KG_PER_KM
                        - (f * Stats.FUEL_KG_PER_LITRE + energyUsed * Stats.GRID_KG_PER_KWH);
                p.co2Trips++;
            }
        }
        for (Period p : buckets.values()) {
            p.kwhPer100Km = p.energyKm > 0 ? p.energyKwh / p.energyKm * 100.0 : Double.NaN;
            p.electricKwhPer100Km = p.electricKm > 0 ? p.electricKwh / p.electricKm * 100.0 : Double.NaN;
            p.scoreAvg = p.scored > 0 ? p.scoreSum / p.scored : Double.NaN;
            p.lPer100KmHybrid = p.hybridKm >= TripEnergy.MIN_MODE_KM ? p.hybridFuelL / p.hybridKm * 100.0 : Double.NaN;
        }
        return new ArrayList<>(buckets.values());
    }

    /** One row of the Attainment page: {@code value} is NaN, {@code trip}/{@code mode}/{@code text} are null,
     * and {@code count} is null, where that row has none. */
    static final class AttainmentRow {
        final String key, title, unit;
        String text;
        double value = Double.NaN;
        String trip;
        Long atMs;
        String mode;
        Integer count;

        AttainmentRow(String key, String title, String unit) {
            this.key = key;
            this.title = title;
            this.unit = unit;
        }
    }

    // the level names exactly as Stats.levelName gives them, but the raw English (Stats.levelName translates;
    // this row's own text must not)
    private static final String[] LEVEL_NAMES_EN = {
            "Just starting out", "Finding your way", "Getting comfortable", "Confident", "Capable",
            "Smooth operator", "Experienced", "Seasoned", "Road-wise", "Dependable",
            "Expert", "Master", "Virtuoso", "Elite", "Grand master"};

    private static String levelNameEnglish(int level) {
        return level >= 0 && level < LEVEL_NAMES_EN.length ? LEVEL_NAMES_EN[level] : "Legend of the road";
    }

    /** "hybrid" or "electric", as the page's record subtitle prefix; null where the page shows neither. */
    private static String modeOf(Trip t) {
        if (t == null) return null;
        return Stats.burnedFuel(t) ? "hybrid" : Stats.electricOnly(t) ? "electric" : null;
    }

    private static AttainmentRow record(String key, String title, String unit, Trip t, double value, String mode) {
        AttainmentRow row = new AttainmentRow(key, title, unit);
        row.value = value;
        if (t != null) {
            row.trip = t.id;
            row.atMs = t.startMs;
        }
        row.mode = mode;
        return row;
    }

    /** The Attainment page's level, records and totals, one row per figure, from the same {@link Stats} calls the
     * page makes ({@link Stats#records}, {@link Stats#totals}, {@link Stats#co2Avoided}, {@link Stats#level},
     * {@link Stats#levelFraction}). */
    static List<AttainmentRow> attainment(Context ctx, List<Trip> trips) {
        List<AttainmentRow> out = new ArrayList<>();
        Stats.Records r = Stats.records(trips);

        int lv = Stats.level(r.totalKm);
        boolean top = lv + 1 >= Stats.LEVEL_KM.length;
        double frac = Stats.levelFraction(r.totalKm);

        AttainmentRow level = new AttainmentRow("level", "Level", "");
        level.value = lv + 1;
        level.count = Stats.LEVEL_KM.length;
        level.text = levelNameEnglish(lv);
        out.add(level);

        AttainmentRow totalKm = new AttainmentRow("total_km", "Total distance", "km");
        totalKm.value = r.totalKm;
        out.add(totalKm);

        AttainmentRow toNext = new AttainmentRow("km_to_next_level", "Driving level", "km");
        toNext.value = top ? Double.NaN : Stats.LEVEL_KM[lv + 1] - r.totalKm;
        out.add(toNext);

        AttainmentRow fraction = new AttainmentRow("level_fraction", "Driving level", "");
        fraction.value = frac;
        out.add(fraction);

        out.add(record("longest_trip", "Longest trip", "km", r.longest,
                r.longest == null ? Double.NaN : r.longest.distanceKm, null));
        out.add(record("longest_drive", "Longest drive", "s", r.longestTime,
                r.longestTime == null ? Double.NaN : (double) r.longestTime.durationSec(), null));
        out.add(record("top_speed", "Top speed", "km/h", r.fastest,
                r.fastest == null ? Double.NaN : r.fastest.maxSpeedKmh, null));
        out.add(record("most_efficient", "Most efficient", "kWh/100km", r.mostEfficient,
                r.mostEfficient == null ? Double.NaN : r.mostEfficient.energyPer100Km(), modeOf(r.mostEfficient)));
        out.add(record("most_efficient_electric", "Most efficient", "kWh/100km", r.mostEfficientElectric,
                r.mostEfficientElectric == null ? Double.NaN : r.mostEfficientElectric.energyPer100Km(),
                r.mostEfficientElectric == null ? null : "electric"));
        out.add(record("best_fuel_economy", "Best fuel economy", "L/100km", r.bestFuel,
                r.bestFuel == null ? Double.NaN : Stats.fuelPer100Hybrid(r.bestFuel, 10),
                r.bestFuel == null ? null : "hybrid"));
        out.add(record("best_score", "Best drive score", "points", r.bestScore,
                r.bestScore == null ? Double.NaN : Stats.score(r.bestScore), null));

        Stats.Totals s = Stats.totals(ctx, trips);
        Stats.Co2 co2 = Stats.co2Avoided(trips);

        AttainmentRow totalTrips = new AttainmentRow("total_trips", "Total trips", "");
        totalTrips.value = r.count;
        out.add(totalTrips);

        AttainmentRow totalDriveS = new AttainmentRow("total_drive_s", "Total drive time", "s");
        totalDriveS.value = r.totalSec;
        out.add(totalDriveS);

        AttainmentRow totalCost = new AttainmentRow("total_cost", "Total cost", Prefs.currency(ctx));
        totalCost.value = s.anyCost ? s.cost : Double.NaN;
        out.add(totalCost);

        AttainmentRow fuelUsed = new AttainmentRow("fuel_used_l", "Fuel used", "L");
        fuelUsed.value = s.fuelTrips > 0 ? s.fuelL : Double.NaN;
        fuelUsed.count = s.fuelTrips;
        out.add(fuelUsed);

        AttainmentRow fuelEcon = new AttainmentRow("fuel_economy_hybrid", "Fuel economy", "L/100km");
        fuelEcon.value = s.hybridKm >= TripEnergy.MIN_MODE_KM ? s.hybridFuelL / s.hybridKm * 100.0 : Double.NaN;
        out.add(fuelEcon);

        AttainmentRow co2Kg = new AttainmentRow("co2_avoided_kg", "CO2 avoided", "kg");
        co2Kg.value = co2.trips > 0 ? co2.kg : Double.NaN;
        co2Kg.count = co2.trips;
        out.add(co2Kg);

        AttainmentRow co2Trees = new AttainmentRow("co2_trees_per_year", "CO2 avoided", "trees/year");
        co2Trees.value = co2.trips > 0 ? co2.trees : Double.NaN;
        out.add(co2Trees);

        return out;
    }
}
