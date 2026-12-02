package com.familychat.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** গোল প্রোফাইল ছবি: ছবি থাকলে ছবি, না থাকলে হালকা ধূসর ডিফল্ট ছবি (মানুষের আকৃতি)। */
public class AvatarLoader {

    private static final int SIZE = 160;
    private static final int DEFAULT_BG = 0xFFCED1D6;      // হালকা ধূসর গোল
    private static final int DEFAULT_PERSON = 0xFFF0F2F5;  // ভেতরের মানুষের আকৃতি
    private static Bitmap defaultAvatar;

    private static final LruCache<String, Bitmap> photos = new LruCache<>(60);
    private static final ExecutorService pool = Executors.newFixedThreadPool(3);
    private static final Handler main = new Handler(Looper.getMainLooper());

    public static void load(final ImageView iv, final String uid) {
        iv.setTag(uid);
        iv.setImageDrawable(null);

        // লগআউট অবস্থায় টোকেন নেই, তাই সার্ভার থেকে নয়: লগইনের সময় ফোনে রাখা ছবি (না থাকলে ধূসর ডিফল্ট ছবি)
        if (!Supa.loggedIn()) {
            Bitmap saved = AccountPhotos.load(iv.getContext(), uid);
            iv.setImageBitmap(saved != null ? saved : defaultAvatar());
            return;
        }
        ProfileCache.get(uid, p -> {
            if (!uid.equals(iv.getTag())) return;
            iv.setImageBitmap(defaultAvatar());
            final String key = p.avatarKey;
            if (key == null || key.trim().isEmpty()) return;
            Bitmap cached = photos.get(key);
            if (cached != null) {
                iv.setImageBitmap(cached);
                return;
            }
            R2.readUrl(key.trim(), (url, err) -> {
                if (url == null) return;
                pool.execute(() -> {
                    Bitmap b = download(url);
                    if (b == null) return;
                    final Bitmap circ = circle(b);
                    photos.put(key, circ);
                    main.post(() -> {
                        if (uid.equals(iv.getTag())) iv.setImageBitmap(circ);
                    });
                });
            });
        });
    }

    /**
     * এই ফোনে সেভ করা অ্যাকাউন্টের ছবি বড় মাপে ফোনে রাখে (লগআউটের পর Continue স্ক্রিনে দেখানোর জন্য)।
     * লগইন থাকা অবস্থায় ডাকুন (R2 লিংক আনতে টোকেন লাগে)।
     */
    public static void cacheForAccount(final Context ctx, final String uid, final String key) {
        if (ctx == null || uid == null || key == null || key.trim().isEmpty()) return;
        final Context app = ctx.getApplicationContext();
        R2.readUrl(key.trim(), (url, err) -> {
            if (url == null) return;
            pool.execute(() -> {
                Bitmap b = download(url);
                if (b == null) return;
                AccountPhotos.save(app, uid, circle(b, 480));
            });
        });
    }

    /** ছবি নেই: হালকা ধূসর গোল, ভেতরে মাথা ও কাঁধের আকৃতি (একবারই বানানো হয়) */
    private static synchronized Bitmap defaultAvatar() {
        if (defaultAvatar != null) return defaultAvatar;
        Bitmap out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(DEFAULT_BG);
        c.drawCircle(SIZE / 2f, SIZE / 2f, SIZE / 2f, p);

        // গোলের বাইরে যেন কিছু না যায়
        android.graphics.Path clip = new android.graphics.Path();
        clip.addCircle(SIZE / 2f, SIZE / 2f, SIZE / 2f, android.graphics.Path.Direction.CW);
        c.clipPath(clip);

        p.setColor(DEFAULT_PERSON);
        c.drawCircle(SIZE / 2f, SIZE * 0.38f, SIZE * 0.19f, p);                       // মাথা
        c.drawOval(new android.graphics.RectF(SIZE * 0.17f, SIZE * 0.62f,
                SIZE * 0.83f, SIZE * 1.20f), p);                                      // কাঁধ
        defaultAvatar = out;
        return out;
    }

    private static Bitmap circle(Bitmap src) {
        return circle(src, SIZE);
    }

    private static Bitmap circle(Bitmap src, int size) {
        int w = src.getWidth(), h = src.getHeight();
        int side = Math.min(w, h);
        Bitmap sq = Bitmap.createBitmap(src, (w - side) / 2, (h - side) / 2, side, side);
        Bitmap scaled = Bitmap.createScaledBitmap(sq, size, size, true);
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        c.drawCircle(size / 2f, size / 2f, size / 2f, p);
        p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        c.drawBitmap(scaled, 0, 0, p);
        return out;
    }

    private static Bitmap download(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            byte[] data = bos.toByteArray();

            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            int s = 1;
            while (o.outWidth / (s * 2) >= 320 && o.outHeight / (s * 2) >= 320) s *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            return BitmapFactory.decodeByteArray(data, 0, data.length, o);
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
