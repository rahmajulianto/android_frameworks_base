package com.android.systemui.qs.ios;

import static com.android.systemui.qs.ios.LumaCapsule.say;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.os.Parcelable;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.util.ArrayMap;

import com.android.systemui.Dependency;
import com.android.systemui.R;
import com.android.systemui.statusbar.NotificationLockscreenUserManager;
import com.android.systemui.statusbar.notification.collection.NotificationEntry;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns notifications into capsules. Everything is matched on the device and nothing that was read
 * from a notification is ever logged. Channel names and phrases of the delivery apps come from the
 * reference app and could not be checked against live orders.
 */
final class LumaIslandNotifications {
    private static final int WHATSAPP_GREEN = 0xff25d366;
    private static final int TELEGRAM_BLUE = 0xff229ed9;
    private static final int MESSAGE_GREEN = 0xff34c759;

    private static final long MINUTE = 60 * 1000L;
    private static final long DONE_MS = 2500;
    private static final long REPLAY_MS = 10 * 1000;
    /** More than any view shows. Apps may send several thousand characters with every update. */
    private static final int MAX_TEXT = 600;

    private static final List<String> TELEGRAM_APPS = Arrays.asList("org.telegram.messenger",
            "org.telegram.messenger.web", "com.radolyn.ayugram", "com.exteragram.messenger",
            "org.exteragram.messenger");
    private static final List<String> OTP_APPS = Arrays.asList("com.android.mms",
            "com.android.messaging", "com.google.android.apps.messaging",
            "com.google.android.gm", "com.android.email");
    private static final List<String> DOWNLOAD_APPS = Arrays.asList(
            "com.android.providers.downloads", "com.android.chrome",
            "com.google.android.apps.docs");
    private static final String PLAY_STORE = "com.android.vending";
    private static final String GOJEK = "com.gojek.app";
    private static final String SHOPEE = "com.shopee.id";
    private static final String GRAB = "com.grabtaxi.passenger";

    private static final Pattern OTP_AFTER_WORD = pattern("\\b(?:otp|kode\\s+(?:otp|verifikasi"
            + "|autentikasi|keamanan|login|masuk)|verification\\s+code|security\\s+code"
            + "|one[- ]time\\s+(?:code|password)|2fa(?:\\s+code)?)\\b[^\\d.!?\\n]{0,32}"
            + "(?<![\\d+])([0-9]{4,8})(?!\\d|[.,]\\d)");
    private static final Pattern OTP_BEFORE_WORD = pattern("(?<![\\d+])([0-9]{4,8})"
            + "(?!\\d|[.,]\\d)\\s+(?:adalah|is)\\s+(?:kode\\s+(?:otp|verifikasi|keamanan|login)"
            + "|your\\s+(?:otp|verification\\s+code))\\b");
    private static final Pattern PERCENT = Pattern.compile("(?<!\\d)(\\d{1,3})\\s*%");
    // Every repetition is bounded: an open one is quadratic on a long run of digits or spaces.
    private static final Pattern RATIO = pattern("(?<!\\d)\\d{1,9}(?:[.,]\\d{1,3})?\\s{0,3}(?:[kmg]b)?"
            + "\\s{0,3}/\\s{0,3}\\d{1,9}(?:[.,]\\d{1,3})?\\s{0,3}(?:kb|mb|gb)");
    private static final Pattern TRANSFER = pattern("\\b(?:mengirim|sending|mengunggah|uploading"
            + "|mengunduh|downloading|mencadangkan|backing up)\\b");
    private static final Pattern INCOMING = pattern("\\b(?:mengunduh|downloading)\\b");
    private static final Pattern CALL = pattern(
            "\\b(?:panggilan|calling|ongoing call|voice call|video call)\\b");
    private static final Pattern VOICE = pattern(
            "\\b(?:pesan suara|voice message|voice note|audio message)\\b");
    private static final Pattern MUSIC = pattern("\\b(?:music|musik|lagu|podcast)\\b");
    private static final Pattern PLAYBACK = pattern(
            "\\b(?:play|pause|putar|jeda|stop|hentikan)\\b");
    private static final Pattern INSTALLED = pattern("\\b(?:berhasil diinstal|berhasil terpasang"
            + "|telah terpasang|terpasang|installed successfully|installed)\\b");
    private static final Pattern NOT_INSTALLED = pattern("\\b(?:belum|tidak|not|failed|gagal"
            + "|uninstalled|uninstalling|dihapus|dicopot|hapus instalasi|dibatalkan|cancelled"
            + "|canceled|akan|will)\\b");
    private static final Pattern INSTALLING = pattern("\\b(?:menginstal|installing)\\b");
    private static final Pattern PENDING = pattern("\\b(?:menunggu|pending|waiting)\\b");
    private static final Pattern PLAY_BUSY = pattern("\\b(?:mengunduh|downloading|menginstal"
            + "|installing|menunggu|pending|memperbarui|updating)\\b");

    // Food and rides.
    private static final Pattern ETA = pattern("\\b(\\d{1,3})\\s*(?:mnt|menit|min|mins|minutes)\\b");
    private static final Pattern CLAUSES = Pattern.compile("[.!?\\n\\r,;|\u2022]+");
    private static final Pattern NOT_YET = pattern("\\b(?:belum|akan|bakal|segera|hampir|estimasi"
            + "|perkiraan|expected|estimated|not|will|almost|jika|if)\\b");
    private static final Pattern CANCELLED = pattern("\\b(?:pesanan(?:mu|nya)?|order|perjalanan|ride"
            + "|pengantaran|pengiriman)\\b.{0,24}\\b(?:dibatalkan|dihentikan|cancelled|canceled)\\b"
            + "|^\\s*dibatalkan\\s*$");
    private static final Pattern COMPLETED = pattern("\\b(?:pesanan(?:mu|nya)?|order|pengiriman|pengantaran"
            + "|perjalanan|ride|delivery)\\b.{0,24}\\b(?:selesai|diterima|diselesaikan|diantarkan"
            + "|completed|delivered|complete)\\b|^\\s*(?:selesai|completed|delivered)\\s*$");
    private static final Pattern PARTLY = pattern("\\b(?:selesai\\s+(?:disiapkan|diproses|dimasak"
            + "|dibuat|diambil|dikemas)|diterima\\s+(?:oleh\\s+|di\\s+)?(?:resto|restoran|merchant"
            + "|penjual|driver|kurir|sistem|toko|seller)|(?:received|accepted)\\s+by"
            + "|completed\\s+(?:preparing|packing|cooking))\\b");
    private static final Pattern ARRIVED = pattern("\\b(?:pesanan(?:mu|nya)?|makanan|paket|order|food"
            + "|package)\\b.{0,24}\\b(?:sampai|tiba|datang|arrived)\\b"
            + "|^\\s*(?:sampai|tiba|arrived)\\s*$");
    private static final Pattern ON_THE_WAY_POINT = pattern("\\b(?:sampai|tiba|datang|arrived)\\s+"
            + "(?:(?:di|ke|at|the)\\s+)*(?:resto|restoran|restaurant|merchant|penjual|toko|gudang"
            + "|hub|pickup|penjemputan|pengambilan|sortir|transit|seller|warehouse|sorting|dalam"
            + "|besok|nanti|sekitar|pukul|jam|pada|in|tomorrow)\\b");
    private static final Pattern PHONE_ACTION = pattern("call|telepon|telp|hubungi|panggil");
    private static final Pattern CHAT_ACTION = pattern("chat|pesan|message|balas");
    private static final Pattern DELIVERING = pattern("\\b(?:diantar|mengantar|antar makanan"
            + "|antar pesanan|jalan ke tempat|menuju lokasi|menuju tempatmu|otw|on the way"
            + "|delivering|heading|arriving|sedang menuju)\\b");
    private static final Pattern PICKING_UP = pattern("\\b(?:ambil makanan|ambil pesanan|ke resto"
            + "|di resto|menuju resto|picked|driver menuju|kurir|ditugaskan|assigned)\\b");
    private static final Pattern PREPARING = pattern("\\b(?:disiapin|disiapkan|nyiapin|menyiapkan"
            + "|diproses|dimasak|preparing|resto|dapur)\\b");
    private static final Pattern GOJEK_WORDS = pattern("\\b(?:gofood|goride|gocar|gosend|driver"
            + "|restoran|resto|disiapin|menyiapkan|diantar|menuju)\\b");
    private static final Pattern SHOPEE_WORDS = pattern("\\b(?:shopeefood|spx|driver|kurir"
            + "|menyiapkan|mengantar|menuju lokasi|sedang dikirim|dalam pengiriman)\\b");
    private static final Pattern GRAB_WORDS = pattern("\\b(?:grabfood|grabbike|grabcar|driver"
            + "|preparing|heading|arriving|diantar)\\b");

    private final Context mContext;
    private final LumaIslandSettings mSettings;
    private final NotificationLockscreenUserManager mUsers =
            Dependency.get(NotificationLockscreenUserManager.class);
    private final ArrayMap<String, Integer> mIconColours = new ArrayMap<>();
    /** Hash of the last code shown, so that an update of the same message stays quiet. */
    private int mLastCode;

    private static Pattern pattern(String expression) {
        return Pattern.compile(expression, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    LumaIslandNotifications(Context context, LumaIslandSettings settings) {
        mContext = context;
        mSettings = settings;
    }

    private String t(String english, String indonesian) {
        return say(mContext, english, indonesian);
    }

    /** False for notifications that must not appear in any form. */
    private boolean isUsable(NotificationEntry entry) {
        if (entry == null || entry.notification == null) return false;
        StatusBarNotification sbn = entry.notification;
        Notification n = sbn.getNotification();
        return n != null && n.extras != null
                && !"android".equals(sbn.getPackageName())
                && !mContext.getPackageName().equals(sbn.getPackageName())
                && (n.flags & Notification.FLAG_GROUP_SUMMARY) == 0
                && n.visibility != Notification.VISIBILITY_SECRET
                && entry.importance != NotificationManager.IMPORTANCE_NONE
                && mUsers.isCurrentProfile(sbn.getUserId());
    }

    /** False if the user hides the content of this notification on the lock screen or by lock. */
    private boolean mayShowContent(NotificationEntry entry) {
        return !mUsers.needsRedaction(entry)
                && !(entry.rowExists() && entry.getRow().isAppLocked());
    }

    // ---- live activities ----

    /**
     * @param shown whether this notification already owns a capsule
     * @return the capsule of a running activity or null if the notification is none
     */
    LumaCapsule live(NotificationEntry entry, boolean shown) {
        if (!isUsable(entry) || entry.shouldSuppressStatusBar()) return null;
        StatusBarNotification sbn = entry.notification;
        Notification n = sbn.getNotification();
        String app = sbn.getPackageName();
        String title = shorten(title(n));
        String text = shorten(text(n));
        LumaCapsule c = null;
        if (GOJEK.equals(app) || SHOPEE.equals(app) || GRAB.equals(app)) {
            c = delivery(entry, title, text, shown);
        } else if (isWhatsapp(app) || TELEGRAM_APPS.contains(app)) {
            String setting = isWhatsapp(app) ? LumaIslandSettings.WHATSAPP
                    : LumaIslandSettings.TELEGRAM;
            int accent = isWhatsapp(app) ? WHATSAPP_GREEN : TELEGRAM_BLUE;
            if (isCall(n, title + ' ' + text)) {
                c = generic(sbn, title, text);
            } else if (isVoiceNote(entry, title + ' ' + text)) {
                c = voiceNote(entry, setting, title);
            } else {
                c = transfer(sbn, setting, accent, text, shown);
            }
        } else if (PLAY_STORE.equals(app)) {
            c = install(sbn, title, text);
        } else if (DOWNLOAD_APPS.contains(app)) {
            c = download(sbn, title, text, shown);
        } else {
            c = generic(sbn, title, text);
        }
        if (c == null || !mSettings.isOn(c.setting)) return null;
        c.intent = n.contentIntent;
        c.sourcePackage = app;
        if (!mayShowContent(entry)) {
            c.title = label(app);
            c.detail = "";
            c.actions.clear();
            if (c.setting.equals(LumaIslandSettings.ONGOING)
                    && c.rightKind == LumaCapsule.RIGHT_TEXT && c.level < 0) {
                c.right = c.title;
            }
            if (c.rightKind == LumaCapsule.RIGHT_WAVE) c.picture = icon(app);
        }
        return c;
    }

    private LumaCapsule base(StatusBarNotification sbn, String setting, int accent, long limitMs) {
        LumaCapsule c = new LumaCapsule(sbn.getKey(), LumaCapsule.LIVE, setting);
        c.accent = accent;
        c.picture = icon(sbn.getPackageName());
        c.validUntil = SystemClock.elapsedRealtime() + limitMs;
        return c;
    }

    private static void finish(LumaCapsule c, String text, long lingerMs) {
        c.right = text;
        c.level = -1;
        c.showBar = false;
        c.validUntil = SystemClock.elapsedRealtime() + lingerMs;
    }

    private LumaCapsule transfer(StatusBarNotification sbn, String setting, int accent,
            String text, boolean shown) {
        Notification n = sbn.getNotification();
        boolean bar = n.extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0
                || n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE);
        // Ordinary chat messages end here, before any text is searched.
        if (!bar && !sbn.isOngoing()) return null;
        String all = shorten(title(n)) + ' ' + text;
        int percent = percent(n, all);
        boolean evidence = TRANSFER.matcher(all).find() || RATIO.matcher(all).find()
                || (bar && PERCENT.matcher(all).find());
        if (!evidence) return null;
        // "Sent" follows a capsule. Without this it would return with every later update.
        if (percent >= 100 && !shown) return null;
        LumaCapsule c = base(sbn, setting, accent, 30 * MINUTE);
        c.text(percent >= 0 ? percent + "%" : t("Working", "Memproses"),
                label(sbn.getPackageName()),
                text.isEmpty() ? t("Sending media\u2026", "Mengirim media\u2026") : text);
        c.level = percent;
        c.showBar = true;
        if (percent >= 100) {
            finish(c, INCOMING.matcher(all).find() ? t("Done", "Selesai") : t("Sent", "Terkirim"),
                    DONE_MS);
        }
        return c;
    }

    private static boolean isVoiceNote(NotificationEntry entry, String all) {
        Notification n = entry.notification.getNotification();
        String channel = channel(entry);
        if (!channel.contains("voice_note") && !channel.contains("voice_message")
                && !VOICE.matcher(all).find()) {
            return false;
        }
        boolean session = n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION);
        if (session && MUSIC.matcher(all).find()) return false;
        if (session || Notification.CATEGORY_TRANSPORT.equals(n.category)) return true;
        if (n.actions != null) {
            for (Notification.Action action : n.actions) {
                if (action.title != null && PLAYBACK.matcher(action.title).find()) return true;
            }
        }
        return false;
    }

    private LumaCapsule voiceNote(NotificationEntry entry, String setting, String sender) {
        Notification n = entry.notification.getNotification();
        LumaCapsule c = base(entry.notification, setting, Color.WHITE, 15 * MINUTE);
        c.text("", sender.isEmpty() ? label(entry.notification.getPackageName()) : sender,
                t("Voice message", "Pesan suara"));
        c.rightKind = LumaCapsule.RIGHT_WAVE;
        c.playing = true;
        Icon portrait = n.getLargeIcon();
        if (portrait != null) {
            try {
                Drawable d = portrait.loadDrawable(mContext);
                if (d != null) c.picture = d;
            } catch (RuntimeException ignored) {
                // The sender's app may be gone; the app icon is already set.
            }
        }
        return c;
    }

    private LumaCapsule install(StatusBarNotification sbn, String title, String text) {
        Notification n = sbn.getNotification();
        String all = title + ' ' + text;
        boolean installed = INSTALLED.matcher(all).find() && !NOT_INSTALLED.matcher(all).find();
        boolean bar = n.extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0
                || n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE);
        if (!installed && !bar && !(sbn.isOngoing() && PLAY_BUSY.matcher(all).find())) return null;
        if (installed && System.currentTimeMillis() - sbn.getPostTime() > REPLAY_MS) return null;
        LumaCapsule c = base(sbn, LumaIslandSettings.PLAY_STORE, 0xff01875f, 30 * MINUTE);
        int percent = percent(n, all);
        String state = percent >= 100 ? t("Working", "Memproses")
                : percent >= 0 ? percent + "%"
                : INSTALLING.matcher(all).find() ? t("Installing", "Menginstal")
                : PENDING.matcher(all).find() ? t("Waiting", "Menunggu")
                : t("Downloading", "Mengunduh");
        c.text(state, title.isEmpty() ? "Play Store" : title, text);
        c.level = percent;
        c.showBar = true;
        if (installed) finish(c, installedText(), DONE_MS);
        return c;
    }

    String installedText() {
        return t("Installed", "Terpasang");
    }

    private LumaCapsule download(StatusBarNotification sbn, String title, String text,
            boolean shown) {
        Notification n = sbn.getNotification();
        if (n.extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) <= 0) {
            // Media and page notifications of the browser belong to the other categories.
            return sbn.isOngoing()
                    && n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)
                    ? downloadCapsule(sbn, title, text, -1) : null;
        }
        int percent = percent(n, "");
        return percent >= 100 && !shown ? null : downloadCapsule(sbn, title, text, percent);
    }

    private LumaCapsule downloadCapsule(StatusBarNotification sbn, String title, String text,
            int percent) {
        LumaCapsule c = base(sbn, LumaIslandSettings.DOWNLOAD, 0xff5856d6, 30 * MINUTE);
        c.text(percent >= 0 ? percent + "%" : t("Working", "Memproses"),
                title.isEmpty() ? t("Downloading", "Mengunduh") : title, text);
        c.level = percent;
        c.showBar = true;
        if (percent >= 100) finish(c, t("Done", "Selesai"), DONE_MS);
        return c;
    }

    /** Calls, timers and the progress of every app without a category of its own. */
    private LumaCapsule generic(StatusBarNotification sbn, String title, String text) {
        Notification n = sbn.getNotification();
        if (!sbn.isOngoing() || n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) {
            return null;
        }
        boolean call = isCall(n, "");
        boolean clock = n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && n.when > 0;
        boolean bar = n.extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0
                || n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE);
        if (!call && !clock && !bar) return null;
        String app = sbn.getPackageName();
        LumaCapsule c = base(sbn, LumaIslandSettings.ONGOING, call ? 0xff30d158
                : accent(n, app, clock ? 0xffff9f0a : 0xff0a84ff), 0);
        c.validUntil = 0;
        c.call = call;
        c.title = title.isEmpty() ? label(app) : title;
        c.detail = text;
        if (clock) {
            c.rightKind = LumaCapsule.RIGHT_CLOCK;
            // Rounded, because "when" is a wall clock and would differ on every update.
            long base = n.when - System.currentTimeMillis() + SystemClock.elapsedRealtime();
            c.clockBase = (base + 250) / 500 * 500;
            c.clockDown = n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN);
        } else if (call) {
            c.right = c.title;
            c.elastic = true;
        } else {
            int percent = percent(n, "");
            c.right = percent >= 0 ? percent + "%" : t("Working", "Memproses");
            c.level = percent;
            c.showBar = true;
        }
        return c;
    }

    private static boolean isCall(Notification n, String all) {
        return Notification.CATEGORY_CALL.equals(n.category)
                || !all.isEmpty() && (n.flags & Notification.FLAG_ONGOING_EVENT) != 0
                && CALL.matcher(all).find();
    }

    // ---- food and rides ----

    static boolean isDelivery(LumaCapsule c) {
        return c.step >= 0;
    }

    private LumaCapsule delivery(NotificationEntry entry, String title, String text,
            boolean shown) {
        StatusBarNotification sbn = entry.notification;
        String app = sbn.getPackageName();
        String channel = channel(entry);
        if (channel.contains("promotional_notifications") || channel.contains("offers from grab")) {
            return null;
        }
        boolean gojek = GOJEK.equals(app);
        boolean shopee = SHOPEE.equals(app);
        boolean live = gojek ? channel.contains("live activity notification")
                || channel.contains("group_order_live_activity")
                || channel.contains("ride_notification_channel")
                : shopee ? channel.contains("shopee_live_activity_id")
                || channel.contains("shopeefood") && !channel.contains("cancel")
                : channel.contains("live_activity_channel_01")
                || channel.contains("pax_fg_notification_group_01");
        String all = title + ". " + text;
        String ended = ending(all);
        if (!live && ended == null && isPromotion(all)) return null;
        boolean replayed = System.currentTimeMillis() - sbn.getPostTime() > REPLAY_MS;
        if (replayed && (ended != null || !live && !sbn.isOngoing())) return null;
        Pattern words = gojek ? GOJEK_WORDS : shopee ? SHOPEE_WORDS : GRAB_WORDS;
        if (!live && !shown && ended == null && !words.matcher(all).find()) return null;

        LumaCapsule c = new LumaCapsule(sbn.getKey(), LumaCapsule.LIVE, gojek
                ? LumaIslandSettings.GOJEK : shopee ? LumaIslandSettings.SHOPEE
                : LumaIslandSettings.GRAB);
        c.icon(gojek ? R.drawable.ic_luma_moped : shopee ? R.drawable.ic_luma_food
                : R.drawable.ic_luma_car, true,
                gojek ? 0xff00aa13 : shopee ? 0xffee4d2d : 0xff00b14f);
        c.validUntil = SystemClock.elapsedRealtime() + 90 * MINUTE;
        c.title = title.isEmpty() ? label(app) : title;
        c.detail = text;
        // The texts say which stage it is, never how far along: no percentage is shown.
        String stage;
        if (DELIVERING.matcher(all).find()) {
            c.step = 3;
            stage = t("On the way", "Diantar");
        } else if (PICKING_UP.matcher(all).find()) {
            c.step = 2;
            stage = t("Pickup", "Diambil");
        } else if (PREPARING.matcher(all).find()) {
            c.step = 1;
            stage = t("Preparing", "Disiapkan");
        } else {
            c.step = 0;
            stage = gojek ? t("Finding driver", "Cari Driver") : t("Processing", "Diproses");
        }
        Matcher eta = ETA.matcher(all);
        c.right = eta.find() ? eta.group(1) + t(" min", " mnt") : stage;
        c.elastic = true;
        if (ended != null) {
            boolean cancelled = CANCELLED.matcher(all).find();
            c.step = cancelled ? -1 : 4;
            finish(c, ended, cancelled ? 3000 : 5000);
        }
        Notification.Action[] actions = sbn.getNotification().actions;
        if (actions != null && ended == null) {
            Pattern[] wanted = {PHONE_ACTION, CHAT_ACTION};
            String[] names = {t("Call", "Telepon"), t("Chat", "Chat")};
            for (int i = 0; i < wanted.length; i++) {
                for (Notification.Action a : actions) {
                    if (a.actionIntent != null && a.title != null && a.getRemoteInputs() == null
                            && wanted[i].matcher(a.title).find()) {
                        c.actions.add(new LumaCapsule.Action(names[i], a.actionIntent));
                        break;
                    }
                }
            }
        }
        return c;
    }

    /** Final state of an order, or null while it is still running. */
    private String ending(String all) {
        String result = null;
        for (String clause : CLAUSES.split(all)) {
            if (NOT_YET.matcher(clause).find()) continue;
            if (CANCELLED.matcher(clause).find()) return t("Cancelled", "Dibatalkan");
            if (COMPLETED.matcher(clause).find() && !PARTLY.matcher(clause).find()) {
                result = t("Completed", "Selesai");
            } else if (result == null && ARRIVED.matcher(clause).find()
                    && !ON_THE_WAY_POINT.matcher(clause).find()) {
                result = t("Arrived", "Sampai");
            }
        }
        return result;
    }

    private boolean isPromotion(String all) {
        String lower = all.toLowerCase(Locale.ROOT);
        for (String word : mSettings.promoKeywords) {
            if (!word.isEmpty() && lower.contains(word)) return true;
        }
        return false;
    }

    // ---- messages ----

    /** One-time code capsule, or null. Only for messages that arrive while the phone is in use. */
    LumaCapsule code(NotificationEntry entry) {
        if (!mSettings.isOn(LumaIslandSettings.OTP) || !isUsable(entry)
                || entry.shouldSuppressPeek() || !mayShowContent(entry)) {
            return null;
        }
        StatusBarNotification sbn = entry.notification;
        String app = sbn.getPackageName();
        boolean telegram = TELEGRAM_APPS.contains(app);
        if (!telegram && !isWhatsapp(app) && !OTP_APPS.contains(app)
                || System.currentTimeMillis() - sbn.getPostTime() > REPLAY_MS) {
            return null;
        }
        Notification n = sbn.getNotification();
        String code = find(text(n));
        if (code == null) code = find(string(n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)));
        if (code == null) code = find(lastMessage(n.extras));
        if (code == null) return null;
        int id = (sbn.getKey() + code).hashCode();
        if (id == mLastCode) return null;
        mLastCode = id;
        LumaCapsule c = new LumaCapsule("message:" + sbn.getKey(), LumaCapsule.MESSAGE,
                LumaIslandSettings.OTP);
        c.accent = telegram ? TELEGRAM_BLUE : isWhatsapp(app) ? WHATSAPP_GREEN : MESSAGE_GREEN;
        c.picture = icon(app);
        c.text(code, label(app), t("Verification code: ", "Kode OTP: ") + code);
        c.secret = true;
        c.intent = n.contentIntent;
        c.sourcePackage = app;
        c.remainingMs = mSettings.durationMs;
        // The heads-up of the same message covers the island first.
        c.validUntil = SystemClock.elapsedRealtime() + mSettings.durationMs + 15000;
        return c;
    }

    private static String find(String text) {
        Matcher m = OTP_AFTER_WORD.matcher(text);
        if (m.find()) return m.group(1);
        m = OTP_BEFORE_WORD.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static String lastMessage(Bundle extras) {
        Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages == null || messages.length == 0
                || !(messages[messages.length - 1] instanceof Bundle)) {
            return "";
        }
        return string(((Bundle) messages[messages.length - 1]).getCharSequence("text"));
    }

    /** Preview of an ordinary notification that is allowed to make itself noticed, or null. */
    LumaCapsule alert(NotificationEntry entry) {
        if (!mSettings.isOn(LumaIslandSettings.ALERTS) || !isUsable(entry)
                || entry.shouldSuppressPeek()
                || entry.importance < NotificationManager.IMPORTANCE_DEFAULT) {
            return null;
        }
        StatusBarNotification sbn = entry.notification;
        if (sbn.isOngoing() || !sbn.isClearable()
                || System.currentTimeMillis() - sbn.getPostTime() > REPLAY_MS) {
            return null;
        }
        Notification n = sbn.getNotification();
        String title = title(n);
        String text = text(n);
        if (title.isEmpty() && text.isEmpty() || isPromotion(title + ' ' + text)) return null;
        String app = sbn.getPackageName();
        if (!mayShowContent(entry)) {
            title = label(app);
            text = t("New notification", "Notifikasi baru");
        } else if (title.isEmpty()) {
            title = label(app);
        }
        LumaCapsule c = new LumaCapsule("message:" + sbn.getKey(), LumaCapsule.MESSAGE,
                LumaIslandSettings.ALERTS);
        c.accent = accent(n, app, 0xff5999ff);
        c.picture = icon(app);
        title = shorten(title);
        c.text(title, title, shorten(text));
        c.elastic = true;
        c.intent = n.contentIntent;
        c.sourcePackage = app;
        c.remainingMs = mSettings.durationMs;
        c.validUntil = SystemClock.elapsedRealtime() + mSettings.durationMs + 5000;
        return c;
    }

    // ---- helpers ----

    private static boolean isWhatsapp(String app) {
        return "com.whatsapp".equals(app) || "com.whatsapp.w4b".equals(app);
    }

    private static String string(CharSequence text) {
        return text == null ? "" : text.toString().trim();
    }

    private static String shorten(String text) {
        return text.length() <= MAX_TEXT ? text : text.substring(0, MAX_TEXT);
    }

    private static String title(Notification n) {
        return string(n.extras.getCharSequence(Notification.EXTRA_TITLE));
    }

    private static String text(Notification n) {
        return string(n.extras.getCharSequence(Notification.EXTRA_TEXT));
    }

    /** Id and name, because the reference app only knows some channels by their visible name. */
    private static String channel(NotificationEntry entry) {
        String id = entry.notification.getNotification().getChannelId();
        String name = entry.channel == null ? "" : string(entry.channel.getName());
        return ((id == null ? "" : id) + ' ' + name).toLowerCase(Locale.ROOT);
    }

    /** Real progress of the notification, or of its text if one is given; otherwise -1. */
    private static int percent(Notification n, String text) {
        int max = n.extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0);
        if (max > 0 && !n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)) {
            long value = Math.max(0, n.extras.getInt(Notification.EXTRA_PROGRESS, 0));
            return (int) Math.min(100, value * 100 / max);
        }
        Matcher m = PERCENT.matcher(text);
        if (m.find()) {
            int value = Integer.parseInt(m.group(1));
            if (value <= 100) return value;
        }
        return -1;
    }

    private String label(String app) {
        if (DOWNLOAD_APPS.get(0).equals(app)) return t("Downloads", "Unduhan");
        try {
            PackageManager pm = mContext.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(app, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return app;
        }
    }

    private Drawable icon(String app) {
        try {
            return mContext.getPackageManager().getApplicationIcon(app);
        } catch (PackageManager.NameNotFoundException e) {
            return mContext.getDrawable(R.drawable.ic_luma_island_notification);
        }
    }

    private int accent(Notification n, String app, int fallback) {
        if (n.color != Notification.COLOR_DEFAULT) return n.color | 0xff000000;
        Integer known = mIconColours.get(app);
        if (known == null) {
            known = strongest(icon(app));
            mIconColours.put(app, known);
        }
        return known != 0 ? known : fallback;
    }

    private static int strongest(Drawable icon) {
        if (icon == null) return 0;
        Bitmap small = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
        Drawable.ConstantState state = icon.getConstantState();
        Drawable copy = state != null ? state.newDrawable() : icon;
        copy.setBounds(0, 0, 24, 24);
        copy.draw(new Canvas(small));
        return strongest(small);
    }

    /** Most saturated colour of a picture, or 0 if it is grey or cannot be read. */
    static int strongest(Bitmap image) {
        if (image == null || image.isRecycled()) return 0;
        Bitmap readable = image;
        if (image.getConfig() == Bitmap.Config.HARDWARE) {
            readable = image.copy(Bitmap.Config.ARGB_8888, false);
            if (readable == null) return 0;
        }
        int best = 0;
        int score = 35;
        for (int x = 1; x < 10; x += 2) {
            for (int y = 1; y < 10; y += 2) {
                int c = readable.getPixel(x * readable.getWidth() / 10,
                        y * readable.getHeight() / 10);
                int high = Math.max(Color.red(c), Math.max(Color.green(c), Color.blue(c)));
                int low = Math.min(Color.red(c), Math.min(Color.green(c), Color.blue(c)));
                if (Color.alpha(c) > 180 && high - low > score) {
                    best = c;
                    score = high - low;
                }
            }
        }
        return best;
    }
}
