package com.familychat.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

/**
 * Family Book এই Provider থেকে পড়ে: content://com.familychat.app.badge/unread
 * লগইন থাকলে একটা সারি দেয়: [uid, unread, messages_table]
 *   uid       = Family Chat-এ এখন যে অ্যাকাউন্ট লগইন
 *   unread    = ফোনে এসে গেছে কিন্তু এখনও Chat-এর Home-এ দেখা হয়নি এমন মেসেজ
 *   table     = সার্ভারের মেসেজ টেবিলের নাম (Family Book সার্ভারে অপেক্ষারত মেসেজ গুনতে পারে —
 *               Chat অ্যাপ বন্ধ থাকলেও)
 * লগআউট থাকলে কোনো সারি নেই। শুধু Family Book (ও Chat নিজে) পড়তে পারে।
 */
public class BadgeProvider extends ContentProvider {

    private static final String BOOK_PKG = "com.familybook.app";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        MatrixCursor c = new MatrixCursor(new String[]{"uid", "unread", "messages_table"});
        if (getContext() == null) return c;
        String caller = getCallingPackage();
        if (caller != null && !caller.equals(BOOK_PKG) && !caller.equals(getContext().getPackageName())) {
            return c;   // অন্য কোনো অ্যাপকে কিছু দেয় না
        }
        String uid = BadgeStore.uid(getContext());
        if (uid.isEmpty()) return c;   // লগআউট -> কিছুই নেই
        c.addRow(new Object[]{uid, BadgeStore.get(getContext()), DbPaths.MESSAGES});
        return c;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
