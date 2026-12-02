package com.familychat.app;

/**
 * Family Book-এর Supabase (Postgres) টেবিল ও কলামের নাম।
 *   profiles(id, name, avatar_key, ...)          follows(follower_id, followee_id)
 *   presence(user_id, is_online, updated_at)     memories(user_id, expires_at, ...)  ← হিস্টোরি
 *   blocks(blocker_id, blocked_id)               chat_privacy(user_id, message_from)
 *   messages(id, chat_id, senderid, type, text, dur, time, media_key)
 *       ← শুধু "ডাকঘর": গ্রহীতা ফোনে সেভ করে নিলে ack_messages() দিয়ে সার্ভার থেকে মুছে যায়।
 *   ছবি/ভয়েস: Family Book-এর মতোই Cloudflare R2 (Edge Function), গ্রহীতা নামালে কিউতে দিয়ে মুছে ফেলা হয়।
 * চ্যাটের ইতিহাস থাকে ফোনেই (ChatStore) — WhatsApp-এর মতো।
 */
public class DbPaths {
    public static final String PROFILES = "profiles";
    public static final String FOLLOWS = "follows";
    public static final String MESSAGES = "messages";
    public static final String PRESENCE = "presence";
    public static final String STORIES = "memories";
    public static final String BLOCKS = "blocks";
    public static final String CHAT_PRIVACY = "chat_privacy";
    /** chat_seen(chat_id, user_id, seen_time) — কে কোন চ্যাট কখন পর্যন্ত দেখেছে ("Seen" দেখানোর জন্য) */
    public static final String CHAT_SEEN = "chat_seen";

    /** Family Book-এর Media.java-র FUNCTION_SLUG-এর সাথে একই */
    public static final String MEDIA_FUNCTION = "clever-worker";
    public static final String MEDIA_KIND = "chat";

    /** profiles-এর যে কলামে ছবির চাবি (R2 key) থাকে */
    public static final String AVATAR_KEY_FIELD = "avatar_key";
    public static final String AVATAR_BASE_URL = "";

    /** presence-এ updated_at এর বয়স এর চেয়ে কম হলে (এবং is_online) তাকে অনলাইন ধরা হয় */
    public static final long ONLINE_WINDOW_MS = 90_000;

    public static String chatId(String a, String b) {
        return a.compareTo(b) < 0 ? a + "_" + b : b + "_" + a;
    }
}
