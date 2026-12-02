package com.familychat.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * ফোনে চ্যাটের আসল ইতিহাস (WhatsApp-এর মতো)। সার্ভারে মেসেজ শুধু পৌঁছানো পর্যন্ত থাকে।
 * প্রতি ব্যবহারকারীর আলাদা ডেটাবেস ফাইল।
 */
public final class ChatStore extends SQLiteOpenHelper {

    private static ChatStore instance;
    private static String instanceUid;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** এই মুহূর্তে স্ক্রিনে খোলা চ্যাট (খোলা চ্যাটের মেসেজ "না-পড়া" ধরা হয় না) */
    private static volatile String activeChat = null;
    private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    public static synchronized ChatStore of(Context c) {
        String uid = Supa.uid();
        if (instance == null || !String.valueOf(uid).equals(instanceUid)) {
            if (instance != null) instance.close();
            instance = new ChatStore(c.getApplicationContext(), "familychat_" + uid + ".db");
            instanceUid = uid;
        }
        return instance;
    }

    private ChatStore(Context c, String name) {
        super(c, name, null, 3);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE msgs (seq INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT UNIQUE, chat_id TEXT, "
                + "other TEXT, sender TEXT, type TEXT, text TEXT, dur INTEGER, time INTEGER, file TEXT)");
        db.execSQL("CREATE INDEX msgs_chat ON msgs (chat_id, seq)");
        db.execSQL("CREATE TABLE chat_read (chat_id TEXT PRIMARY KEY, seen_seq INTEGER)");
        db.execSQL("CREATE TABLE outbox (id TEXT PRIMARY KEY, tries INTEGER DEFAULT 0)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int o, int n) {
        if (o < 3) db.execSQL("CREATE TABLE IF NOT EXISTS outbox (id TEXT PRIMARY KEY, tries INTEGER DEFAULT 0)");
        if (o < 2) {
            db.execSQL("CREATE TABLE IF NOT EXISTS chat_read (chat_id TEXT PRIMARY KEY, seen_seq INTEGER)");
            // আগের সব মেসেজ "পড়া" ধরা হবে, নইলে আপডেটের পর সব চ্যাট বোল্ড হয়ে যেত
            db.execSQL("INSERT OR REPLACE INTO chat_read (chat_id, seen_seq) "
                    + "SELECT chat_id, MAX(seq) FROM msgs GROUP BY chat_id");
        }
    }

    // ---------- পড়া/না-পড়া ----------
    /** এই চ্যাট এখন স্ক্রিনে খোলা (null দিলে কোনোটাই খোলা নেই) */
    public static void setActiveChat(String chatId) {
        activeChat = chatId;
    }

    /** চ্যাটের এখন পর্যন্ত সব মেসেজ "পড়া হয়েছে" হিসেবে রাখে */
    public void markRead(String chatId) {
        getWritableDatabase().execSQL("INSERT OR REPLACE INTO chat_read (chat_id, seen_seq) "
                + "VALUES (?, IFNULL((SELECT MAX(seq) FROM msgs WHERE chat_id=?), 0))",
                new Object[]{chatId, chatId});
    }

    // ---------- লেখা ----------
    /** নতুন হলে true (আগেই থাকলে কিছু বদলায় না) */
    public boolean insert(Message m, String chatId, String other, String file) {
        ContentValues v = new ContentValues();
        v.put("id", m.id);
        v.put("chat_id", chatId);
        v.put("other", other);
        v.put("sender", m.senderId);
        v.put("type", m.type);
        v.put("text", m.text);
        v.put("dur", m.dur);
        v.put("time", m.time);
        v.put("file", file);
        return getWritableDatabase().insertWithOnConflict("msgs", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1;
    }

    public void delete(String id) {
        getWritableDatabase().delete("msgs", "id=?", new String[]{id});
        getWritableDatabase().delete("outbox", "id=?", new String[]{id});
    }

    // ---------- পাঠানোর অপেক্ষায় থাকা মেসেজ (নেট নেই / কাছে ব্লুটুথ লিংক নেই) ----------
    public void queue(String id) {
        getWritableDatabase().execSQL("INSERT OR IGNORE INTO outbox (id, tries) VALUES (?, 0)", new Object[]{id});
    }

    public void unqueue(String id) {
        getWritableDatabase().delete("outbox", "id=?", new String[]{id});
    }

    /** সার্ভারে পাঠানোর চেষ্টা ব্যর্থ হলো: নতুন চেষ্টা-সংখ্যা ফেরত */
    public int bumpTries(String id) {
        getWritableDatabase().execSQL("UPDATE outbox SET tries = tries + 1 WHERE id=?", new Object[]{id});
        try (Cursor c = getReadableDatabase().rawQuery("SELECT tries FROM outbox WHERE id=?", new String[]{id})) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    /** এই চ্যাটের যে মেসেজগুলো এখনো অপেক্ষায় (চ্যাট স্ক্রিনের "⏳" হালনাগাদে লাগে) */
    public java.util.Set<String> waitingIds(String chatId) {
        java.util.Set<String> s = new java.util.HashSet<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT o.id FROM outbox o JOIN msgs m ON m.id=o.id WHERE m.chat_id=?", new String[]{chatId})) {
            while (c.moveToNext()) s.add(c.getString(0));
        }
        return s;
    }

    /** অপেক্ষায় থাকা সব মেসেজ, পুরোনো আগে: প্রতি সারি = Message (+ other, chat_id, file) */
    public static final class Queued {
        public Message m;
        public String chatId, other, file;
    }

    public List<Queued> queued() {
        List<Queued> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT m.id,m.chat_id,m.other,m.sender,m.type,m.text,m.dur,m.time,m.file "
                        + "FROM outbox o JOIN msgs m ON m.id=o.id ORDER BY m.seq", null)) {
            while (c.moveToNext()) {
                Queued q = new Queued();
                q.m = new Message();
                q.m.id = c.getString(0);
                q.chatId = c.getString(1);
                q.other = c.getString(2);
                q.m.senderId = c.getString(3);
                q.m.type = c.getString(4);
                q.m.text = c.getString(5) == null ? "" : c.getString(5);
                q.m.dur = c.getLong(6);
                q.m.time = c.getLong(7);
                q.file = c.getString(8);
                out.add(q);
            }
        }
        return out;
    }

    // ---------- পড়া ----------
    public boolean has(String id) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM msgs WHERE id=?", new String[]{id})) {
            return c.moveToFirst();
        }
    }

    /** এই চ্যাটে আগে থেকে কোনো মেসেজ আছে কি (ব্লুটুথের অফলাইন প্রাইভেসি যাচাইয়ে লাগে) */
    public boolean hasChat(String chatId) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM msgs WHERE chat_id=? LIMIT 1", new String[]{chatId})) {
            return c.moveToFirst();
        }
    }

    public String fileOf(String id) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT file FROM msgs WHERE id=?", new String[]{id})) {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    /** এই চ্যাটের seq-এর পরের মেসেজগুলো (প্রথমবার after=0 দিলে সব) */
    public List<Message> after(String chatId, long afterSeq) {
        List<Message> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT seq,id,sender,type,text,dur,time,(SELECT 1 FROM outbox WHERE outbox.id=msgs.id) "
                        + "FROM msgs WHERE chat_id=? AND seq>? ORDER BY seq",
                new String[]{chatId, String.valueOf(afterSeq)})) {
            while (c.moveToNext()) {
                Message m = new Message();
                m.seq = c.getLong(0);
                m.id = c.getString(1);
                m.senderId = c.getString(2);
                m.type = c.getString(3);
                m.text = c.getString(4) == null ? "" : c.getString(4);
                m.dur = c.getLong(5);
                m.time = c.getLong(6);
                m.waiting = !c.isNull(7);
                out.add(m);
            }
        }
        return out;
    }

    /** ফোনের টেক্সট মেসেজে লেখা খোঁজে; প্রতি সারি = {other, text}, নতুন আগে */
    public List<String[]> searchText(String q, int limit) {
        List<String[]> out = new ArrayList<>();
        String esc = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT other,text FROM msgs WHERE type='text' AND text LIKE ? ESCAPE '\\' "
                        + "ORDER BY time DESC LIMIT " + limit, new String[]{"%" + esc + "%"})) {
            while (c.moveToNext()) out.add(new String[]{c.getString(0), c.getString(1)});
        }
        return out;
    }

    /** হোম স্ক্রিনের তালিকা: প্রতি চ্যাটের শেষ মেসেজ, নতুন আগে (+ না-পড়া আছে কিনা) */
    public List<Conversation> conversations() {
        List<Conversation> out = new ArrayList<>();
        String me = Supa.uid();
        String active = activeChat;
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT other,text,type,sender,time,chat_id,"
                        + "(seq > IFNULL((SELECT seen_seq FROM chat_read WHERE chat_id=m.chat_id), 0)) "
                        + "FROM msgs m WHERE seq = "
                        + "(SELECT MAX(seq) FROM msgs WHERE chat_id=m.chat_id) ORDER BY time DESC", null)) {
            while (c.moveToNext()) {
                Conversation cv = new Conversation();
                cv.uid = c.getString(0);
                String t = c.getString(1);
                cv.lastText = t == null ? "" : (t.length() > 200 ? t.substring(0, 200) : t);
                cv.lastType = c.getString(2);
                cv.lastSender = c.getString(3);
                cv.lastTime = c.getLong(4);
                String chatId = c.getString(5);
                boolean notSeen = c.getInt(6) == 1;
                // নতুন মেসেজ অন্যজনের পাঠানো হলে, আর সেই চ্যাট এখন খোলা না থাকলে তবেই না-পড়া
                cv.unread = notSeen && cv.lastSender != null && !cv.lastSender.equals(me)
                        && !chatId.equals(active);
                out.add(cv);
            }
        }
        return out;
    }

    // ---------- পরিবর্তনের খবর ----------
    public static void addListener(Runnable r) {
        LISTENERS.addIfAbsent(r);
    }

    public static void removeListener(Runnable r) {
        LISTENERS.remove(r);
    }

    /** যেকোনো থ্রেড থেকে ডাকা যায়; শ্রোতারা মেইন থ্রেডে চলে */
    public static void notifyChanged() {
        MAIN.post(() -> {
            for (Runnable r : LISTENERS) r.run();
        });
    }
}
