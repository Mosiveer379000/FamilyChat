package com.familychat.app;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

/**
 * অ্যাপ খোলা থাকলে presence.is_online = true (প্রতি ৩০ সেকেন্ডে সাড়া দেয়),
 * সব স্ক্রিন বন্ধ/ব্যাকগ্রাউন্ডে গেলে false লেখে। নেট কেটে গেলে সাড়া বন্ধ হয়,
 * তখন অন্যরা updated_at পুরোনো দেখে অফলাইন ধরে নেয়।
 */
public class FamilyChatApp extends Application implements Application.ActivityLifecycleCallbacks {

    private static final long HEARTBEAT_MS = 30_000;

    private static Activity top;   // এখন যে স্ক্রিন সামনে (Resumed) আছে

    private int started = 0;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable beat = new Runnable() {
        @Override
        public void run() {
            setOnline(true);
            handler.postDelayed(this, HEARTBEAT_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        Supa.init(this);
        BlueConnection.init(this);   // Blue-Connection চালু থাকলে ব্লুটুথ সার্ভিস আবার খোলে
        registerActivityLifecycleCallbacks(this);
    }

    /** এখন সামনে থাকা স্ক্রিন; অ্যাপ ব্যাকগ্রাউন্ডে থাকলে null। */
    public static Activity topActivity() {
        return top;
    }

    public static void setOnline(boolean on) {
        String uid = Supa.uid();
        if (uid == null) return;
        try {
            JSONObject row = new JSONObject()
                    .put("user_id", uid)
                    .put("is_online", on)
                    .put("updated_at", Supa.isoTime(System.currentTimeMillis()));
            Supa.upsert(DbPaths.PRESENCE, "user_id", row, null);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onActivityStarted(Activity a) {
        if (started++ == 0) {
            handler.removeCallbacks(beat);
            handler.post(beat);
            if (Supa.loggedIn()) Inbox.start(this);
        }
        // কলের সংকেত শোনা (লগইন পরে হলেও যেন চালু হয়; আগে চালু থাকলে কিছু হয় না)
        if (Supa.loggedIn()) CallSignaling.start(this);
        Outbox.flush(this);        // অপেক্ষায় থাকা মেসেজ থাকলে পাঠাও
        BlueConnection.ensure();   // অ্যাকাউন্ট বদলালে/লগআউট হলে ব্লুটুথ সার্ভিস মিলিয়ে নেয়
    }

    @Override
    public void onActivityStopped(Activity a) {
        if (--started == 0) {
            handler.removeCallbacks(beat);
            Inbox.stop();
            CallSignaling.stop();   // কল চলাকালীন হলে কল শেষ হওয়া পর্যন্ত চালু থাকবে
            setOnline(false);
        }
    }

    @Override
    public void onActivityCreated(Activity a, Bundle b) {
        // লঞ্চার আইকন থেকে অ্যাপ নিজে খোলা হলে (অন্য অ্যাপ/Family Book থেকে না) আপডেট আছে কিনা দেখো
        if (b == null && a instanceof LoginActivity) {
            Intent i = a.getIntent();
            if (i != null && Intent.ACTION_MAIN.equals(i.getAction())
                    && i.hasCategory(Intent.CATEGORY_LAUNCHER)) {
                UpdateChecker.onAppOpened(getApplicationContext());
            }
        }
    }

    @Override
    public void onActivityResumed(Activity a) {
        top = a;
    }

    @Override
    public void onActivityPaused(Activity a) {
        if (top == a) top = null;
    }

    @Override
    public void onActivitySaveInstanceState(Activity a, Bundle b) {
    }

    @Override
    public void onActivityDestroyed(Activity a) {
    }
}
