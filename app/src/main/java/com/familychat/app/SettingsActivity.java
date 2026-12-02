package com.familychat.app;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONObject;

/**
 * Menu > Settings: assets/settings/indext.html (WebView) খোলে।
 * Blue-Connection এখন এই Settings-এর ভেতর থেকেই খোলে।
 */
public class SettingsActivity extends AppCompatActivity {

    private static final String PAGE = "file:///android_asset/settings/indext.html";

    private WebView web;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Supa.uid() == null) {
            finish();
            return;
        }

        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        setContentView(web);

        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setAllowFileAccess(true);
        ws.setAllowContentAccess(false);
        ws.setAllowFileAccessFromFileURLs(false);
        ws.setAllowUniversalAccessFromFileURLs(false);

        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                pushProfile();
            }
        });
        web.addJavascriptInterface(new Bridge(), "AndroidInterface");
        web.loadUrl(PAGE);
    }

    /** লগইন করা অ্যাকাউন্টের নাম ও ইউজারনেম পেজে বসায়। */
    private void pushProfile() {
        Supa.Acct me = Supa.currentAccount();
        if (me == null) return;
        String js = "if(window.setProfile)setProfile(" + JSONObject.quote(me.name)
                + "," + JSONObject.quote(me.username) + ");";
        web.evaluateJavascript(js, null);
    }

    /** পেজের JavaScript থেকে অ্যাপের ফাংশন ডাকার সেতু (window.AndroidInterface)। */
    private class Bridge {
        @JavascriptInterface
        public void goBack() {
            runOnUiThread(SettingsActivity.this::finish);
        }

        @JavascriptInterface
        public void openBlueConnection() {
            runOnUiThread(() ->
                    startActivity(new Intent(SettingsActivity.this, BlueConnectionActivity.class)));
        }

        // পরের ধাপে রিংটোন সিলেকশনের জন্য জায়গা রাখা আছে
        @JavascriptInterface
        public void setSystemRingtone(String name) {
        }
    }

    @Override
    public void onBackPressed() {
        // আগে পেজের খোলা পপআপ বন্ধ করে; কিছু খোলা না থাকলে Settings বন্ধ হয়
        web.evaluateJavascript("(window.handleNativeBack&&handleNativeBack())?'1':'0'", value -> {
            if (!"\"1\"".equals(value)) finish();
        });
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.removeJavascriptInterface("AndroidInterface");
            web.destroy();
        }
        super.onDestroy();
    }
}
