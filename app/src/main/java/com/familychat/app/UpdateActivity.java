package com.familychat.app;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

/** নতুন ভার্সনের আপডেট স্ক্রিন (assets/update/chat_update.html)। */
public class UpdateActivity extends AppCompatActivity {

    private WebView web;

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().setStatusBarColor(Color.parseColor("#212121"));
        getWindow().setNavigationBarColor(Color.parseColor("#212121"));

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#212121"));
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                // পেজের বাইরে কোথাও যেতে দেবে না
                return !r.getUrl().toString().startsWith("file:///android_asset/");
            }
        });

        web.addJavascriptInterface(new Bridge(), "AndroidUpdate");
        web.loadUrl("file:///android_asset/update/chat_update.html");
    }

    private class Bridge {
        @JavascriptInterface
        public void close() {
            runOnUiThread(() -> finish());
        }

        @JavascriptInterface
        public void openStore() {
            runOnUiThread(() -> {
                if (UpdateChecker.STORE_URL.isEmpty()) {
                    Toast.makeText(UpdateActivity.this,
                            "Store link will be added soon", Toast.LENGTH_SHORT).show();
                    return;
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(UpdateChecker.STORE_URL)));
                } catch (Exception e) {
                    Toast.makeText(UpdateActivity.this,
                            "Could not open the store", Toast.LENGTH_SHORT).show();
                }
            });
        }
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.removeJavascriptInterface("AndroidUpdate");
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
