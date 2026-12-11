package org.triprecorderng;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/** Derived numbers: a simple driving score, chart series and personal records. */
final class Stats {
    private Stats() {}

    static final int MILEAGE = 0;
    /** Net kWh per 100 km of every trip, as the car's counter gives it. */
    static final int CONSUMPTION = 1;
    static final int SCORE = 2;
    static final int TRIPS = 3;
    static final int COST = 4;
    /** Litres burned. */
    static final int FUEL = 5;
    /** kWh per 100 km of the trips that burned no fuel. */
    static final int ELECTRIC = 6;
    /** Litres per 100 km of hybrid driving. */
    static final int ECONOMY = 7;

    /**
     * Simplified driving score: 100 minus 5 points per hard acceleration or hard braking event.
     * (The stock app uses a weighted formula with settings it downloads from BYD's server.)
     */
    static double score(Trip t) {
        if (t.distanceKm < 0.5) return Double.NaN;
        double s = 100 - 5.0 * (t.hardAccel + t.hardBrake);
        return Math.max(0, Math.min(100, s));
    }

    /**
     * The engine did not drive the car (its fuel counter was recorded and stayed at zero, or the car did not drive a
     * kilometre in hybrid mode): its kWh per 100 km is a real electric consumption. Trips from before the fuel counter
     * was recorded are neither electric-only nor hybrid.
     */
    static boolean electricOnly(Trip t) {
        double f = t.fuelUsed();
        return !Double.isNaN(f) && (f < TripEnergy.FUEL_EPS || t.hevKm() < 1);
    }

    /** The engine drove the car a good part of the way: its consumption is shown as electric and hybrid apart. */
    static boolean hybridDriving(Trip t) {
        double f = t.fuelUsed();
        return !Double.isNaN(f) && f >= TripEnergy.FUEL_EPS && t.hevKm() >= TripEnergy.MIN_MODE_KM;
    }

    /** The trip burned fuel. */
    static boolean burnedFuel(Trip t) {
        double f = t.fuelUsed();
        return !Double.isNaN(f) && f >= TripEnergy.FUEL_EPS;
    }

    /** Litres per 100 km of hybrid driving, or NaN when the trip has not been driven {@code minKm} in hybrid mode. */
    static double fuelPer100Hybrid(Trip t, double minKm) {
        double f = t.fuelUsed();
        double h = t.hevKm();
        if (Double.isNaN(f) || Double.isNaN(h) || h < minKm) return Double.NaN;
        return f / h * 100.0;
    }

    /**
     * The middle value of the consumption of the most recent earlier electric-only trips (a median: a trip with hours
     * of standing, or a mild day, would pull an average far off). NaN with fewer than {@code minCount} of them.
     */
    static double typicalElectric(List<Trip> trips, Trip exclude, int maxCount, int minCount) {
        List<Double> v = new java.util.ArrayList<>();
        for (Trip t : trips) {
            if (t == exclude || !t.ended || t.distanceKm < 3 || !electricOnly(t)) continue;
            double p = t.energyPer100Km();
            if (Double.isNaN(p) || p <= 0) continue;
            v.add(p);
            if (v.size() >= maxCount) break;
        }
        if (v.size() < minCount) return Double.NaN;
        java.util.Collections.sort(v);
        int n = v.size();
        return n % 2 == 1 ? v.get(n / 2) : (v.get(n / 2 - 1) + v.get(n / 2)) / 2.0;
    }

    static final class Series {
        double[] values;
        String[] labels;
    }

    static Calendar startOf(long ms, boolean monthly) {
        return startOf(ms, monthly, Calendar.getInstance());
    }

    /** As {@link #startOf(long, boolean)}, in {@code c}'s time zone; {@code c} is overwritten and returned. */
    static Calendar startOf(long ms, boolean monthly, Calendar c) {
        c.setTimeInMillis(ms);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (monthly) c.set(Calendar.DAY_OF_MONTH, 1);
        return c;
    }

    static Series series(android.content.Context ctx, List<Trip> trips, boolean monthly, int metric) {
        int n = monthly ? 12 : 14;
        Series s = new Series();
        s.values = new double[n];
        s.labels = new String[n];
        SimpleDateFormat fmt = new SimpleDateFormat(monthly ? "MMM" : "d/M", L.dateLocale());
        Calendar cur = startOf(System.currentTimeMillis(), monthly);
        for (int i = n - 1; i >= 0; i--) {
            Calendar from = (Calendar) cur.clone();
            Calendar to = (Calendar) cur.clone();
            if (monthly) to.add(Calendar.MONTH, 1); else to.add(Calendar.DAY_OF_MONTH, 1);
            double km = 0, energy = 0, energyKm = 0, scoreSum = 0, cost = 0, fuel = 0, hybridKm = 0, hybridFuel = 0;
            double elecEnergy = 0, elecKm = 0;
            int scored = 0, count = 0;
            for (Trip t : trips) {
                if (t.startMs < from.getTimeInMillis() || t.startMs >= to.getTimeInMillis()) continue;
                count++;
                km += t.distanceKm;
                double e = t.driveEnergy();
                if (!Double.isNaN(e) && t.distanceKm >= 0.5) {
                    energy += e;
                    energyKm += t.distanceKm;
                    if (electricOnly(t)) {
                        elecEnergy += e;
                        elecKm += t.distanceKm;
                    }
                }
                double sc = score(t);
                if (!Double.isNaN(sc)) {
                    scoreSum += sc;
                    scored++;
                }
                double c = Cost.total(t, ctx);
                if (!Double.isNaN(c)) cost += c;
                double f = t.fuelUsed();
                double h = t.hevKm();
                if (!Double.isNaN(f)) fuel += f;
                if (!Double.isNaN(f) && !Double.isNaN(h) && h >= 1) {
                    hybridFuel += f;
                    hybridKm += h;
                }
            }
            double v;
            switch (metric) {
                case MILEAGE: v = km; break;
                case CONSUMPTION: v = energyKm > 0 ? energy / energyKm * 100.0 : 0; break;
                case ELECTRIC: v = elecKm > 0 ? elecEnergy / elecKm * 100.0 : 0; break;
                case SCORE: v = scored > 0 ? scoreSum / scored : 0; break;
                case COST: v = cost; break;
                case FUEL: v = fuel; break;
                case ECONOMY: v = hybridKm >= TripEnergy.MIN_MODE_KM ? hybridFuel / hybridKm * 100.0 : 0; break;
                default: v = count; break;
            }
            s.values[i] = v;
            s.labels[i] = fmt.format(from.getTime());
            if (monthly) cur.add(Calendar.MONTH, -1); else cur.add(Calendar.DAY_OF_MONTH, -1);
        }
        return s;
    }

    static final class Records {
        Trip longest;
        Trip longestTime;
        Trip fastest;
        /** Lowest kWh per 100 km of any trip, hybrid ones included (the counter is net of what the engine charged). */
        Trip mostEfficient;
        /** Lowest kWh per 100 km of the trips that burned no fuel. */
        Trip mostEfficientElectric;
        Trip bestFuel;
        Trip bestScore;
        double totalKm;
        long totalSec;
        int count;
    }

    static Records records(List<Trip> trips) {
        Records r = new Records();
        for (Trip t : trips) {
            r.count++;
            r.totalKm += t.distanceKm;
            r.totalSec += t.drivingSec();
            if (r.longest == null || t.distanceKm > r.longest.distanceKm) r.longest = t;
            if (r.longestTime == null || t.drivingSec() > r.longestTime.drivingSec()) r.longestTime = t;
            if (r.fastest == null || t.maxSpeedKmh > r.fastest.maxSpeedKmh) r.fastest = t;
            double eff = t.energyPer100Km();
            if (!Double.isNaN(eff) && eff > 0 && t.distanceKm >= 5
                    && (r.mostEfficient == null || eff < r.mostEfficient.energyPer100Km())) {
                r.mostEfficient = t;
            }
            if (electricOnly(t) && !Double.isNaN(eff) && eff > 0 && t.distanceKm >= 5
                    && (r.mostEfficientElectric == null || eff < r.mostEfficientElectric.energyPer100Km())) {
                r.mostEfficientElectric = t;
            }
            double fe = burnedFuel(t) ? fuelPer100Hybrid(t, 10) : Double.NaN;
            if (!Double.isNaN(fe) && (r.bestFuel == null || fe < fuelPer100Hybrid(r.bestFuel, 10))) {
                r.bestFuel = t;
            }
            double sc = score(t);
            if (!Double.isNaN(sc) && t.distanceKm >= 2
                    && (r.bestScore == null || sc > score(r.bestScore))) {
                r.bestScore = t;
            }
        }
        return r;
    }

    // ---- environmental contribution (stock app: CO2 reduced, trees) ----
    /** A typical petrol car: 8 L per 100 km at 2.31 kg CO2 per litre. */
    static final double PETROL_KG_PER_KM = 0.08 * 2.31;
    static final double FUEL_KG_PER_LITRE = 2.31;
    /** Rough emissions of grid electricity; a documented assumption, not a measurement. */
    static final double GRID_KG_PER_KWH = 0.40;
    private static final double KG_PER_TREE_YEAR = 21.77;

    static final class Co2 {
        double kg;
        double trees;
        int trips;
    }

    /** CO2 avoided compared with a petrol car, over the trips that recorded both fuel and energy. */
    static Co2 co2Avoided(List<Trip> trips) {
        Co2 r = new Co2();
        for (Trip t : trips) {
            double fuel = t.fuelUsed(), energy = t.energyUsed();
            if (Double.isNaN(fuel) || Double.isNaN(energy) || t.distanceKm < 0.5) continue;
            r.kg += t.distanceKm * PETROL_KG_PER_KM - (fuel * FUEL_KG_PER_LITRE + energy * GRID_KG_PER_KWH);
            r.trips++;
        }
        r.kg = Math.max(0, r.kg);
        r.trees = r.kg / KG_PER_TREE_YEAR;
        return r;
    }

    // ---- the Attainment page's Total list ----
    static final class Totals {
        double fuelL;
        int fuelTrips;
        double cost;
        boolean anyCost;
        double hybridKm, hybridFuelL;
    }

    /** Unlike {@link #series}, a trip counts toward the hybrid figure only if it really burned fuel. */
    static Totals totals(android.content.Context ctx, List<Trip> trips) {
        Totals s = new Totals();
        for (Trip t : trips) {
            double f = t.fuelUsed();
            if (!Double.isNaN(f)) {
                s.fuelL += f;
                s.fuelTrips++;
            }
            double h = t.hevKm();
            if (burnedFuel(t) && !Double.isNaN(h) && h >= 1) {
                s.hybridKm += h;
                s.hybridFuelL += f;
            }
            double c = Cost.total(t, ctx);
            if (!Double.isNaN(c)) {
                s.cost += c;
                s.anyCost = true;
            }
        }
        return s;
    }

    // ---- driving level (steps by distance driven) ----
    static final double[] LEVEL_KM = {0, 100, 300, 600, 1000, 2000, 3500, 5000, 7500, 10000, 15000, 20000,
            30000, 40000, 60000, 100000};
    static String levelName(int level) {
        switch (level) {
            case 0: return L.t("Just starting out");
            case 1: return L.t("Finding your way");
            case 2: return L.t("Getting comfortable");
            case 3: return L.t("Confident");
            case 4: return L.t("Capable");
            case 5: return L.t("Smooth operator");
            case 6: return L.t("Experienced");
            case 7: return L.t("Seasoned");
            case 8: return L.t("Road-wise");
            case 9: return L.t("Dependable");
            case 10: return L.t("Expert");
            case 11: return L.t("Master");
            case 12: return L.t("Virtuoso");
            case 13: return L.t("Elite");
            case 14: return L.t("Grand master");
            default: return L.t("Legend of the road");
        }
    }

    static int level(double totalKm) {
        int lv = 0;
        for (int i = 0; i < LEVEL_KM.length; i++) if (totalKm >= LEVEL_KM[i]) lv = i;
        return lv;
    }

    /** How far a total distance is into its level, 0 to 1 (1 at the top level). */
    static double levelFraction(double totalKm) {
        int lv = level(totalKm);
        return lv + 1 >= LEVEL_KM.length ? 1 : (totalKm - LEVEL_KM[lv]) / (LEVEL_KM[lv + 1] - LEVEL_KM[lv]);
    }
}
