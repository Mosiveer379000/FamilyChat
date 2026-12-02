package com.familychat.app;

import org.json.JSONObject;

import java.util.concurrent.ConcurrentHashMap;

/** Family Book-এর Media.java-র মতোই: Edge Function সাময়িক লিংক দেয়, ফাইল Cloudflare R2-তে যায়/আসে */
public final class R2 {

    private static final ConcurrentHashMap<String, Object[]> URLS = new ConcurrentHashMap<>();

    private R2() {
    }

    /** R2 key -> দেখা/নামানোর সাময়িক লিংক (প্রায় ৮ মিনিট ক্যাশ) */
    public static void readUrl(final String key, final Supa.Callback<String> cb) {
        if (key == null || key.isEmpty()) {
            cb.onResult(null, "key নেই");
            return;
        }
        if (key.startsWith("http")) {
            cb.onResult(key, null);
            return;
        }
        Object[] hit = URLS.get(key);
        if (hit != null && System.currentTimeMillis() < (Long) hit[1]) {
            cb.onResult((String) hit[0], null);
            return;
        }
        try {
            JSONObject body = new JSONObject().put("action", "read").put("key", key);
            Supa.callFunction(DbPaths.MEDIA_FUNCTION, body, (json, err) -> {
                if (err != null) {
                    cb.onResult(null, err);
                    return;
                }
                String url = json.optString("url", "");
                if (url.isEmpty()) {
                    cb.onResult(null, "লিংক পাওয়া যায়নি");
                    return;
                }
                URLS.put(key, new Object[]{url, System.currentTimeMillis() + 8 * 60 * 1000L});
                cb.onResult(url, null);
            });
        } catch (Exception e) {
            cb.onResult(null, e.getMessage());
        }
    }

    /** ফাইল আপলোড; সফল হলে R2 key ফেরত */
    public static void upload(final byte[] data, final String name, final String contentType,
                              final Supa.Callback<String> cb) {
        try {
            JSONObject body = new JSONObject().put("action", "upload").put("kind", DbPaths.MEDIA_KIND)
                    .put("name", name).put("contentType", contentType);
            Supa.callFunction(DbPaths.MEDIA_FUNCTION, body, (json, err) -> {
                if (err != null) {
                    cb.onResult(null, err);
                    return;
                }
                final String key = json.optString("key", "");
                String up = json.optString("uploadUrl", "");
                if (key.isEmpty() || up.isEmpty()) {
                    cb.onResult(null, "সার্ভার থেকে link পাওয়া যায়নি");
                    return;
                }
                Supa.putBytes(up, data, contentType, (ok, e2) -> {
                    if (e2 != null) cb.onResult(null, e2);
                    else cb.onResult(key, null);
                });
            });
        } catch (Exception e) {
            cb.onResult(null, e.getMessage());
        }
    }
}
