package org.triprecorderng;

import java.util.ArrayList;
import java.util.List;

/**
 * Short driving advice for a trip, picked by simple rules (hard acceleration, hard braking, speed,
 * consumption, long drives).
 */
final class Advice {
    private Advice() {}

    static final String ACC1 = "acc1";
    static final String ACC2 = "acc2";
    static final String DEC1 = "dec1";
    static final String DEC2 = "dec2";
    static final String SPEED1 = "speed1";
    static final String SPEED2 = "speed2";
    static final String ENERGY1 = "energy1";
    static final String ENERGY2 = "energy2";
    static final String FATIGUE1 = "fatigue1";
    static final String EXCELLENT = "excellent";

    /** Every code {@link #codesForTrip} can produce, in a fixed order (the rows of {@code advice_types}). */
    static final String[] CODES = {ACC1, ACC2, DEC1, DEC2, SPEED1, SPEED2, ENERGY1, ENERGY2, FATIGUE1, EXCELLENT};

    private static final String ACC1_EN = "You often accelerate hard. Pressing the pedal gently and steadily "
            + "makes the drive smoother and safer.";
    private static final String ACC2_EN = "Repeated hard acceleration wears parts faster and shortens the life "
            + "of the car. Build up speed gradually.";
    private static final String DEC1_EN = "In busy traffic or at high speed, keep your speed in check and leave "
            + "a generous gap to the car ahead.";
    private static final String DEC2_EN = "Braking hard again and again wears the tires and brakes and shakes "
            + "the suspension and drivetrain. Keep your distance and ease off the pedal early.";
    private static final String SPEED1_EN = "Driving fast raises the risk of a crash. Stay within the posted "
            + "speed limits.";
    private static final String SPEED2_EN = "The faster you go, the narrower your view and the less time you "
            + "have to react to something unexpected ahead. Keep your speed under control.";
    private static final String ENERGY1_EN = "To use less energy: service the car regularly, avoid rush hour "
            + "where you can, carry less load and keep the tires at the right pressure.";
    private static final String ENERGY2_EN = "Steady driving at a moderate speed within the limit uses the "
            + "least; going much faster or much slower costs more energy.";
    private static final String FATIGUE1_EN = "Plan breaks on long drives. If you feel tired, stop somewhere "
            + "safe and rest; pushing on only adds to the tiredness and the risk of an accident.";
    private static final String EXCELLENT_EN = "Great driving! Keep it up.";

    /** The English text of a code, as {@code advice_types} shows it (never translated). */
    static String english(String code) {
        switch (code) {
            case ACC1: return ACC1_EN;
            case ACC2: return ACC2_EN;
            case DEC1: return DEC1_EN;
            case DEC2: return DEC2_EN;
            case SPEED1: return SPEED1_EN;
            case SPEED2: return SPEED2_EN;
            case ENERGY1: return ENERGY1_EN;
            case ENERGY2: return ENERGY2_EN;
            case FATIGUE1: return FATIGUE1_EN;
            case EXCELLENT: return EXCELLENT_EN;
            default: return "";
        }
    }

    // each its own call site with a directly-referenced constant, so tools/check_translations.py can find and
    // check every one of them -- dispatching code to a single shared translating call, the way english(code)
    // dispatches it above, would leave tools/check_translations.py unable to tell what that one spot can hold
    /** A code's text in the app's current language. */
    static String text(String code) {
        switch (code) {
            case ACC1: return L.t(ACC1_EN);
            case ACC2: return L.t(ACC2_EN);
            case DEC1: return L.t(DEC1_EN);
            case DEC2: return L.t(DEC2_EN);
            case SPEED1: return L.t(SPEED1_EN);
            case SPEED2: return L.t(SPEED2_EN);
            case ENERGY1: return L.t(ENERGY1_EN);
            case ENERGY2: return L.t(ENERGY2_EN);
            case FATIGUE1: return L.t(FATIGUE1_EN);
            case EXCELLENT: return L.t(EXCELLENT_EN);
            default: return "";
        }
    }

    /** Up to three codes, most important first; empty for a trip too short to judge. */
    static List<String> codesForTrip(Trip t) {
        List<String> out = new ArrayList<>();
        if (t.distanceKm < 2) return out;
        double per100 = t.distanceKm / 100.0;
        int acc = t.hardAccel, dec = t.hardBrake;
        if (acc >= 2 || acc / per100 >= 4) {
            out.add(ACC1);
            if (acc >= 4) out.add(ACC2);
        }
        if (dec >= 2 || dec / per100 >= 4) {
            out.add(DEC1);
            if (dec >= 4) out.add(DEC2);
        }
        if (t.distanceKm >= 20 && t.avgSpeedKmh() >= 110) {
            out.add(SPEED1);
            if (t.avgSpeedKmh() >= 125) out.add(SPEED2);
        }
        double kwh = t.energyPer100Km(), litres = t.fuelPer100Km();
        if ((!Double.isNaN(kwh) && kwh >= 22) || (!Double.isNaN(litres) && litres >= 8)) {
            out.add(ENERGY1);
            out.add(ENERGY2);
        }
        if (t.drivingSec() >= 2 * 3600) out.add(FATIGUE1);
        if (out.isEmpty()) out.add(EXCELLENT);
        return out.size() > 3 ? new ArrayList<>(out.subList(0, 3)) : out;
    }

    /** Up to three pieces of advice, most important first; empty for a trip too short to judge. */
    static List<String> forTrip(Trip t) {
        List<String> out = new ArrayList<>();
        for (String code : codesForTrip(t)) out.add(text(code));
        return out;
    }
}
