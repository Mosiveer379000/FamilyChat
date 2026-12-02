package com.familychat.app;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

/**
 * "Continue" স্ক্রিন (Messenger-এর মতো: লোগো, ছবি, নাম, Continue, Use another profile):
 *  - Family Chat-এ লগইন থাকলে: এই অ্যাকাউন্টে Continue; "Use another profile" -> Switch profile তালিকা
 *  - লগআউট থাকলে: ফোনে মনে রাখা অ্যাকাউন্টে এক ট্যাপে লগইন (extra "remembered_uid" দিলে সেই অ্যাকাউন্ট, নাহলে সবশেষেরটা);
 *    "Use another profile" -> সেভ করা প্রোফাইলের তালিকা (SavedProfilesActivity)
 * ডানে ওপরে ৩ডট -> Remove account
 */
public class WelcomeActivity extends AppCompatActivity {

    /** null হলে Family Chat-এ এখন লগইন আছে */
    private Supa.Acct saved;
    private TextView cont;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final boolean loggedIn = Supa.loggedIn();
        if (!loggedIn) {
            String want = getIntent().getStringExtra("remembered_uid");
            if (want != null) {
                for (Supa.Acct a : Supa.accounts()) {
                    if (a.uid.equals(want) && Supa.hasAccount(a.uid)) saved = a;
                }
            }
            if (saved == null) saved = Supa.lastAccount();
            if (saved == null) {   // মনে রাখা কোনো অ্যাকাউন্ট নেই -> লগইন ফর্ম
                startActivity(new Intent(this, LoginActivity.class).putExtra("add_account", true));
                finish();
                return;
            }
        }
        final String showUid = loggedIn ? Supa.uid() : saved.uid;

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF202020);

        // ওপরে ডানে ৩ডট
        final TextView more = UiKit.text(this, "\u2022\u2022\u2022", 20, 0xFFFFFFFF, true);
        more.setPadding(UiKit.dp(this, 24), UiKit.dp(this, 40), UiKit.dp(this, 15), UiKit.dp(this, 24));
        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.TOP);
        root.addView(more, mlp);
        more.setOnClickListener(v -> {
            PopupMenu pm = new PopupMenu(this, more);
            pm.getMenu().add("Remove account");
            pm.setOnMenuItemClickListener(it -> {
                if (loggedIn) {
                    AccountFlow.confirmRemove(this, "Are you sure?",
                            "This account will be removed from this device.");
                } else {
                    confirmRemoveSaved();
                }
                return true;
            });
            pm.show();
        });

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(UiKit.dp(this, 15), UiKit.dp(this, 76), UiKit.dp(this, 15), UiKit.dp(this, 24));
        root.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // লোগো (ছবির ঠিক ওপরে)
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_chat_logo);
        col.addView(logo, new LinearLayout.LayoutParams(UiKit.dp(this, 46), UiKit.dp(this, 46)));

        // প্রোফাইল ছবি
        ImageView av = new ImageView(this);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(UiKit.dp(this, 150), UiKit.dp(this, 150));
        alp.topMargin = UiKit.dp(this, 10);
        col.addView(av, alp);
        AvatarLoader.load(av, showUid);

        // নাম: ফোনে রাখা অ্যাকাউন্ট-তথ্য থেকে (ProfileCache-এর "User" ডিফল্ট আর ব্যবহার হয় না)
        final TextView name = UiKit.text(this, "", 24, 0xFFFFFFFF, true);
        name.setTypeface(Typeface.DEFAULT);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, UiKit.dp(this, 24), 0, UiKit.dp(this, 40));
        col.addView(name);
        Supa.Acct me = loggedIn ? Supa.currentAccount() : saved;
        if (me != null) name.setText(Supa.displayName(me));
        if (loggedIn) {
            // নাম/ইউজারনেম সার্ভার থেকে নতুন করে এনে সেভ করে, তারপর দেখায়
            Supa.ensureMeta(() -> {
                if (isFinishing() || isDestroyed()) return;
                Supa.Acct a = Supa.currentAccount();
                if (a != null) name.setText(Supa.displayName(a));
            });
        }

        cont = UiKit.text(this, "Continue", 18, 0xFFFFFFFF, true);
        cont.setTypeface(Typeface.DEFAULT);
        cont.setGravity(Gravity.CENTER);
        cont.setBackground(UiKit.round(this, 0xFF0064E0, 30));
        col.addView(cont, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiKit.dp(this, 46)));
        final String chatUid = getIntent().getStringExtra("chat_uid");
        final String chatName = getIntent().getStringExtra("chat_name");
        cont.setOnClickListener(v -> {
            if (loggedIn) {
                goHome(chatUid, chatName);
                return;
            }
            // লগআউট ছিল: ফোনে রাখা সেশন দিয়ে এক ট্যাপে লগইন
            cont.setEnabled(false);
            cont.setAlpha(0.6f);
            Supa.switchTo(saved.uid, (id, err) -> {
                if (err == null && id != null) {
                    Inbox.stop();
                    Inbox.start(getApplicationContext());
                    Supa.ensureMeta(null);
                    goHome(chatUid, chatName);
                } else {
                    cont.setEnabled(true);
                    cont.setAlpha(1f);
                    Toast.makeText(this, "Could not log in: " + err, Toast.LENGTH_LONG).show();
                }
            });
        });

        TextView other = UiKit.text(this, "Use another profile", 17, 0xFFFFFFFF, true);
        other.setTypeface(Typeface.DEFAULT);
        other.setGravity(Gravity.CENTER);
        other.setPadding(0, UiKit.dp(this, 20), 0, UiKit.dp(this, 12));
        col.addView(other);
        other.setOnClickListener(v -> {
            if (loggedIn) {
                startActivity(new Intent(this, SwitchProfileActivity.class));
            } else {
                // লগআউট অবস্থায়: ফোনে সেভ করা সব প্রোফাইলের তালিকা (এক ট্যাপে লগইন)
                startActivity(new Intent(this, SavedProfilesActivity.class));
            }
        });

        setContentView(root);
    }

    private void goHome(String chatUid, String chatName) {
        AccountFlow.enterHome(this);
        if (chatUid != null) {   // Family Book-এর "Message" থেকে এলে সেই চ্যাটও খুলবে
            startActivity(new Intent(this, OpenChatActivity.class)
                    .putExtra("chat_uid", chatUid).putExtra("chat_name", chatName));
        }
    }

    /** লগআউট অবস্থায় মনে রাখা অ্যাকাউন্ট ফোন থেকে মোছে; আরেকটা থাকলে সেটার Continue, না থাকলে লগইন ফর্ম */
    private void confirmRemoveSaved() {
        new AlertDialog.Builder(this)
                .setTitle("Are you sure?")
                .setMessage("This account will be removed from this device.")
                .setPositiveButton("Remove", (d, w) -> {
                    Supa.removeAccount(saved.uid);
                    // আরেকটা অ্যাকাউন্ট থাকলে সেটার Continue, না থাকলে লগইন ফর্ম
                    AccountFlow.afterRemoved(this);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
