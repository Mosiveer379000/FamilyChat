package com.familychat.app;

import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.util.List;

/** এই ফোনে সেভ করা অ্যাকাউন্টের তালিকা (সর্বোচ্চ ৫): চাপলে সেই অ্যাকাউন্টে বদলায় */
public class SwitchProfileActivity extends AppCompatActivity {

    private LinearLayout list;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF000000);

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 16), UiKit.dp(this, 16), UiKit.dp(this, 8));
        TextView back = UiKit.text(this, "\u2190", 26, 0xFFFFFFFF, false);
        back.setPadding(UiKit.dp(this, 14), 0, UiKit.dp(this, 14), 0);
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        bar.addView(UiKit.text(this, "Switch profile", 24, 0xFFFFFFFF, true));
        root.addView(bar);

        ScrollView sv = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        build();
    }

    private static String sub(Supa.Acct a, boolean current) {
        String u = a.username.isEmpty() ? "" : "@" + a.username;
        if (current) return u.isEmpty() ? "Signed in" : "Signed in \u00B7 " + u;
        return u;
    }

    private void build() {
        list.removeAllViews();
        String me = Supa.uid();
        List<Supa.Acct> all = Supa.accounts();
        boolean hasCurrent = false;
        for (Supa.Acct a : all) {
            if (a.uid.equals(me) && Supa.loggedIn()) {
                hasCurrent = true;
                list.addView(UiKit.accountRow(this, a.uid, a.name, sub(a, true), true));
            }
        }
        boolean header = false;
        for (final Supa.Acct a : all) {
            if (hasCurrent && a.uid.equals(me)) continue;
            if (!header) {
                TextView h = UiKit.text(this, hasCurrent ? "Other accounts" : "Accounts", 15, 0xFFB8BBC0, true);
                h.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 22), UiKit.dp(this, 16), UiKit.dp(this, 6));
                list.addView(h);
                header = true;
            }
            LinearLayout row = UiKit.accountRow(this, a.uid, a.name, sub(a, false), false);
            row.setOnClickListener(v -> Supa.switchTo(a.uid, (id, err) -> {
                if (err != null) {
                    Toast.makeText(this, "Could not switch: " + err, Toast.LENGTH_LONG).show();
                } else {
                    AccountFlow.enterHome(this);
                }
            }));
            list.addView(row);
        }
        if (all.size() < 5) {
            TextView add = UiKit.text(this, "+   Log into another account", 19, 0xFFFFFFFF, false);
            add.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 22), UiKit.dp(this, 16), UiKit.dp(this, 22));
            UiKit.ripple(add);
            add.setOnClickListener(v -> startActivity(
                    new Intent(this, LoginActivity.class).putExtra("add_account", true)));
            list.addView(add);
        }
        TextView note = UiKit.text(this,
                "Add up to 5 accounts on this device. You'll be able to switch between them and see your messages.",
                15, 0xFFB8BBC0, false);
        note.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 8), UiKit.dp(this, 16), UiKit.dp(this, 16));
        list.addView(note);
    }
}
