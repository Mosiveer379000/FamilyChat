package com.familychat.app;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

/**
 * লগআউট অবস্থায় "Use another profile" চাপলে: ফোনে সেভ করা সব অ্যাকাউন্ট (সর্বোচ্চ ৫) তালিকায়।
 * একটায় ট্যাপ -> এক ট্যাপে লগইন। নিচে "Log in to another account" -> লগইন ফর্ম।
 */
public class SavedProfilesActivity extends AppCompatActivity {

    private LinearLayout list;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Supa.init(getApplicationContext());

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF202020);

        TextView title = UiKit.text(this, "Choose a profile", 26, 0xFFFFFFFF, true);
        title.setPadding(UiKit.dp(this, 20), UiKit.dp(this, 44), UiKit.dp(this, 20), UiKit.dp(this, 16));
        root.addView(title);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        list.removeAllViews();

        int shown = 0;
        for (final Supa.Acct a : Supa.accounts()) {
            if (!Supa.hasAccount(a.uid)) continue;   // টোকেন/পাসওয়ার্ড কিছুই নেই -> এক ট্যাপে ঢোকা যাবে না
            shown++;
            String sub = a.username.isEmpty() ? "" : "@" + a.username;
            final LinearLayout row = UiKit.accountRow(this, a.uid, Supa.displayName(a), sub, false);
            row.setOnClickListener(v -> loginAs(a.uid, row));
            list.addView(row);
        }

        if (shown == 0) {   // কিছু নেই -> সরাসরি ফর্ম
            openLoginForm();
            finish();
            return;
        }

        if (shown < 5) {
            TextView add = UiKit.text(this, "+  Log in to another account", 18, 0xFF4DA3FF, false);
            add.setPadding(UiKit.dp(this, 20), UiKit.dp(this, 22), UiKit.dp(this, 20), UiKit.dp(this, 22));
            UiKit.ripple(add);
            add.setOnClickListener(v -> openLoginForm());
            list.addView(add);
        }
    }

    private void loginAs(String uid, final View row) {
        row.setEnabled(false);
        row.setAlpha(0.5f);
        Supa.switchTo(uid, (id, err) -> {
            if (err == null && id != null) {
                AccountFlow.enterHome(this);   // Inbox চালু + Home
            } else {
                row.setEnabled(true);
                row.setAlpha(1f);
                Toast.makeText(this, "Could not log in: " + err, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void openLoginForm() {
        startActivity(new Intent(this, LoginActivity.class).putExtra("add_account", true));
    }
}
