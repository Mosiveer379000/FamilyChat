package com.familychat.app;

import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

/** ডেমো স্ক্রিন: হিস্টোরি ভিউয়ার ও চ্যাট-প্রোফাইল আসল করে বানানোর আগ পর্যন্ত এটা খোলে। */
public class PlaceholderActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(Color.BLACK);

        TextView t = new TextView(this);
        t.setText(getIntent().getStringExtra("title"));
        t.setTextColor(Color.WHITE);
        t.setTextSize(24);
        t.setGravity(Gravity.CENTER);

        TextView s = new TextView(this);
        s.setText(getIntent().getStringExtra("sub"));
        s.setTextColor(0xFF8A8D91);
        s.setTextSize(16);
        s.setGravity(Gravity.CENTER);
        s.setPadding(0, 16, 0, 0);

        box.addView(t);
        box.addView(s);
        setContentView(box);
    }
}
