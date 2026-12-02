package com.familychat.app;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.media.MediaMetadataRetriever;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * ছবি/ভয়েস/ভিডিও সামলায়। গ্রহণ বা পাঠানোর পর ফাইল দুই জায়গায় থাকে (WhatsApp-এর মতো):
 *  - অ্যাপের ভেতরে (চ্যাটে দেখানোর জন্য)
 *  - ফোনের ফাইল ম্যানেজার/গ্যালারিতে: Pictures/FamilyChat, Music/FamilyChat ও Movies/FamilyChat
 */
public final class MediaUtil {

    private MediaUtil() {
    }

    // ---------- অ্যাপের ভেতরের ফাইল ----------
    public static File privateFile(Context c, String msgId, String ext) {
        File dir = new File(c.getFilesDir(), "chatmedia");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return new File(dir, msgId + "." + ext);
    }

    public static boolean bytesToFile(byte[] b, File f) {
        try (OutputStream os = new FileOutputStream(f)) {
            os.write(b);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static byte[] fileToBytes(File f) {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    /** গ্যালারি/ক্যামেরার ফাইল -> অ্যাপের ভেতরে কপি। maxBytes-এর বেশি হলে মুছে -1; সফল হলে আকার */
    public static long copyUriToFile(Context c, Uri uri, File dst, long maxBytes) {
        long total = 0;
        try (InputStream in = c.getContentResolver().openInputStream(uri);
             OutputStream os = new FileOutputStream(dst)) {
            if (in == null) return -1;
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) {
                    //noinspection ResultOfMethodCallIgnored
                    dst.delete();
                    return -1;
                }
                os.write(buf, 0, n);
            }
            return total;
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            dst.delete();
            return -1;
        }
    }

    /** ভিডিওর দৈর্ঘ্য সেকেন্ডে (না পেলে 0) */
    public static long videoSeconds(File f) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(f.getAbsolutePath());
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            return d == null ? 0 : Math.round(Long.parseLong(d) / 1000.0);
        } catch (Throwable e) {
            return 0;
        } finally {
            try {
                r.release();
            } catch (Throwable ignored) {
            }
        }
    }

    // ---------- ছবি ----------
    /** গ্যালারির ছবি -> ঘোরানো ঠিক করে, সর্বোচ্চ ১৬০০px, JPEG */
    public static byte[] imageToJpeg(Context c, Uri uri) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = c.getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, o);
            }
            int s = 1;
            while (o.outWidth / (s * 2) >= 1600 || o.outHeight / (s * 2) >= 1600) s *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            Bitmap bm;
            try (InputStream in = c.getContentResolver().openInputStream(uri)) {
                bm = BitmapFactory.decodeStream(in, null, o);
            }
            if (bm == null) return null;
            int rot = 0;
            try (InputStream in = c.getContentResolver().openInputStream(uri)) {
                int ori = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
                if (ori == ExifInterface.ORIENTATION_ROTATE_90) rot = 90;
                else if (ori == ExifInterface.ORIENTATION_ROTATE_180) rot = 180;
                else if (ori == ExifInterface.ORIENTATION_ROTATE_270) rot = 270;
            } catch (Exception ignored) {
            }
            if (rot != 0) {
                Matrix m = new Matrix();
                m.postRotate(rot);
                bm = Bitmap.createBitmap(bm, 0, 0, bm.getWidth(), bm.getHeight(), m, true);
            }
            int max = Math.max(bm.getWidth(), bm.getHeight());
            if (max > 1600) {
                float k = 1600f / max;
                bm = Bitmap.createScaledBitmap(bm, Math.round(bm.getWidth() * k), Math.round(bm.getHeight() * k), true);
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bm.compress(Bitmap.CompressFormat.JPEG, 82, bos);
            return bos.toByteArray();
        } catch (Throwable e) {
            return null;
        }
    }

    public static Bitmap fileToBitmap(File f, int maxDim) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int s = 1;
            while (o.outWidth / (s * 2) >= maxDim && o.outHeight / (s * 2) >= maxDim) s *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        } catch (Throwable e) {
            return null;
        }
    }

    // ---------- ফোনের ফাইল ম্যানেজারে সেভ ----------
    /** Pictures/FamilyChat (পাঠানো হলে Pictures/FamilyChat/Sent) */
    public static void saveImage(Context c, byte[] bytes, String displayName, boolean sent) {
        saveToPublic(c, bytes, null, displayName, "image/jpeg",
                Environment.DIRECTORY_PICTURES, sent ? "FamilyChat/Sent" : "FamilyChat", 0);
    }

    /** Music/FamilyChat — ভয়েস মেসেজ (পাঠানো হলে .../Sent) */
    public static void saveAudio(Context c, File src, String displayName, boolean sent) {
        saveToPublic(c, null, src, displayName, "audio/mp4",
                Environment.DIRECTORY_MUSIC, sent ? "FamilyChat/Sent" : "FamilyChat", 1);
    }

    /** Movies/FamilyChat — ভিডিও মেসেজ (পাঠানো হলে .../Sent) */
    public static void saveVideo(Context c, File src, String displayName, boolean sent) {
        saveToPublic(c, null, src, displayName, "video/mp4",
                Environment.DIRECTORY_MOVIES, sent ? "FamilyChat/Sent" : "FamilyChat", 2);
    }

    private static void saveToPublic(Context c, byte[] bytes, File src, String name, String mime,
                                     String baseDir, String sub, int kind) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentResolver cr = c.getContentResolver();
                Uri coll = kind == 0
                        ? MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        : kind == 2
                        ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        : MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, baseDir + "/" + sub);
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                Uri u = cr.insert(coll, v);
                if (u == null) return;
                try (OutputStream os = cr.openOutputStream(u)) {
                    if (os == null) return;
                    os.write(bytes != null ? bytes : fileToBytes(src));
                }
                v.clear();
                v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                cr.update(u, v, null, null);
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(baseDir), sub);
                if (!dir.exists() && !dir.mkdirs()) return;
                File out = new File(dir, name);
                try (OutputStream os = new FileOutputStream(out)) {
                    os.write(bytes != null ? bytes : fileToBytes(src));
                }
                MediaScannerConnection.scanFile(c, new String[]{out.getAbsolutePath()}, new String[]{mime}, null);
            }
        } catch (Throwable ignored) {
            // অনুমতি না থাকলেও চ্যাটে ফাইল দেখা যাবে (অ্যাপের ভেতরের কপি আছে)
        }
    }
}
