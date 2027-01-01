package com.android.systemui.qs.ios;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.Person;
import android.content.BroadcastReceiver;
import android.content.ContentProvider;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.media.AudioManager;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Handler;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.ContactsContract;
import android.service.notification.StatusBarNotification;
import android.telecom.DefaultDialerManager;
import android.telecom.TelecomManager;
import android.util.ArrayMap;
import android.util.Log;

import com.android.systemui.Dependency;
import com.android.systemui.statusbar.NotificationLockscreenUserManager;
import com.android.systemui.statusbar.notification.collection.NotificationEntry;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.regex.Pattern;

/**
 * What the call card may show and do. Everything comes from the call notification; mute and, as a
 * fallback, hanging up go through the system, but only for calls of the phone app.
 */
final class LumaIslandCalls {
    private static final String TAG = "LumaIslandCalls";
    /** Actions of the phone app, the same in the AOSP and the Google version. */
    private static final String PHONE = "com.android.incallui.ACTION_";
    private static final int PHOTO_DP = 50;

    private static final Pattern HANG_UP = words("hang ?up|end|end call|leave|akhiri|tutup"
            + "|putuskan|akhiri panggilan|tutup telepon|keluar");
    private static final Pattern DECLINE = words("decline|reject|tolak|tolak panggilan");
    private static final Pattern ANSWER = words("answer|accept|jawab|terima|angkat");

    static final class Call {
        String key;
        int userId;
        boolean incoming;
        /** The user hides the content of this notification. */
        boolean hidden;
        /** The card offers every action of the notification and may replace its heads-up. */
        boolean complete;
        PendingIntent hangUp;
        PendingIntent decline;
        PendingIntent answer;
        PendingIntent speakerOn;
        PendingIntent speakerOff;
        boolean canMute;
        /** Telecom can end this call if the notification cannot. */
        boolean canEnd;
        Intent info;
        Uri contact;
        Bitmap photo;

        boolean hasSpeaker() {
            return speakerOn != null || speakerOff != null;
        }

        boolean hasEnd() {
            return hangUp != null || canEnd;
        }

        /** Equal signatures need no new views; the state of the buttons is not part of it. */
        String signature() {
            return "call" + incoming + hidden + hasSpeaker() + canMute + hasEnd()
                    + (decline != null) + (answer != null) + (info != null)
                    + (photo == null ? 0 : System.identityHashCode(photo));
        }
    }

    private final Context mContext;
    private final Handler mHandler;
    private final Runnable mOnPhoto;
    private final AudioManager mAudio;
    private final TelecomManager mTelecom;
    private final UserManager mUserManager;
    private final NotificationLockscreenUserManager mUsers =
            Dependency.get(NotificationLockscreenUserManager.class);
    private final ArrayMap<String, Call> mCalls = new ArrayMap<>();
    /** Null while a photo loads or if the contact has none. */
    private final ArrayMap<Uri, Bitmap> mPhotos = new ArrayMap<>();

    private static Pattern words(String expression) {
        return Pattern.compile("\\s*(?:" + expression + ")\\s*",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    LumaIslandCalls(Context context, Handler handler, Runnable onPhoto, Runnable onAudio) {
        mContext = context;
        mHandler = handler;
        mOnPhoto = onPhoto;
        mAudio = context.getSystemService(AudioManager.class);
        mTelecom = context.getSystemService(TelecomManager.class);
        mUserManager = context.getSystemService(UserManager.class);
        IntentFilter filter = new IntentFilter(AudioManager.ACTION_MICROPHONE_MUTE_CHANGED);
        filter.addAction(AudioManager.ACTION_SPEAKERPHONE_STATE_CHANGED);
        context.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                onAudio.run();
            }
        }, filter, null, handler);
    }

    Call get(String key) {
        return key == null ? null : mCalls.get(key);
    }

    void remove(String key) {
        mCalls.remove(key);
        if (mCalls.isEmpty()) mPhotos.clear();
    }

    void clear() {
        mCalls.clear();
        mPhotos.clear();
    }

    /** Reads the notification behind a capsule and keeps it if it belongs to a call. */
    Call update(NotificationEntry entry, LumaCapsule c) {
        Call old = mCalls.get(entry.key);
        Call call = LumaIslandSettings.ONGOING.equals(c.setting) ? read(entry, c, old) : null;
        if (call == null) remove(entry.key);
        else mCalls.put(entry.key, call);
        return call;
    }

    private Call read(NotificationEntry entry, LumaCapsule c, Call old) {
        // The phone app sets no category for running calls, only the clock.
        if (!c.call && c.rightKind != LumaCapsule.RIGHT_CLOCK) return null;
        // A locked app shows nothing and offers nothing.
        if (entry.rowExists() && entry.getRow().isAppLocked()) return null;
        StatusBarNotification sbn = entry.notification;
        Notification n = sbn.getNotification();
        boolean phone = DefaultDialerManager.isDefaultOrSystemDialer(mContext,
                sbn.getPackageName());
        if (!c.call && !phone) return null;

        Call call = new Call();
        call.key = entry.key;
        call.userId = sbn.getUserId() == UserHandle.USER_ALL
                ? ActivityManager.getCurrentUser() : sbn.getUserId();
        call.hidden = mUsers.needsRedaction(entry);
        int known = readActions(n, call, phone);
        if (!c.call && call.hangUp == null) return null;
        call.incoming = call.decline != null && call.answer != null && call.hangUp == null;
        call.complete = call.incoming && known == n.actions.length;
        if (phone && !call.incoming) readTelecom(call);
        if (!call.hidden) readPerson(n, call, phone, old);
        return call;
    }

    private static int readActions(Notification n, Call call, boolean phone) {
        if (n.actions == null) return 0;
        int known = 0;
        for (Notification.Action a : n.actions) {
            if (a.actionIntent == null || a.getRemoteInputs() != null) continue;
            String name = phone ? action(a.actionIntent) : "";
            if (name.startsWith(PHONE)) {
                switch (name.substring(PHONE.length())) {
                    case "HANG_UP_ONGOING_CALL":
                        call.hangUp = a.actionIntent;
                        break;
                    case "DECLINE_INCOMING_CALL":
                        call.decline = a.actionIntent;
                        break;
                    case "ANSWER_VOICE_INCOMING_CALL":
                    case "ANSWER_VIDEO_INCOMING_CALL":
                        call.answer = a.actionIntent;
                        break;
                    case "TURN_ON_SPEAKER":
                        call.speakerOn = a.actionIntent;
                        break;
                    case "TURN_OFF_SPEAKER":
                        call.speakerOff = a.actionIntent;
                        break;
                    default:
                        continue;
                }
            } else if (a.title == null) {
                continue;
            } else if (HANG_UP.matcher(a.title).matches()) {
                call.hangUp = a.actionIntent;
            } else if (DECLINE.matcher(a.title).matches()) {
                call.decline = a.actionIntent;
            } else if (ANSWER.matcher(a.title).matches()) {
                call.answer = a.actionIntent;
            } else {
                continue;
            }
            known++;
        }
        return known;
    }

    private static String action(PendingIntent pending) {
        try {
            Intent intent = pending.getIntent();
            String action = intent == null ? null : intent.getAction();
            return action == null ? "" : action;
        } catch (RuntimeException e) {
            return "";
        }
    }

    private void readTelecom(Call call) {
        try {
            if (mTelecom == null || !mTelecom.isInManagedCall() || mTelecom.isInEmergencyCall()) {
                return;
            }
            call.canEnd = true;
            int current = ActivityManager.getCurrentUser();
            // The audio service only mutes for the user it is called from.
            call.canMute = current == UserHandle.myUserId() && !mUserManager.hasUserRestriction(
                    UserManager.DISALLOW_UNMUTE_MICROPHONE, UserHandle.of(current));
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot read the call state", e);
        }
    }

    private void readPerson(Notification n, Call call, boolean phone, Call old) {
        if (!phone) {
            call.photo = largeIcon(n);
            if (call.photo != null && old != null && old.photo != null
                    && old.photo.sameAs(call.photo)) {
                call.photo = old.photo;
            }
            return;
        }
        Uri uri = person(n);
        if (uri == null) return;
        if ("tel".equals(uri.getScheme())) {
            call.info = new Intent(ContactsContract.Intents.SHOW_OR_CREATE_CONTACT, uri);
        } else if ("content".equals(uri.getScheme())
                && ContactsContract.AUTHORITY.equals(uri.getAuthority())) {
            call.info = new Intent(Intent.ACTION_VIEW, uri);
            call.contact = ContentProvider.maybeAddUserId(uri, call.userId);
            loadPhoto(call);
        } else {
            return;
        }
        call.info.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (mContext.getPackageManager().resolveActivityAsUser(call.info, 0, call.userId)
                == null) {
            call.info = null;
        }
    }

    private static Uri person(Notification n) {
        List<Person> people = n.extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST);
        if (people == null) return null;
        for (Person person : people) {
            if (person != null && person.getUri() != null) return Uri.parse(person.getUri());
        }
        return null;
    }

    private Bitmap largeIcon(Notification n) {
        Icon icon = n.getLargeIcon();
        if (icon == null || icon.getType() == Icon.TYPE_URI) return null;
        try {
            Drawable d = icon.loadDrawable(mContext);
            return d instanceof BitmapDrawable ? ((BitmapDrawable) d).getBitmap() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void loadPhoto(Call call) {
        Uri uri = call.contact;
        if (mPhotos.containsKey(uri)) {
            call.photo = mPhotos.get(uri);
            return;
        }
        mPhotos.put(uri, null);
        int size = Math.round(PHOTO_DP * mContext.getResources().getDisplayMetrics().density);
        Dependency.get(Dependency.BG_HANDLER).post(() -> {
            Bitmap photo = readPhoto(uri, size);
            if (photo == null) return;
            mHandler.post(() -> {
                if (!mPhotos.containsKey(uri)) return;
                mPhotos.put(uri, photo);
                for (int i = 0; i < mCalls.size(); i++) {
                    Call c = mCalls.valueAt(i);
                    if (uri.equals(c.contact)) c.photo = photo;
                }
                mOnPhoto.run();
            });
        });
    }

    private Bitmap readPhoto(Uri uri, int size) {
        try (InputStream in = ContactsContract.Contacts.openContactPhotoInputStream(
                mContext.getContentResolver(), uri, true)) {
            Bitmap full = in == null ? null : BitmapFactory.decodeStream(in);
            return full == null ? null : ThumbnailUtils.extractThumbnail(full, size, size);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    // ---- state and actions ----

    boolean isSpeakerOn() {
        return mAudio.isSpeakerphoneOn();
    }

    boolean isMuted() {
        return mAudio.isMicrophoneMute();
    }

    /** Through the phone app, because Telecom does not notice a change made by others. */
    void toggleSpeaker(Call call) {
        LumaIslandViews.send(isSpeakerOn() ? call.speakerOff : call.speakerOn);
    }

    void toggleMute(Call call) {
        if (call.canMute) mAudio.setMicrophoneMute(!isMuted());
    }

    void end(Call call) {
        if (LumaIslandViews.send(call.hangUp) || !call.canEnd) return;
        try {
            mTelecom.endCall();
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot end the call", e);
        }
    }

    void openInfo(Call call) {
        try {
            mContext.startActivityAsUser(call.info, UserHandle.of(call.userId));
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot open the contact", e);
        }
    }
}
