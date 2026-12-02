package com.familychat.app;

import org.json.JSONObject;

/** একটি মেসেজ (ফোনের ChatStore ও সার্ভারের messages সারি দুটোর জন্যই) */
public class Message {
    public long seq;               // ফোনের ডেটাবেসে ক্রম
    public String id;
    public String senderId;
    public String type = "text";   // text | image | voice
    public String text = "";
    public long dur = 0;
    public long time = 0;
    public boolean waiting = false; // পাঠানোর অপেক্ষায় (নেট/ব্লুটুথ লিংক নেই)

    public static Message from(JSONObject o) {
        Message m = new Message();
        m.id = o.optString("id");
        m.senderId = o.optString("senderid");
        if (!o.isNull("type")) m.type = o.optString("type", "text");
        if (!o.isNull("text")) m.text = o.optString("text", "");
        m.dur = o.optLong("dur", 0);
        m.time = o.optLong("time", 0);
        return m;
    }
}
