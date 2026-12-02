package com.familychat.app;

import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

/** নিচের Menu ট্যাব: প্রোফাইল (Switch profile), Settings, Log out (Blue-Connection এখন Settings-এর ভেতরে) */
public class MenuActivity extends AppCompatActivity {

    private LinearLayout root;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF000000);
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        root.removeAllViews();
        TextView title = UiKit.text(this, "Menu", 32, 0xFFFFFFFF, true);
        title.setPadding(UiKit.dp(this, 20), UiKit.dp(this, 22), UiKit.dp(this, 20), UiKit.dp(this, 10));
        root.addView(title);

        Supa.Acct me = Supa.currentAccount();
        String name = me == null ? "" : me.name;
        String user = me == null || me.username.isEmpty() ? "" : " \u00B7 @" + me.username;
        LinearLayout prof = UiKit.accountRow(this, Supa.uid(), name, "Switch profile" + user, false);
        prof.setOnClickListener(v -> startActivity(new Intent(this, SwitchProfileActivity.class)));
        root.addView(prof);

        root.addView(item("Settings", () -> startActivity(new Intent(this, SettingsActivity.class))));
        root.addView(item("Log out", () -> AccountFlow.confirmLogout(this, "Log out?",
                "You will be logged out of this account on this device.")));
    }

    private TextView item(String label, Runnable r) {
        TextView t = UiKit.text(this, label, 19, 0xFFFFFFFF, false);
        t.setPadding(UiKit.dp(this, 20), UiKit.dp(this, 18), UiKit.dp(this, 20), UiKit.dp(this, 18));
        UiKit.ripple(t);
        t.setOnClickListener(v -> r.run());
        return t;
    }
}
