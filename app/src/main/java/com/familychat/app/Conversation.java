package com.familychat.app;

/** হোম স্ক্রিনের তালিকার একটি সারি (ChatStore.conversations()) */
public class Conversation {
    public String uid;
    public String lastText = "";
    public String lastType = "text";   // text | image | voice | video
    public String lastSender;
    public long lastTime = 0;
    public boolean unread = false;     // অন্যজনের নতুন মেসেজ, এখনও চ্যাট খুলে দেখা হয়নি

    public String preview(String me) {
        String body;
        if ("image".equals(lastType)) body = "📷 Photo";
        else if ("video".equals(lastType)) body = "🎥 Video";
        else if ("voice".equals(lastType)) body = "🎤 Voice message";
        else body = lastText.replace('\n', ' ');
        return me != null && me.equals(lastSender) ? "You: " + body : body;
    }
}
