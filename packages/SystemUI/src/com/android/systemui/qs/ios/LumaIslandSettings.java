package com.android.systemui.qs.ios;

import android.app.ActivityManager;
import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.ArrayMap;
import android.util.ArraySet;

import java.util.Locale;
import java.util.Set;

/**
 * Per-user options of the Dynamic Island. The same keys are written by
 * com.android.settings.display.LumaIslandSettings; a missing key means the default below.
 */
final class LumaIslandSettings {
    static final String VOLUME = "luma_island_volume";
    static final String RINGER = "luma_island_ringer";
    static final String WIFI = "luma_island_wifi";
    static final String BLUETOOTH = "luma_island_bluetooth";
    static final String CELLULAR = "luma_island_cellular";
    static final String LOCATION = "luma_island_location";
    static final String NFC = "luma_island_nfc";
    static final String CHARGING = "luma_island_charging";
    static final String EARBUDS = "luma_island_earbuds";
    static final String EARBUDS_LOW = "luma_island_earbuds_low";
    static final String MEDIA = "luma_island_media";
    static final String ONGOING = "luma_island_ongoing";
    static final String ALERTS = "luma_island_alerts";
    static final String OTP = "luma_island_otp";
    static final String WHATSAPP = "luma_island_whatsapp";
    static final String TELEGRAM = "luma_island_telegram";
    static final String PLAY_STORE = "luma_island_play_store";
    static final String DOWNLOAD = "luma_island_download";
    static final String GOJEK = "luma_island_gojek";
    static final String SHOPEE = "luma_island_shopee";
    static final String GRAB = "luma_island_grab";
    static final String CLIPBOARD = "luma_island_clipboard";
    static final String WELLBEING = "luma_island_wellbeing";
    static final String TEMPERATURE = "luma_island_temperature";
    static final String PRAYER = "luma_island_prayer";

    private static final String POSITION = "luma_island_position";
    private static final String DURATION = "luma_island_duration_ms";
    private static final String PROMO = "luma_island_promo_keywords";
    private static final String WELLBEING_MINUTES = "luma_island_wellbeing_minutes";
    private static final String WELLBEING_PACKAGES = "luma_island_wellbeing_packages";
    private static final String TEMPERATURE_LIMIT = "luma_island_temperature_limit";
    private static final String PRAYER_CITY = "luma_island_prayer_city";
    private static final String PRAYER_LATITUDE = "luma_island_prayer_latitude";
    private static final String PRAYER_LONGITUDE = "luma_island_prayer_longitude";
    private static final String PRAYER_ZONE = "luma_island_prayer_zone";
    /** Suffixed with a name from {@link LumaPrayerTimes#NAMES}. */
    private static final String PRAYER_ON = "luma_island_prayer_on_";
    private static final String PRAYER_SHIFT = "luma_island_prayer_shift_";

    static final int POSITION_AUTO = 0;
    static final int POSITION_CAMERA = 1;
    static final int POSITION_BELOW = 2;

    private static final String DEFAULT_PROMO =
            "promo,diskon,voucher,cashback,gratis ongkir,klaim,flash sale,hemat";

    private static final String[] ON_BY_DEFAULT = {VOLUME, RINGER, WIFI, BLUETOOTH, CELLULAR,
            LOCATION, NFC, CHARGING, EARBUDS, EARBUDS_LOW, MEDIA, ONGOING, ALERTS, OTP, WHATSAPP,
            TELEGRAM, PLAY_STORE, DOWNLOAD, GOJEK, SHOPEE, GRAB};
    private static final String[] OFF_BY_DEFAULT = {CLIPBOARD, WELLBEING, TEMPERATURE, PRAYER};
    private static final String[] VALUES = {POSITION, DURATION, PROMO, WELLBEING_MINUTES,
            WELLBEING_PACKAGES, TEMPERATURE_LIMIT, PRAYER_CITY, PRAYER_LATITUDE, PRAYER_LONGITUDE,
            PRAYER_ZONE};

    private final ContentResolver mResolver;
    private final ArrayMap<String, Boolean> mSwitches = new ArrayMap<>();

    int position;
    long durationMs;
    String[] promoKeywords;
    int wellbeingMinutes;
    Set<String> wellbeingPackages;
    int temperatureLimit;
    LumaPrayerTimes.Place prayerPlace;
    final boolean[] prayerOn = new boolean[LumaPrayerTimes.NAMES.length];
    final int[] prayerShift = new int[LumaPrayerTimes.NAMES.length];

    LumaIslandSettings(Context context, Handler handler, Runnable onChanged) {
        mResolver = context.getContentResolver();
        load();
        ContentObserver observer = new ContentObserver(handler) {
            @Override
            public void onChange(boolean selfChange) {
                load();
                onChanged.run();
            }
        };
        observe(observer, ON_BY_DEFAULT);
        observe(observer, OFF_BY_DEFAULT);
        observe(observer, VALUES);
        for (String name : LumaPrayerTimes.NAMES) {
            observe(observer, PRAYER_ON + name, PRAYER_SHIFT + name);
        }
    }

    private void observe(ContentObserver observer, String... keys) {
        for (String key : keys) {
            mResolver.registerContentObserver(Settings.System.getUriFor(key), false, observer,
                    UserHandle.USER_ALL);
        }
    }

    boolean isOn(String key) {
        return Boolean.TRUE.equals(mSwitches.get(key));
    }

    /** Re-reads everything for the current user. */
    void load() {
        int user = ActivityManager.getCurrentUser();
        for (String key : ON_BY_DEFAULT) mSwitches.put(key, number(key, 1, 0, 1, user) != 0);
        for (String key : OFF_BY_DEFAULT) mSwitches.put(key, number(key, 0, 0, 1, user) != 0);
        position = number(POSITION, POSITION_AUTO, POSITION_AUTO, POSITION_BELOW, user);
        durationMs = number(DURATION, 3000, 1000, 30000, user);
        promoKeywords = text(PROMO, DEFAULT_PROMO, user).toLowerCase(Locale.ROOT).split(",");
        for (int i = 0; i < promoKeywords.length; i++) promoKeywords[i] = promoKeywords[i].trim();
        wellbeingMinutes = number(WELLBEING_MINUTES, 20, 1, 120, user);
        wellbeingPackages = new ArraySet<>();
        for (String p : text(WELLBEING_PACKAGES, "com.instagram.android", user).split(",")) {
            if (!p.trim().isEmpty()) wellbeingPackages.add(p.trim());
        }
        temperatureLimit = number(TEMPERATURE_LIMIT, 40, 35, 50, user);
        prayerPlace = LumaPrayerTimes.place(text(PRAYER_CITY, "Jakarta", user),
                text(PRAYER_LATITUDE, "", user), text(PRAYER_LONGITUDE, "", user),
                text(PRAYER_ZONE, "", user));
        for (int i = 0; i < LumaPrayerTimes.NAMES.length; i++) {
            prayerOn[i] = number(PRAYER_ON + LumaPrayerTimes.NAMES[i], 1, 0, 1, user) != 0;
            prayerShift[i] = number(PRAYER_SHIFT + LumaPrayerTimes.NAMES[i], 0, -30, 30, user);
        }
    }

    private int number(String key, int def, int min, int max, int user) {
        return Math.max(min, Math.min(max,
                Settings.System.getIntForUser(mResolver, key, def, user)));
    }

    private String text(String key, String def, int user) {
        String value = Settings.System.getStringForUser(mResolver, key, user);
        return value != null ? value : def;
    }
}
