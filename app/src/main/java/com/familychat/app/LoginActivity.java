package com.familychat.app;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

public class LoginActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean addAccount = getIntent().getBooleanExtra("add_account", false);
        if (Supa.loggedIn() && !addAccount) {
            // Family Book থেকে এলে আগে "Continue" স্ক্রিন, নাহলে সরাসরি হোম
            if (getIntent().getBooleanExtra("from_family_book", false)) {
                startActivity(new Intent(this, WelcomeActivity.class));
                finish();
            } else {
                goNext();
            }
            return;
        }

        // লগআউটের পর: ফোনে মনে রাখা অ্যাকাউন্ট থাকলে ফর্মের বদলে "Continue" (এক ট্যাপে লগইন) স্ক্রিন
        if (!Supa.loggedIn() && !addAccount && Supa.lastAccount() != null) {
            Intent w = new Intent(this, WelcomeActivity.class);
            String cu = getIntent().getStringExtra("chat_uid");
            if (cu != null) {
                w.putExtra("chat_uid", cu);
                w.putExtra("chat_name", getIntent().getStringExtra("chat_name"));
            }
            startActivity(w);
            finish();
            return;
        }

        setContentView(R.layout.activity_login);

        EditText etEmail = findViewById(R.id.etEmail);
        EditText etPass = findViewById(R.id.etPass);
        Button btn = findViewById(R.id.btnLogin);

        btn.setOnClickListener(v -> {
            String email = etEmail.getText().toString().trim();
            String pass = etPass.getText().toString();
            if (email.isEmpty() || pass.isEmpty()) {
                Toast.makeText(this, "Enter your email and password", Toast.LENGTH_SHORT).show();
                return;
            }
            btn.setEnabled(false);
            Supa.signIn(email, pass, (uid, err) -> {
                btn.setEnabled(true);
                if (err == null) {
                    Inbox.stop();
                    Inbox.start(getApplicationContext());   // নতুন ইউজারের মেসেজ আনা চালু
                    Supa.ensureMeta(null);
                    goNext();
                } else {
                    Toast.makeText(this, "Login failed: " + err, Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void goNext() {
        startActivity(new Intent(this, HomeActivity.class));
        // Family Book থেকে "Message" চেপে এলে লগইনের পর সরাসরি সেই চ্যাট
        String uid = getIntent().getStringExtra("chat_uid");
        if (uid != null) {
            Intent i = new Intent(this, OpenChatActivity.class);
            i.putExtra("chat_uid", uid);
            i.putExtra("chat_name", getIntent().getStringExtra("chat_name"));
            startActivity(i);
        }
        finish();
    }
}
