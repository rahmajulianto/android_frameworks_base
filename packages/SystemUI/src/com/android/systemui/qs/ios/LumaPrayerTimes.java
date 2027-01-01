package com.android.systemui.qs.ios;

import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Offline prayer time estimate from the standard solar position formulas (Fajr at -20 degrees,
 * Isha at -18 degrees, Asr with shadow factor 1, two safety minutes, rounded up). It is an
 * estimate, not the official Kemenag table, which is why every prayer has a manual correction.
 */
final class LumaPrayerTimes {
    static final String[] NAMES = {"subuh", "zuhur", "asar", "maghrib", "isya"};
    static final String[] LABELS = {"Subuh", "Zuhur", "Asar", "Maghrib", "Isya"};
    static final String CUSTOM = "custom";

    static final class Place {
        final double latitude;
        final double longitude;
        final ZoneId zone;

        Place(double latitude, double longitude, String zone) {
            this.latitude = latitude;
            this.longitude = longitude;
            this.zone = ZoneId.of(zone);
        }
    }

    private static final String WIB = "Asia/Jakarta";
    private static final String WITA = "Asia/Makassar";
    private static final String WIT = "Asia/Jayapura";

    private LumaPrayerTimes() {}

    /** City names match the entry values of the Settings list; unknown names mean Jakarta. */
    static Place place(String city, String latitude, String longitude, String zone) {
        switch (city) {
            case CUSTOM:
                return new Place(degrees(latitude, -6.1754, -11, 6),
                        degrees(longitude, 106.8272, 95, 141),
                        WITA.equals(zone) || WIT.equals(zone) ? zone : WIB);
            case "Bandung": return new Place(-6.9175, 107.6191, WIB);
            case "Semarang": return new Place(-6.9667, 110.4167, WIB);
            case "Yogyakarta": return new Place(-7.7956, 110.3695, WIB);
            case "Surabaya": return new Place(-7.2575, 112.7521, WIB);
            case "Malang": return new Place(-7.9839, 112.6214, WIB);
            case "Medan": return new Place(3.5952, 98.6722, WIB);
            case "Palembang": return new Place(-2.9761, 104.7754, WIB);
            case "Pekanbaru": return new Place(0.5071, 101.4478, WIB);
            case "Pontianak": return new Place(-0.0263, 109.3425, WIB);
            case "Banjarmasin": return new Place(-3.3194, 114.5908, WITA);
            case "Balikpapan": return new Place(-1.2379, 116.8529, WITA);
            case "Denpasar": return new Place(-8.6705, 115.2126, WITA);
            case "Makassar": return new Place(-5.1477, 119.4327, WITA);
            case "Mataram": return new Place(-8.5833, 116.1167, WITA);
            case "Manado": return new Place(1.4748, 124.8421, WITA);
            case "Kupang": return new Place(-10.1772, 123.607, WITA);
            case "Ambon": return new Place(-3.6954, 128.1814, WIT);
            case "Jayapura": return new Place(-2.5916, 140.669, WIT);
            default: return new Place(-6.1754, 106.8272, WIB);
        }
    }

    private static double degrees(String text, double def, double min, double max) {
        try {
            double v = Double.parseDouble(text.trim().replace(',', '.'));
            return v >= min && v <= max ? v : def;
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** Epoch milliseconds of the five prayers of the day, in the order of {@link #NAMES}. */
    static long[] of(LocalDate date, Place place, int[] shiftMinutes) {
        double g = 2 * Math.PI / date.lengthOfYear() * (date.getDayOfYear() - 1);
        double equation = 229.18 * (0.000075 + 0.001868 * Math.cos(g) - 0.032077 * Math.sin(g)
                - 0.014615 * Math.cos(2 * g) - 0.040849 * Math.sin(2 * g));
        double declination = 0.006918 - 0.399912 * Math.cos(g) + 0.070257 * Math.sin(g)
                - 0.006758 * Math.cos(2 * g) + 0.000907 * Math.sin(2 * g)
                - 0.002697 * Math.cos(3 * g) + 0.00148 * Math.sin(3 * g);
        double latitude = Math.toRadians(place.latitude);
        int offset = date.atTime(12, 0).atZone(place.zone).getOffset().getTotalSeconds() / 60;
        double noon = 720 - 4 * place.longitude - equation + offset;
        double asar = Math.toDegrees(Math.atan(
                1 / (1 + Math.tan(Math.abs(latitude - declination)))));
        double[] minutes = {
                noon - arc(latitude, declination, -20),
                noon,
                noon + arc(latitude, declination, asar),
                noon + arc(latitude, declination, -0.833),
                noon + arc(latitude, declination, -18)};
        long midnight = date.atStartOfDay(place.zone).toInstant().toEpochMilli();
        long[] times = new long[minutes.length];
        for (int i = 0; i < times.length; i++) {
            times[i] = midnight + 60000L * ((long) Math.ceil(minutes[i] + 2) + shiftMinutes[i]);
        }
        return times;
    }

    /** Minutes between solar noon and the moment the sun is at the given altitude. */
    private static double arc(double latitude, double declination, double altitude) {
        double cos = (Math.sin(Math.toRadians(altitude))
                - Math.sin(latitude) * Math.sin(declination))
                / (Math.cos(latitude) * Math.cos(declination));
        return 4 * Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cos))));
    }
}
