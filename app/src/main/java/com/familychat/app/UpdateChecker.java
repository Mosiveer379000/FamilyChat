package com.familychat.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * অ্যাপ লঞ্চার থেকে নিজে খোলার ৫ সেকেন্ড পর GitHub-এ নতুন রিলিজ থাকলে UpdateActivity খোলে।
 * (অন্য অ্যাপ/Family Book থেকে খুললে বা ব্যাকগ্রাউন্ড থেকে ফিরলে চলে না।)
 */
public final class UpdateChecker {

    /** GitHub রিপো: "ইউজারনেম/রিপো-নাম" (যেমন "mycompany/FamilyChat"). এটা না বদলালে চেক হবে না। */
    public static final String GITHUB_REPO = "Mosiveer379000/FamilyChat";

    /** পরে Family Book-এর Play Store লিংক এখানে বসাবে। খালি থাকলে বাটন শুধু ডেমো দেখায়। */
    public static final String STORE_URL = "";

    private static final long SHOW_DELAY_MS = 5000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static boolean checking = false;

    private UpdateChecker() {
    }

    /** লঞ্চার থেকে নতুন করে খোলা হলে একবার ডাকো। */
    public static void onAppOpened(final Context app) {
        if (checking || GITHUB_REPO.startsWith("OWNER/")) return;
        checking = true;
        final long openedAt = SystemClock.elapsedRealtime();
        new Thread(() -> {
            boolean newer = false;
            try {
                newer = isNewerOnGithub(app);
            } catch (Exception ignored) {
            }
            final boolean show = newer;
            long wait = Math.max(0, SHOW_DELAY_MS - (SystemClock.elapsedRealtime() - openedAt));
            MAIN.postDelayed(() -> {
                checking = false;
                if (show) showNow();
            }, wait);
        }).start();
    }

    private static void showNow() {
        Activity top = FamilyChatApp.topActivity();
        if (top == null || top.isFinishing()) return;                 // অ্যাপ এখন সামনে নেই
        if (top instanceof UpdateActivity) return;                    // আগেই খোলা
        if (top instanceof CallActivity || top instanceof BtCallActivity) return;   // কলের মাঝে না
        top.startActivity(new Intent(top, UpdateActivity.class));
    }

    private static boolean isNewerOnGithub(Context c) throws Exception {
        URL url = new URL("https://api.github.com/repos/" + GITHUB_REPO + "/releases/latest");
        HttpURLConnection con = (HttpURLConnection) url.openConnection();
        con.setConnectTimeout(8000);
        con.setReadTimeout(8000);
        con.setRequestProperty("Accept", "application/vnd.github+json");
        con.setRequestProperty("User-Agent", "FamilyChat-Android");
        try {
            if (con.getResponseCode() != 200) return false;
            StringBuilder sb = new StringBuilder();
            BufferedReader r = new BufferedReader(new InputStreamReader(con.getInputStream(), "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            String tag = new JSONObject(sb.toString()).optString("tag_name", "");
            if (tag.isEmpty()) return false;
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return compare(tag, pi.versionName) > 0;
        } finally {
            con.disconnect();
        }
    }

    /** "v1.2.3" বনাম "1.2": সংখ্যা ধরে মেলায়। a > b হলে ধনাত্মক। */
    static int compare(String a, String b) {
        int[] x = nums(a), y = nums(b);
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int p = i < x.length ? x[i] : 0;
            int q = i < y.length ? y[i] : 0;
            if (p != q) return p > q ? 1 : -1;
        }
        return 0;
    }

    private static int[] nums(String s) {
        if (s == null) return new int[0];
        String[] parts = s.replaceAll("[^0-9.]", "").split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = parts[i].isEmpty() ? 0 : Integer.parseInt(parts[i]);
            } catch (NumberFormatException e) {
                out[i] = 0;
            }
        }
        return out;
    }
}
