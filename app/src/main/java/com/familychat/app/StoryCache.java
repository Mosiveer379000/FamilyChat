package com.familychat.app;

import java.util.HashMap;
import java.util.Map;

/** কার চালু (মেয়াদ শেষ হয়নি এমন) হিস্টোরি আছে — মনে রাখে (নীল রিং দেখানোর জন্য)। */
public class StoryCache {

    public interface Callback {
        void onResult(boolean hasStory);
    }

    private static final Map<String, Boolean> active = new HashMap<>();

    public static void clear() {
        active.clear();
    }

    public static void check(final String uid, final Callback cb) {
        Boolean c = active.get(uid);
        if (c != null) {
            cb.onResult(c);
            return;
        }
        String now = java.net.URLEncoder.encode(Supa.isoTime(System.currentTimeMillis()));
        Supa.get(DbPaths.STORIES + "?user_id=eq." + uid + "&expires_at=gt." + now + "&select=id&limit=1",
                (arr, err) -> {
                    boolean has = arr != null && arr.length() > 0;
                    if (err == null) active.put(uid, has);
                    cb.onResult(has);
                });
    }
}
