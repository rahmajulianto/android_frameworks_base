package com.android.systemui.qs.ios;

import static com.android.systemui.qs.ios.LumaCapsule.say;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.AppOpsManager;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHeadset;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.location.LocationManager;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.nfc.NfcAdapter;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.SystemClock;
import android.provider.Settings;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.util.ArrayMap;
import android.util.ArraySet;

import com.android.internal.telephony.TelephonyIntents;
import com.android.systemui.R;
import com.android.systemui.shared.system.ActivityManagerWrapper;
import com.android.systemui.shared.system.TaskStackChangeListener;

import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/** Watches the state of the phone and reports real changes to the island. */
final class LumaIslandMonitors {
    interface Host {
        void post(LumaCapsule capsule);
        void remove(String key);
        /** The capsule with this key if it is still around. */
        LumaCapsule find(String key);
        void showVolume(int stream);
        void onPackageAdded(String packageName);
    }

    static final String KEY_VOLUME = "volume";
    private static final String KEY_RINGER = "ringer";
    private static final String KEY_CHARGING = "charging";
    private static final String KEY_EARBUDS = "earbuds";
    private static final String KEY_CLIPBOARD = "clipboard";

    private static final int RED = 0xffff3b30;
    private static final int BLUE = 0xff0a84ff;
    private static final int GREEN = 0xff34c759;
    private static final int BRIGHT_GREEN = 0xff30d158;
    private static final int BRIGHT_RED = 0xffff453a;
    private static final int ORANGE = 0xffff9f0a;

    private static final long NOTICE_MS = 10 * 60 * 1000;
    /** How long a switch used in the open Control Center waits for it to close. */
    private static final long SHADE_WAIT_MS = 3000;
    private static final int LOW_EARBUDS = 20;
    private static final int LOW_EARBUDS_REARM = 25;

    private final Context mContext;
    private final Handler mHandler;
    private final LumaIslandSettings mSettings;
    private final Host mHost;
    private final AudioManager mAudio;
    private boolean mInUse;

    LumaIslandMonitors(Context context, Handler handler, LumaIslandSettings settings, Host host) {
        mContext = context;
        mHandler = handler;
        mSettings = settings;
        mHost = host;
        mAudio = context.getSystemService(AudioManager.class);
    }

    void start() {
        watchToggles();
        watchCellular();
        watchBattery();
        watchEarbuds();
        IntentFilter time = new IntentFilter(Intent.ACTION_TIME_CHANGED);
        time.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        mContext.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                schedulePrayer();
            }
        }, time, null, mHandler);
        IntentFilter packages = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        packages.addDataScheme("package");
        mContext.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent.getData() != null) {
                    mHost.onPackageAdded(intent.getData().getSchemeSpecificPart());
                }
            }
        }, packages, null, mHandler);
        onSettingsChanged();
    }

    /** Starts and stops the monitors that cost something while they run. */
    void onSettingsChanged() {
        watchClipboard(mSettings.isOn(LumaIslandSettings.CLIPBOARD));
        watchApps(mSettings.isOn(LumaIslandSettings.WELLBEING));
        schedulePrayer();
    }

    /** @param inUse whether the screen is on and unlocked */
    void setInUse(boolean inUse) {
        if (mInUse == inUse) return;
        mInUse = inUse;
        if (mAppListener != null) trackApp();
    }

    private String t(String english, String indonesian) {
        return say(mContext, english, indonesian);
    }

    private LumaCapsule control(String key, String setting, int glyph, boolean badge,
            int accent) {
        LumaCapsule c = new LumaCapsule(key, LumaCapsule.CONTROL, setting)
                .icon(glyph, badge, accent);
        c.remainingMs = mSettings.durationMs;
        return c;
    }

    private LumaCapsule notice(String key, String setting, int glyph, int accent) {
        LumaCapsule c = new LumaCapsule(key, LumaCapsule.NOTICE, setting)
                .icon(glyph, false, accent);
        c.remainingMs = mSettings.durationMs;
        c.validUntil = SystemClock.elapsedRealtime() + NOTICE_MS;
        c.acknowledge = true;
        return c;
    }

    // ---- volume, ringer and radios ----

    /** Null if this stream has no capsule of its own. */
    LumaCapsule volume(int stream) {
        if (mAudio == null || stream != AudioManager.STREAM_MUSIC
                && stream != AudioManager.STREAM_RING) {
            return null;
        }
        int max = mAudio.getStreamMaxVolume(stream);
        if (max <= 0) return null;
        int percent = mAudio.isStreamMute(stream) ? 0
                : Math.round(mAudio.getStreamVolume(stream) * 100f / max);
        LumaCapsule c = control(KEY_VOLUME, LumaIslandSettings.VOLUME, percent == 0
                ? R.drawable.ic_luma_volume_mute : percent < 50 ? R.drawable.ic_luma_volume_low
                : R.drawable.ic_luma_volume_high, false, 0xffffffff);
        c.left = "Volume";
        c.text(percent + "%", "Volume", stream == AudioManager.STREAM_MUSIC
                ? t("Media volume", "Volume media") : t("Ringtone volume", "Volume nada dering"));
        c.level = percent;
        c.showBar = true;
        c.panel = new Intent(Settings.Panel.ACTION_VOLUME);
        return c;
    }

    private void toggle(String key, String setting, String name, boolean on, int glyph,
            boolean badge, int accent, String detail, String panel) {
        LumaCapsule c = control(key, setting, glyph, badge, accent);
        c.text(name + (on ? " On" : " Off"), name, detail);
        c.rightShort = on ? "On" : "Off";
        c.panel = new Intent(panel);
        c.validUntil = SystemClock.elapsedRealtime() + SHADE_WAIT_MS;
        mHost.post(c);
    }

    private void watchToggles() {
        final LocationManager location = mContext.getSystemService(LocationManager.class);
        final WifiManager wifi = mContext.getSystemService(WifiManager.class);
        final BluetoothAdapter bluetooth = BluetoothAdapter.getDefaultAdapter();
        final NfcAdapter nfc = NfcAdapter.getDefaultAdapter(mContext);
        IntentFilter filter = new IntentFilter(AudioManager.VOLUME_CHANGED_ACTION);
        filter.addAction(AudioManager.RINGER_MODE_CHANGED_ACTION);
        filter.addAction(LocationManager.MODE_CHANGED_ACTION);
        filter.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        if (nfc != null) filter.addAction(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED);
        mContext.registerReceiver(new BroadcastReceiver() {
            private int mRinger = mAudio == null ? -1 : mAudio.getRingerMode();
            private boolean mLocation = location != null && location.isLocationEnabled();
            private boolean mWifi = wifi != null && wifi.isWifiEnabled();
            private boolean mBluetooth = bluetooth != null && bluetooth.isEnabled();
            private boolean mNfc = nfc != null && nfc.isEnabled();

            @Override
            public void onReceive(Context context, Intent intent) {
                if (isInitialStickyBroadcast() || intent.getAction() == null) return;
                switch (intent.getAction()) {
                    case AudioManager.VOLUME_CHANGED_ACTION:
                        onVolume(intent);
                        break;
                    case AudioManager.RINGER_MODE_CHANGED_ACTION:
                        onRinger();
                        break;
                    case LocationManager.MODE_CHANGED_ACTION:
                        if (location == null || location.isLocationEnabled() == mLocation) return;
                        mLocation = !mLocation;
                        toggle("location", LumaIslandSettings.LOCATION,
                                t("Location", "Lokasi"), mLocation, R.drawable.ic_luma_location,
                                false, mLocation ? BRIGHT_GREEN : BRIGHT_RED, mLocation
                                ? t("Location turned on", "Lokasi dinyalakan")
                                : t("Location turned off", "Lokasi dimatikan"),
                                Settings.ACTION_LOCATION_SOURCE_SETTINGS);
                        break;
                    case WifiManager.WIFI_STATE_CHANGED_ACTION:
                        int wifiState = intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, -1);
                        if (wifiState == (mWifi ? WifiManager.WIFI_STATE_DISABLED
                                : WifiManager.WIFI_STATE_ENABLED)) {
                            mWifi = !mWifi;
                            toggle("wifi", LumaIslandSettings.WIFI, "Wi-Fi", mWifi,
                                    mWifi ? R.drawable.ic_luma_wifi : R.drawable.ic_luma_wifi_off,
                                    true, mWifi ? BLUE : RED, mWifi
                                    ? t("Wi-Fi turned on", "Wi-Fi dinyalakan")
                                    : t("Wi-Fi turned off", "Wi-Fi dimatikan"),
                                    Settings.Panel.ACTION_WIFI);
                        }
                        break;
                    case BluetoothAdapter.ACTION_STATE_CHANGED:
                        int btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1);
                        if (btState == (mBluetooth ? BluetoothAdapter.STATE_OFF
                                : BluetoothAdapter.STATE_ON)) {
                            mBluetooth = !mBluetooth;
                            toggle("bluetooth", LumaIslandSettings.BLUETOOTH, "Bluetooth",
                                    mBluetooth, mBluetooth ? R.drawable.ic_luma_bluetooth
                                    : R.drawable.ic_luma_bluetooth_off, true,
                                    mBluetooth ? BLUE : RED, mBluetooth
                                    ? t("Bluetooth turned on", "Bluetooth dinyalakan")
                                    : t("Bluetooth turned off", "Bluetooth dimatikan"),
                                    Settings.Panel.ACTION_BLUETOOTH);
                        }
                        break;
                    case NfcAdapter.ACTION_ADAPTER_STATE_CHANGED:
                        int nfcState = intent.getIntExtra(NfcAdapter.EXTRA_ADAPTER_STATE, -1);
                        if (nfcState == (mNfc ? NfcAdapter.STATE_OFF : NfcAdapter.STATE_ON)) {
                            mNfc = !mNfc;
                            toggle("nfc", LumaIslandSettings.NFC, "NFC", mNfc,
                                    R.drawable.ic_luma_nfc, false, mNfc ? BLUE : BRIGHT_RED, mNfc
                                    ? t("NFC turned on", "NFC dinyalakan")
                                    : t("NFC turned off", "NFC dimatikan"),
                                    Settings.Panel.ACTION_NFC);
                        }
                        break;
                    default:
                        break;
                }
            }

            private void onVolume(Intent intent) {
                int stream = intent.getIntExtra(AudioManager.EXTRA_VOLUME_STREAM_TYPE, -1);
                if (intent.getIntExtra(AudioManager.EXTRA_VOLUME_STREAM_VALUE, -1)
                        == intent.getIntExtra(AudioManager.EXTRA_PREV_VOLUME_STREAM_VALUE, -1)) {
                    return;
                }
                // Changing the ringer mode also moves the ring volume; only the mode is news.
                if (stream == AudioManager.STREAM_RING && (mAudio.getRingerMode() != mRinger
                        || mHost.find(KEY_RINGER) != null)) {
                    return;
                }
                mHost.showVolume(stream);
            }

            private void onRinger() {
                int mode = mAudio.getRingerMode();
                if (mode == mRinger) return;
                mRinger = mode;
                LumaCapsule c;
                if (mode == AudioManager.RINGER_MODE_NORMAL) {
                    c = control(KEY_RINGER, LumaIslandSettings.RINGER, R.drawable.ic_luma_ring,
                            true, GREEN).text(t("Ring", "Dering"), t("Ring", "Dering"),
                            t("Ring mode is on", "Mode dering aktif"));
                } else if (mode == AudioManager.RINGER_MODE_VIBRATE) {
                    c = control(KEY_RINGER, LumaIslandSettings.RINGER,
                            R.drawable.ic_luma_vibrate, true, ORANGE).text(
                            t("Vibrate", "Getar"), t("Vibrate", "Getar"),
                            t("Vibrate mode is on", "Mode getar aktif"));
                } else {
                    c = control(KEY_RINGER, LumaIslandSettings.RINGER, R.drawable.ic_luma_silent,
                            true, RED).text("Silent", "Silent",
                            t("Silent mode is on", "Mode senyap aktif"));
                }
                c.panel = new Intent(Settings.Panel.ACTION_VOLUME);
                c.validUntil = SystemClock.elapsedRealtime() + SHADE_WAIT_MS;
                mHost.post(c);
            }
        }, filter, null, mHandler);
    }

    // ---- mobile data ----

    /** The setting that belongs to the SIM used for data; see DataEnabledSettings. */
    private String cellularKey() {
        int sub = SubscriptionManager.getDefaultDataSubscriptionId();
        if (!SubscriptionManager.isValidSubscriptionId(sub)) return null;
        return TelephonyManager.getDefault().getSimCount() == 1
                ? Settings.Global.MOBILE_DATA : Settings.Global.MOBILE_DATA + sub;
    }

    private void watchCellular() {
        final ContentObserver observer = new ContentObserver(mHandler) {
            private String mKey = cellularKey();
            private int mValue = read(mKey);

            private int read(String key) {
                return key == null ? -1
                        : Settings.Global.getInt(mContext.getContentResolver(), key, -1);
            }

            @Override
            public void onChange(boolean selfChange) {
                String key = cellularKey();
                int value = read(key);
                // A different data SIM or a first value is a new baseline, not a switch.
                boolean toggled = TextUtils.equals(key, mKey) && mValue >= 0 && value >= 0
                        && value != mValue;
                mKey = key;
                mValue = value;
                if (!toggled) return;
                boolean on = value != 0;
                toggle("cellular", LumaIslandSettings.CELLULAR, t("Cellular", "Seluler"), on,
                        on ? R.drawable.ic_luma_cellular : R.drawable.ic_luma_cellular_off, true,
                        on ? GREEN : RED, on
                        ? t("Mobile data turned on", "Data seluler dinyalakan")
                        : t("Mobile data turned off", "Data seluler dimatikan"),
                        Settings.Panel.ACTION_MOBILE_DATA);
            }
        };
        Runnable observe = () -> {
            mContext.getContentResolver().unregisterContentObserver(observer);
            mContext.getContentResolver().registerContentObserver(
                    Settings.Global.getUriFor(Settings.Global.MOBILE_DATA), false, observer);
            String key = cellularKey();
            if (key != null && !Settings.Global.MOBILE_DATA.equals(key)) {
                mContext.getContentResolver().registerContentObserver(
                        Settings.Global.getUriFor(key), false, observer);
            }
        };
        observe.run();
        mContext.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                observe.run();
                observer.onChange(false);
            }
        }, new IntentFilter(TelephonyIntents.ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED),
                null,
                mHandler);
    }

    // ---- battery ----

    private int mBattery = -1;

    void showCharging(int level) {
        if (level >= 0 && level <= 100) mBattery = level;
        if (mBattery < 0) return;
        LumaCapsule c = control(KEY_CHARGING, LumaIslandSettings.CHARGING,
                R.drawable.ic_luma_island_bolt, false, BRIGHT_GREEN);
        c.left = t("Charging", "Mengisi");
        c.text(mBattery + "%", t("Charging", "Mengisi daya"),
                t("The battery is charging", "Baterai sedang diisi"));
        c.level = mBattery;
        c.showBar = true;
        c.panel = new Intent(Intent.ACTION_POWER_USAGE_SUMMARY);
        mHost.post(c);
    }

    private void watchBattery() {
        mContext.registerReceiver(new BroadcastReceiver() {
            private int mPlugged = -1;
            private boolean mHot;

            @Override
            public void onReceive(Context context, Intent intent) {
                int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                if (level >= 0 && scale > 0) mBattery = Math.round(level * 100f / scale);
                int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                if (plugged != 0 && mPlugged == 0) {
                    showCharging(mBattery);
                } else if (plugged == 0) {
                    mHost.remove(KEY_CHARGING);
                }
                mPlugged = plugged;
                onTemperature(intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,
                        Integer.MIN_VALUE) / 10f);
            }

            private void onTemperature(float degrees) {
                if (degrees < -20 || degrees > 100) return;
                if (!mSettings.isOn(LumaIslandSettings.TEMPERATURE)
                        || degrees <= mSettings.temperatureLimit - 2) {
                    mHot = false;
                    return;
                }
                if (mHot || degrees < mSettings.temperatureLimit) return;
                mHot = true;
                NumberFormat format = NumberFormat.getInstance(
                        mContext.getResources().getConfiguration().getLocales().get(0));
                format.setMinimumFractionDigits(1);
                format.setMaximumFractionDigits(1);
                String value = format.format(degrees) + "\u00b0C";
                LumaCapsule c = notice("temperature", LumaIslandSettings.TEMPERATURE,
                        R.drawable.ic_luma_thermometer, degrees >= 45 ? BRIGHT_RED : 0xffff6b35);
                c.text(value, t("Battery temperature", "Suhu baterai"),
                        t("The battery is at " + value + ", above your limit of ",
                                "Suhu baterai " + value + ", mencapai ambang ")
                                + mSettings.temperatureLimit + "\u00b0C.");
                c.panel = new Intent(Intent.ACTION_POWER_USAGE_SUMMARY);
                mHost.post(c);
            }
        }, new IntentFilter(Intent.ACTION_BATTERY_CHANGED), null, mHandler);
    }

    // ---- earbuds ----

    private void watchEarbuds() {
        IntentFilter filter = new IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
        filter.addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_BATTERY_LEVEL_CHANGED);
        mContext.registerReceiver(new BroadcastReceiver() {
            private final ArrayMap<String, Long> mShownAt = new ArrayMap<>();
            private final Set<String> mLow = new ArraySet<>();
            private String mCurrent;

            @Override
            public void onReceive(Context context, Intent intent) {
                BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (device == null) return;
                String address = device.getAddress();
                long now = SystemClock.elapsedRealtime();
                Long shownAt = mShownAt.get(address);
                if (BluetoothDevice.ACTION_BATTERY_LEVEL_CHANGED.equals(intent.getAction())) {
                    int level = intent.getIntExtra(BluetoothDevice.EXTRA_BATTERY_LEVEL, -1);
                    if (level < 0 || shownAt == null) return;
                    if (now - shownAt < 12000 && mHost.find(KEY_EARBUDS) != null) {
                        show(device, level);
                    }
                    checkLow(device, level);
                    return;
                }
                int state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1);
                if (state == BluetoothProfile.STATE_CONNECTED) {
                    // Both profiles connect one after the other for the same earbuds.
                    if (shownAt != null && now - shownAt < 5000) return;
                    mShownAt.put(address, now);
                    int level = device.getBatteryLevel();
                    show(device, level);
                    if (level < 0) {
                        mHandler.postDelayed(() -> {
                            int late = device.getBatteryLevel();
                            if (late < 0 || !device.isConnected()) return;
                            if (mHost.find(KEY_EARBUDS) != null) show(device, late);
                            checkLow(device, late);
                        }, 1500);
                    } else {
                        checkLow(device, level);
                    }
                } else if (state == BluetoothProfile.STATE_DISCONNECTED
                        && !device.isConnected()) {
                    mShownAt.remove(address);
                    mLow.remove(address);
                    if (address.equals(mCurrent)) mHost.remove(KEY_EARBUDS);
                }
            }

            private void show(BluetoothDevice device, int level) {
                mCurrent = device.getAddress();
                String name = device.getAliasName();
                if (TextUtils.isEmpty(name)) name = t("Bluetooth audio", "Audio Bluetooth");
                LumaCapsule c = control(KEY_EARBUDS, LumaIslandSettings.EARBUDS,
                        R.drawable.ic_luma_earbuds, false, colour(level));
                String connected = t("Connected", "Tersambung");
                c.text(connected, name, level < 0 ? connected
                        : connected + " \u2022 " + t("Battery ", "Baterai ") + level + "%");
                if (level >= 0) {
                    c.rightKind = LumaCapsule.RIGHT_RING;
                    c.level = level;
                }
                c.panel = new Intent(Settings.Panel.ACTION_BLUETOOTH);
                mHost.post(c);
            }

            private void checkLow(BluetoothDevice device, int level) {
                String address = device.getAddress();
                if (level > LOW_EARBUDS_REARM) mLow.remove(address);
                if (level > LOW_EARBUDS || !mSettings.isOn(LumaIslandSettings.EARBUDS)
                        || !mSettings.isOn(LumaIslandSettings.EARBUDS_LOW)
                        || !mLow.add(address)) {
                    return;
                }
                String name = device.getAliasName();
                LumaCapsule c = notice("earbuds_low", LumaIslandSettings.EARBUDS_LOW,
                        R.drawable.ic_luma_earbuds, colour(level));
                c.text(t("Low, ", "Lemah, ") + level + "%",
                        TextUtils.isEmpty(name) ? t("Bluetooth audio", "Audio Bluetooth") : name,
                        t("Battery is low: ", "Baterai lemah: ") + level + "%");
                c.rightShort = level + "%";
                c.panel = new Intent(Settings.Panel.ACTION_BLUETOOTH);
                mHost.post(c);
            }

            private int colour(int level) {
                return level < 0 ? BLUE : level <= 15 ? RED : level <= 30 ? ORANGE : GREEN;
            }
        }, filter, null, mHandler);
    }

    // ---- clipboard ----

    private AppOpsManager.OnOpNotedListener mClipboardListener;
    private long mCopiedAt;

    /** Learns only that something was written; the content is never read. */
    private void watchClipboard(boolean on) {
        if (on == (mClipboardListener != null)) return;
        AppOpsManager ops = mContext.getSystemService(AppOpsManager.class);
        if (!on) {
            ops.stopWatchingNoted(mClipboardListener);
            mClipboardListener = null;
            return;
        }
        mClipboardListener = (code, uid, packageName, result) -> mHandler.post(() -> {
            long now = SystemClock.elapsedRealtime();
            if (result != AppOpsManager.MODE_ALLOWED || !mInUse || now - mCopiedAt < 300
                    || mContext.getPackageName().equals(packageName)) {
                return;
            }
            mCopiedAt = now;
            mHost.post(control(KEY_CLIPBOARD, LumaIslandSettings.CLIPBOARD,
                    R.drawable.ic_luma_clipboard, true, BLUE).text(t("Copied", "Disalin"),
                    t("Clipboard", "Papan klip"),
                    t("The clipboard has changed", "Papan klip berubah")));
        });
        ops.startWatchingNoted(new int[] {AppOpsManager.OP_WRITE_CLIPBOARD}, mClipboardListener);
    }

    // ---- time spent in chosen apps ----

    private TaskStackChangeListener mAppListener;
    private final Map<String, Long> mUsed = new ArrayMap<>();
    private String mTracked;
    private long mTrackedSince;
    private final Runnable mReminder = this::trackApp;

    private void watchApps(boolean on) {
        if (on && mAppListener == null) {
            mAppListener = new TaskStackChangeListener() {
                @Override
                public void onTaskStackChanged() {
                    trackApp();
                }
            };
            ActivityManagerWrapper.getInstance().registerTaskStackListener(mAppListener);
        } else if (!on && mAppListener != null) {
            ActivityManagerWrapper.getInstance().unregisterTaskStackListener(mAppListener);
            mAppListener = null;
            mHandler.removeCallbacks(mReminder);
            mTracked = null;
            mUsed.clear();
            return;
        }
        if (on) trackApp();
    }

    private void trackApp() {
        mHandler.removeCallbacks(mReminder);
        long now = SystemClock.elapsedRealtime();
        if (mTracked != null) {
            Long before = mUsed.get(mTracked);
            mUsed.put(mTracked, (before == null ? 0 : before) + now - mTrackedSince);
        }
        String app = null;
        if (mInUse) {
            ActivityManager.RunningTaskInfo task =
                    ActivityManagerWrapper.getInstance().getRunningTask();
            if (task != null && task.topActivity != null) app = task.topActivity.getPackageName();
        }
        mTracked = app != null && mSettings.wellbeingPackages.contains(app) ? app : null;
        mTrackedSince = now;
        if (mTracked == null) return;
        long limit = mSettings.wellbeingMinutes * 60000L;
        Long used = mUsed.get(mTracked);
        long left = limit - (used == null ? 0 : used);
        if (left <= 0) {
            mUsed.put(mTracked, 0L);
            remind(mTracked);
            left = limit;
        }
        mHandler.postDelayed(mReminder, left);
    }

    private void remind(String app) {
        PackageManager pm = mContext.getPackageManager();
        LumaCapsule c = notice("wellbeing", LumaIslandSettings.WELLBEING,
                R.drawable.ic_luma_island_clock, 0xffffb74d);
        String name = app;
        try {
            name = pm.getApplicationLabel(pm.getApplicationInfo(app, 0)).toString();
            c.picture = pm.getApplicationIcon(app);
        } catch (PackageManager.NameNotFoundException ignored) {
            // The reminder still works with the package name.
        }
        int minutes = mSettings.wellbeingMinutes;
        c.text(minutes + t(" min", " mnt"), name,
                t("You have used " + name + " for " + minutes + " minutes since the last "
                        + "reminder.", "Anda telah menggunakan " + name + " selama " + minutes
                        + " menit sejak pengingat terakhir."));
        c.validUntil = SystemClock.elapsedRealtime() + 60000;
        mHost.post(c);
    }

    // ---- prayer times ----

    private final AlarmManager.OnAlarmListener mPrayerAlarm = this::onPrayer;
    private long mPrayerAt;
    private int mPrayer;

    private void schedulePrayer() {
        AlarmManager alarms = mContext.getSystemService(AlarmManager.class);
        alarms.cancel(mPrayerAlarm);
        mPrayerAt = 0;
        if (!mSettings.isOn(LumaIslandSettings.PRAYER)) return;
        long now = System.currentTimeMillis();
        LocalDate today = Instant.ofEpochMilli(now).atZone(mSettings.prayerPlace.zone)
                .toLocalDate();
        for (int day = 0; day < 2; day++) {
            long[] times = LumaPrayerTimes.of(today.plusDays(day), mSettings.prayerPlace,
                    mSettings.prayerShift);
            for (int i = 0; i < times.length; i++) {
                if (mSettings.prayerOn[i] && times[i] > now
                        && (mPrayerAt == 0 || times[i] < mPrayerAt)) {
                    mPrayerAt = times[i];
                    mPrayer = i;
                }
            }
        }
        // Not a wake-up alarm: an island nobody can see does not have to wake the phone.
        if (mPrayerAt != 0) {
            alarms.setExact(AlarmManager.RTC, mPrayerAt, "LumaPrayer", mPrayerAlarm, mHandler);
        }
    }

    private void onPrayer() {
        long at = mPrayerAt;
        long late = System.currentTimeMillis() - at;
        String name = LumaPrayerTimes.LABELS[mPrayer];
        schedulePrayer();
        if (at == 0 || late < 0 || late >= NOTICE_MS) return;
        java.text.DateFormat format = DateFormat.getTimeFormat(mContext);
        format.setTimeZone(TimeZone.getTimeZone(mSettings.prayerPlace.zone));
        String time = format.format(new Date(at));
        LumaCapsule c = notice("prayer", LumaIslandSettings.PRAYER, R.drawable.ic_luma_mosque,
                0xff30e879);
        c.text(name + " " + time, name + " " + time, String.format(Locale.ROOT,
                t("It is time for the %s prayer (estimate).",
                        "Telah memasuki waktu salat %s (perkiraan)."), name));
        c.rightShort = time;
        c.validUntil = SystemClock.elapsedRealtime() + NOTICE_MS - late;
        mHost.post(c);
    }
}
