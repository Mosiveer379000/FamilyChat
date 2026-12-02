package com.familychat.app;

import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

/**
 * Family Book থেকে আসা অনুরোধ এখানে ঢোকে:
 *   familychat://home           (মেসেজ আইকন: হোম পেজ)
 *   familychat://chat?uid=...   (এবং extras: chat_uid, chat_name)
 * extras: handoff + fb_uid = Family Book-এ লগইন থাকা অ্যাকাউন্টের একবার-ব্যবহারযোগ্য কোড।
 *   এই ফোনে Family Chat-এ ওই অ্যাকাউন্ট না থাকলে সেটা দিয়ে লগইন হয় এবং "Continue" স্ক্রিন আসে।
 * লগইন না থাকলে লগইন স্ক্রিনে যায় (লগইনের পর সেই চ্যাটই খোলে), থাকলে সরাসরি চ্যাট খোলে।
 */
public class OpenChatActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // ডিপ লিংকে অ্যাপ সরাসরি এই স্ক্রিনে খুলতে পারে: সেশন (SharedPreferences) আগে লোড করা জরুরি,
        // না হলে loggedIn() সবসময় false আসে এবং সেশন সেভও হয় না (প্রতিবার আবার লগইন)
        Supa.init(getApplicationContext());
        FrameLayout bg = new FrameLayout(this);
        bg.setBackgroundColor(Color.BLACK);
        setContentView(bg);

        Uri data = getIntent().getData();
        final boolean homeOnly = data != null && "home".equals(data.getHost());   // familychat://home
        String uid = getIntent().getStringExtra("chat_uid");
        String name = getIntent().getStringExtra("chat_name");
        if (uid == null && data != null) uid = data.getQueryParameter("uid");
        if (uid == null) uid = getIntent().getStringExtra("uid");   // আগের ফরম্যাট
        if (name == null) name = getIntent().getStringExtra("name");
        final String uidF = uid, nameF = name;

        String handoff = getIntent().getStringExtra("handoff");
        String fbUid = getIntent().getStringExtra("fb_uid");
        // লগআউট অবস্থায় Family Book-এর অ্যাকাউন্ট এই ফোনে মনে রাখা থাকলে কোড না নিয়ে "Continue" স্ক্রিন (এক ট্যাপে লগইন)
        if (!Supa.loggedIn() && fbUid != null && Supa.hasAccount(fbUid)) {
            Intent rw = new Intent(this, WelcomeActivity.class);
            rw.putExtra("remembered_uid", fbUid);
            if (uidF != null && !homeOnly) {
                rw.putExtra("chat_uid", uidF);
                rw.putExtra("chat_name", nameF);
            }
            startActivity(rw);
            finish();
            return;
        }
        boolean sameAccount = Supa.loggedIn() && fbUid != null && fbUid.equals(Supa.uid());
        if (handoff != null && !handoff.isEmpty() && !sameAccount) {
            Supa.verifyHandoff(handoff, (id, err) -> {
                if (err == null && id != null) {
                    // Family Book ইমেইল-পাসওয়ার্ড পাঠালে ফোনে সেভ (পরের বার এক ট্যাপে ঢোকার জন্য)
                    Supa.saveCredentials(id, getIntent().getStringExtra("fb_email"),
                            getIntent().getStringExtra("fb_pw"));
                    Inbox.stop();
                    Inbox.start(getApplicationContext());
                    // নাম ফোনে সেভ হওয়ার পর "Continue" স্ক্রিন, যাতে নতুন ইউজারের নামও ঠিকভাবে আসে
                    Supa.ensureMeta(() -> {
                        Intent w = new Intent(this, WelcomeActivity.class);
                        if (uidF != null && !homeOnly) {
                            w.putExtra("chat_uid", uidF);
                            w.putExtra("chat_name", nameF);
                        }
                        startActivity(w);
                        finish();
                    });
                } else {
                    // (ঠিকঠাক চললে এই টোস্ট মুছে দিতে পারেন)
                    Toast.makeText(this, "Handoff login failed: " + err, Toast.LENGTH_LONG).show();
                    route(homeOnly, uidF, nameF);   // কোড কাজ না করলে আগের নিয়মে
                }
            });
            return;
        }
        route(homeOnly, uidF, nameF);
    }

    private void route(boolean homeOnly, String uid, String name) {
        if (!Supa.loggedIn()) {
            Intent l = new Intent(this, LoginActivity.class);
            if (uid != null) {
                l.putExtra("chat_uid", uid);
                l.putExtra("chat_name", name);
            }
            startActivity(l);
            finish();
            return;
        }

        if (homeOnly || uid == null || uid.equals(Supa.uid())) {
            Intent h = new Intent(this, HomeActivity.class);
            h.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(h);
            finish();
            return;
        }

        final String chatUid = uid;
        if (name != null && !name.trim().isEmpty()) {
            open(chatUid, name);
        } else {
            ProfileCache.get(chatUid, p -> open(chatUid, p.name));   // নাম না এলে প্রোফাইল থেকে
        }
    }

    private void open(String uid, String name) {
        Intent i = new Intent(this, ChatActivity.class);
        i.putExtra("uid", uid);
        i.putExtra("name", name);
        startActivity(i);
        finish();
    }
}
