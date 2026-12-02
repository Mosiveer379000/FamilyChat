package com.familychat.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileOutputStream;

/**
 * এই ফোনে সেভ করা অ্যাকাউন্টগুলোর গোল প্রোফাইল ছবি ফাইল হিসেবে রাখে (Family Book-এর AccountPhoto-র মতো)।
 * লগআউট অবস্থায় টোকেন থাকে না, তাই "Continue" স্ক্রিনের ছবি এখান থেকেই আসে।
 */
final class AccountPhotos {

    private AccountPhotos() {
    }

    private static File file(Context c, String uid) {
        File d = new File(c.getApplicationContext().getFilesDir(), "acct_photos");
        if (!d.exists()) d.mkdirs();
        return new File(d, uid.replaceAll("[^A-Za-z0-9_-]", "_") + ".png");
    }

    static void save(Context c, String uid, Bitmap b) {
        if (c == null || uid == null || b == null) return;
        try (FileOutputStream out = new FileOutputStream(file(c, uid))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        } catch (Exception ignored) {
        }
    }

    static Bitmap load(Context c, String uid) {
        if (c == null || uid == null) return null;
        File f = file(c, uid);
        return f.exists() ? BitmapFactory.decodeFile(f.getAbsolutePath()) : null;
    }

    static void delete(Context c, String uid) {
        if (c == null || uid == null) return;
        File f = file(c, uid);
        if (f.exists()) f.delete();
    }
}
