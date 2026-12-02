package com.familychat.app;

import org.json.JSONObject;

/** profiles-এর একটি সারি থেকে ব্যবহারকারীর নাম */
public class User {
    public String uid;
    public String name = "User";

    public static User from(JSONObject o) {
        User u = new User();
        u.uid = o.optString("id");
        String n = o.isNull("name") ? "" : o.optString("name", "");
        if (!n.trim().isEmpty()) u.name = n.trim();
        return u;
    }
}
