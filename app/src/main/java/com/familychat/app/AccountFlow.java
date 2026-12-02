package com.familychat.app;

import android.app.Activity;
import android.content.Intent;

import androidx.appcompat.app.AlertDialog;

/** অ্যাকাউন্ট সরানো / লগআউট / হোমে ঢোকার সাধারণ ধাপ */
final class AccountFlow {

    private AccountFlow() {
    }

    /**
     * Log out: সেশন যায়, কিন্তু অ্যাকাউন্ট (নাম, ছবি, লগইন-তথ্য) ফোনে থেকে যায় —
     * এরপর "Continue" স্ক্রিন আসে, সেখান থেকে এক ট্যাপে আবার ঢোকা যায়।
     */
    static void confirmLogout(final Activity a, String title, String message) {
        new AlertDialog.Builder(a)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("Yes", (d, w) -> {
                    Supa.signOut();
                    showContinue(a);
                })
                .setNegativeButton("No", null)
                .show();
    }

    /** "Are you sure?" -> Yes হলে এই অ্যাকাউন্ট ফোন থেকে পুরোপুরি সরে যায় (Remove account) */
    static void confirmRemove(final Activity a, String title, String message) {
        new AlertDialog.Builder(a)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("Yes", (d, w) -> {
                    Supa.signOutAndForget();
                    afterRemoved(a);
                })
                .setNegativeButton("No", null)
                .show();
    }

    /** আর অ্যাকাউন্ট না থাকলে লগইন ফর্ম, থাকলে "Continue" স্ক্রিন */
    static void afterRemoved(Activity a) {
        Inbox.stop();
        Intent i = Supa.lastAccount() == null
                ? new Intent(a, LoginActivity.class).putExtra("add_account", true)
                : new Intent(a, WelcomeActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        a.startActivity(i);
    }

    /** লগআউটের পর: সবশেষ অ্যাকাউন্টের "Continue" স্ক্রিন (WelcomeActivity নিজেই ফর্মে নিয়ে যায় যদি কিছু না থাকে) */
    static void showContinue(Activity a) {
        Inbox.stop();
        Intent i = new Intent(a, WelcomeActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        a.startActivity(i);
    }

    static void enterHome(Activity a) {
        Inbox.stop();
        Inbox.start(a.getApplicationContext());
        Supa.ensureMeta(null);
        Intent i = new Intent(a, HomeActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        a.startActivity(i);
    }
}
