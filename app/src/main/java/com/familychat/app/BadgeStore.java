package com.familychat.app;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * বর্তমানে লগইন থাকা অ্যাকাউন্টের না-পড়া মেসেজ সংখ্যা ফোনে রাখে।
 * লগআউট/অ্যাকাউন্ট সরালে uid = "" ও সংখ্যা 0 বসে, তখন Family Book কিছুই দেখায় না।
 */
final class BadgeStore {

    private static final String FILE = "badge";

    private BadgeStore() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static synchronized void set(Context c, String uid, int n) {
        if (c == null) return;
        sp(c).edit().putString("uid", uid == null ? "" : uid).putInt("n", Math.max(0, n)).apply();
    }

    /** নতুন মেসেজ এলে সংখ্যা বাড়ায় (অন্য অ্যাকাউন্টের সংখ্যা থাকলে ০ থেকে শুরু) */
    static synchronized void add(Context c, String uid, int d) {
        if (c == null || uid == null || uid.isEmpty()) return;
        SharedPreferences p = sp(c);
        int n = uid.equals(p.getString("uid", "")) ? p.getInt("n", 0) : 0;
        p.edit().putString("uid", uid).putInt("n", Math.max(0, n + d)).apply();
    }

    /** এই ফোনের Family Chat-এ যে অ্যাকাউন্ট এখন লগইন (লগআউট হলে "") */
    static synchronized String uid(Context c) {
        return sp(c).getString("uid", "");
    }

    static void clear(Context c) {
        set(c, "", 0);
    }

    static synchronized int get(Context c) {
        SharedPreferences p = sp(c);
        if (p.getString("uid", "").isEmpty()) return 0;   // লগআউট
        return p.getInt("n", 0);
    }
}
