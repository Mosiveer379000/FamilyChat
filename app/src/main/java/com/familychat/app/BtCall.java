package com.familychat.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.graphics.YuvImage;
import android.hardware.Camera;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * ব্লুটুথে অডিও/ভিডিও কল (নেট ছাড়া)। BlueConnection-এর এনক্রিপ্টেড লিংকের উপর চলে।
 *
 *  সংকেত (T_CALL, JSON): invite{video} -> accept | reject | busy -> end
 *  অডিও (T_AUDIO): কাঁচা PCM 16 kHz মনো 16-bit, ৪০ ms করে (১২৮০ বাইট) = ~২৫৬ kbps
 *  ভিডিও (T_VIDEO): [১ বাইট: ঘূর্ণন/সামনের ক্যামেরা][JPEG], ~৩২০x২৪০, প্রতি সেকেন্ডে ~৬টি ফ্রেম
 *
 * ব্লুটুথের ব্যান্ডউইথ কম, তাই ভিডিও ছোট ও কম ফ্রেমের; ভিডিওর ফ্রেম জমে গেলে ফেলে দেওয়া হয়,
 * যাতে আওয়াজ (prio 0) কখনো আটকে না যায়।
 */
final class BtCall {

    static final int IDLE = 0, OUTGOING = 1, INCOMING = 2, ACTIVE = 3;

    private static final int RATE = 16000;
    private static final int FRAME_BYTES = 1280;   // ৪০ ms
    private static final long RING_TIMEOUT_MS = 40_000;
    private static final int NOTI_ID = 4108;
    private static final String CHANNEL = "bt_call";

    interface Ui {
        void onState(int state);

        void onRemoteFrame(Bitmap b);

        void onLocalFrame(Bitmap b);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Ui> UIS = new CopyOnWriteArrayList<>();

    private static Context app;
    private static volatile int state = IDLE;
    private static String peerUid = "", peerName = "";
    private static boolean video = false, muted = false, speaker = false;
    private static long startedAt = 0;

    private static AudioRecord rec;
    private static AudioTrack track;
    private static Thread recThread, playThread;
    private static volatile boolean media = false;
    private static final LinkedBlockingQueue<byte[]> PLAY = new LinkedBlockingQueue<>();
    private static Camera cam;
    private static long lastVideoSent = 0;
    private static int savedMode = AudioManager.MODE_NORMAL;
    private static Ringtone ring;
    private static final Runnable RING_TIMEOUT = () -> {
        if (state == OUTGOING || state == INCOMING) end(true);
    };

    private BtCall() {
    }

    // ---------- অবস্থা (UI পড়ে) ----------
    static int state() {
        return state;
    }

    static String peerUid() {
        return peerUid;
    }

    static String peerName() {
        return peerName;
    }

    static boolean isVideo() {
        return video;
    }

    static boolean isMuted() {
        return muted;
    }

    static boolean isSpeaker() {
        return speaker;
    }

    static long startedAt() {
        return startedAt;
    }

    static void addUi(Ui u) {
        UIS.add(u);
    }

    static void removeUi(Ui u) {
        UIS.remove(u);
    }

    private static void fireState() {
        MAIN.post(() -> {
            for (Ui u : UIS) u.onState(state);
        });
    }

    // ---------- কল করা / ধরা / কাটা ----------
    /** বের হওয়া কল। লিংক না থাকলে false */
    static boolean dial(Context c, String uid, String name, boolean withVideo) {
        app = c.getApplicationContext();
        if (state != IDLE || !BlueConnection.isLinked(uid)) return false;
        peerUid = uid;
        peerName = name == null ? "" : name;
        video = withVideo;
        muted = false;
        speaker = withVideo;
        state = OUTGOING;
        signal(new JSONObject(), "invite");
        MAIN.postDelayed(RING_TIMEOUT, RING_TIMEOUT_MS);
        fireState();
        return true;
    }

    static void accept() {
        if (state != INCOMING) return;
        stopRing();
        cancelNoti();
        MAIN.removeCallbacks(RING_TIMEOUT);
        signal(new JSONObject(), "accept");
        beginActive();
    }

    /** কেটে দাও (বাতিল / প্রত্যাখ্যান / শেষ); notify = অন্যজনকে জানাবে কি না */
    static void end(boolean notify) {
        if (state == IDLE) return;
        if (notify) signal(new JSONObject(), state == INCOMING ? "reject" : "end");
        teardown();
    }

    static void setMuted(boolean m) {
        muted = m;
    }

    static void setSpeaker(boolean on) {
        speaker = on;
        try {
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) am.setSpeakerphoneOn(on);
        } catch (Throwable ignored) {
        }
    }

    private static void teardown() {
        MAIN.removeCallbacks(RING_TIMEOUT);
        stopRing();
        cancelNoti();
        stopMedia();
        state = IDLE;
        startedAt = 0;
        fireState();
    }

    private static void signal(JSONObject o, String op) {
        try {
            o.put("op", op).put("video", video);
            BtLink l = BlueConnection.linkOf(peerUid);
            if (l != null) l.send(BtLink.T_CALL, o.toString().getBytes("UTF-8"), 0);
        } catch (Throwable ignored) {
        }
    }

    // ---------- BlueConnection থেকে আসা ফ্রেম ----------
    static void onSignal(String uid, byte[] data) {
        try {
            JSONObject o = new JSONObject(new String(data, "UTF-8"));
            String op = o.optString("op");
            if ("invite".equals(op)) {
                if (state != IDLE) {                   // ব্যস্ত
                    BtLink l = BlueConnection.linkOf(uid);
                    if (l != null) {
                        JSONObject b = new JSONObject().put("op", "busy");
                        l.send(BtLink.T_CALL, b.toString().getBytes("UTF-8"), 0);
                    }
                    return;
                }
                peerUid = uid;
                peerName = nameOf(uid);
                video = o.optBoolean("video", false);
                muted = false;
                speaker = video;
                state = INCOMING;
                startRing();
                showIncoming();
                MAIN.postDelayed(RING_TIMEOUT, RING_TIMEOUT_MS);
                fireState();
                return;
            }
            if (!uid.equals(peerUid)) return;
            if ("accept".equals(op) && state == OUTGOING) {
                MAIN.removeCallbacks(RING_TIMEOUT);
                beginActive();
            } else if ("reject".equals(op) || "end".equals(op) || "busy".equals(op)) {
                if (state != IDLE) teardown();
            }
        } catch (Throwable ignored) {
        }
    }

    static void onLinkClosed(String uid) {
        if (state != IDLE && uid.equals(peerUid)) teardown();
    }

    static void onAudio(String uid, byte[] data) {
        if (state != ACTIVE || !uid.equals(peerUid)) return;
        while (PLAY.size() > 8) PLAY.poll();   // দেরি জমতে দিই না: পুরোনো টুকরো ফেলি
        PLAY.offer(data);
    }

    static void onVideo(String uid, byte[] data) {
        if (state != ACTIVE || !uid.equals(peerUid) || data.length < 10) return;
        try {
            Bitmap b = BitmapFactory.decodeByteArray(data, 1, data.length - 1);
            if (b == null) return;
            int flags = data[0] & 0xff;
            Matrix mx = new Matrix();
            mx.postRotate((flags & 3) * 90);
            if ((flags & 4) != 0) mx.postScale(-1, 1);   // সামনের ক্যামেরা: আয়না
            final Bitmap out = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), mx, true);
            MAIN.post(() -> {
                for (Ui u : UIS) u.onRemoteFrame(out);
            });
        } catch (Throwable ignored) {
        }
    }

    private static String nameOf(String uid) {
        for (BlueConnection.Peer p : BlueConnection.peers()) {
            if (p.uid.equals(uid)) return p.label();
        }
        return "Family Chat user";
    }

    // ---------- মিডিয়া ----------
    private static void beginActive() {
        state = ACTIVE;
        startedAt = System.currentTimeMillis();
        startMedia();
        fireState();
    }

    private static void startMedia() {
        if (media) return;
        media = true;
        PLAY.clear();
        try {
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                savedMode = am.getMode();
                am.setMode(AudioManager.MODE_IN_COMMUNICATION);
                am.setSpeakerphoneOn(speaker);
            }
        } catch (Throwable ignored) {
        }

        // মাইক -> লিংক
        try {
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, FRAME_BYTES * 4));
            rec.startRecording();
            recThread = new Thread(() -> {
                byte[] buf = new byte[FRAME_BYTES];
                while (media) {
                    int n = 0;
                    while (n < FRAME_BYTES && media) {
                        int r = rec.read(buf, n, FRAME_BYTES - n);
                        if (r <= 0) break;
                        n += r;
                    }
                    if (n < FRAME_BYTES) continue;
                    BtLink l = BlueConnection.linkOf(peerUid);
                    if (l != null && !muted) l.send(BtLink.T_AUDIO, buf.clone(), 0);
                }
            }, "bt-call-mic");
            recThread.setDaemon(true);
            recThread.start();
        } catch (Throwable e) {
            // মাইকের অনুমতি নেই: শুনতে পাবে, বলতে পারবে না
        }

        // লিংক -> স্পিকার
        try {
            int min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(Math.max(min, FRAME_BYTES * 8))
                    .setTransferMode(AudioTrack.MODE_STREAM).build();
            track.play();
            playThread = new Thread(() -> {
                while (media) {
                    try {
                        byte[] d = PLAY.poll(100, java.util.concurrent.TimeUnit.MILLISECONDS);
                        if (d != null && track != null) track.write(d, 0, d.length);
                    } catch (InterruptedException e) {
                        break;
                    } catch (Throwable e) {
                        break;
                    }
                }
            }, "bt-call-play");
            playThread.setDaemon(true);
            playThread.start();
        } catch (Throwable ignored) {
        }

        if (video) MAIN.post(BtCall::startCamera);
    }

    @SuppressWarnings("deprecation")
    private static void startCamera() {
        try {
            int id = Camera.CameraInfo.CAMERA_FACING_FRONT;
            Camera.CameraInfo info = new Camera.CameraInfo();
            int use = -1;
            for (int i = 0; i < Camera.getNumberOfCameras(); i++) {
                Camera.getCameraInfo(i, info);
                if (info.facing == id) {
                    use = i;
                    break;
                }
            }
            if (use < 0) use = 0;
            Camera.getCameraInfo(use, info);
            final boolean front = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT;
            final int rot = info.orientation;            // UI পোর্ট্রেটে আটকানো
            cam = Camera.open(use);
            Camera.Parameters p = cam.getParameters();
            Camera.Size best = null;
            for (Camera.Size s : p.getSupportedPreviewSizes()) {
                if (s.width <= 400 && (best == null || s.width * s.height > best.width * best.height)) best = s;
            }
            if (best != null) p.setPreviewSize(best.width, best.height);
            p.setPreviewFormat(ImageFormat.NV21);
            cam.setParameters(p);
            cam.setPreviewTexture(new SurfaceTexture(11));   // স্ক্রিনে না দেখিয়ে শুধু ফ্রেম নেওয়া
            cam.setPreviewCallback((data, c) -> onCameraFrame(data, c, front, rot));
            cam.startPreview();
        } catch (Throwable e) {
            releaseCamera();
        }
    }

    @SuppressWarnings("deprecation")
    private static void onCameraFrame(byte[] data, Camera c, boolean front, int rot) {
        long now = System.currentTimeMillis();
        if (now - lastVideoSent < 160) return;           // ~৬ ফ্রেম/সে.
        BtLink l = BlueConnection.linkOf(peerUid);
        if (l == null || l.queued() > 4) return;          // জমে গেলে ফ্রেম ফেলি, অডিও আগে
        lastVideoSent = now;
        try {
            Camera.Size s = c.getParameters().getPreviewSize();
            YuvImage yuv = new YuvImage(data, ImageFormat.NV21, s.width, s.height, null);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bos.write((rot / 90 % 4) | (front ? 4 : 0));
            yuv.compressToJpeg(new Rect(0, 0, s.width, s.height), 45, bos);
            byte[] payload = bos.toByteArray();
            l.send(BtLink.T_VIDEO, payload, 1);

            // নিজের ছোট ছবি
            Bitmap b = BitmapFactory.decodeByteArray(payload, 1, payload.length - 1);
            if (b != null) {
                Matrix mx = new Matrix();
                mx.postRotate(rot);
                if (front) mx.postScale(-1, 1);
                final Bitmap mine = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), mx, true);
                MAIN.post(() -> {
                    for (Ui u : UIS) u.onLocalFrame(mine);
                });
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private static void releaseCamera() {
        try {
            if (cam != null) {
                cam.setPreviewCallback(null);
                cam.stopPreview();
                cam.release();
            }
        } catch (Throwable ignored) {
        }
        cam = null;
    }

    private static void stopMedia() {
        media = false;
        MAIN.post(BtCall::releaseCamera);
        try {
            if (rec != null) {
                rec.stop();
                rec.release();
            }
        } catch (Throwable ignored) {
        }
        rec = null;
        try {
            if (track != null) {
                track.stop();
                track.release();
            }
        } catch (Throwable ignored) {
        }
        track = null;
        PLAY.clear();
        try {
            AudioManager am = app == null ? null : (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.setSpeakerphoneOn(false);
                am.setMode(savedMode);
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------- রিং ও নোটিফিকেশন ----------
    private static void startRing() {
        try {
            ring = RingtoneManager.getRingtone(app, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE));
            if (ring != null) ring.play();
        } catch (Throwable ignored) {
        }
    }

    private static void stopRing() {
        try {
            if (ring != null) ring.stop();
        } catch (Throwable ignored) {
        }
        ring = null;
    }

    private static void showIncoming() {
        try {
            Intent i = new Intent(app, BtCallActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(app, 1, i, PendingIntent.FLAG_UPDATE_CURRENT);
            NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Bluetooth calls",
                        NotificationManager.IMPORTANCE_HIGH));
            }
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(app, CHANNEL) : new Notification.Builder(app);
            b.setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                    .setContentTitle(peerName)
                    .setContentText(video ? "Bluetooth video call" : "Bluetooth audio call")
                    .setCategory(Notification.CATEGORY_CALL)
                    .setOngoing(true)
                    .setContentIntent(pi)
                    .setFullScreenIntent(pi, true);
            nm.notify(NOTI_ID, b.build());
            app.startActivity(i);   // অ্যাপ সামনে থাকলে সরাসরি খোলে; নইলে নোটিফিকেশন দেখাবে
        } catch (Throwable ignored) {
        }
    }

    private static void cancelNoti() {
        try {
            NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTI_ID);
        } catch (Throwable ignored) {
        }
    }
}
