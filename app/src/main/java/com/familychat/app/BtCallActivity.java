package com.familychat.app;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

/** ব্লুটুথ কলের স্ক্রিন (অডিও/ভিডিও, বের হওয়া ও আসা কল)। আসল কাজ BtCall-এ। */
public class BtCallActivity extends AppCompatActivity implements BtCall.Ui {

    private static final int REQ_DIAL = 81, REQ_ACCEPT = 82;

    private ImageView remote, local;
    private TextView nameTv, statusTv;
    private LinearLayout activeRow, incomingRow;
    private TextView muteBtn, speakerBtn;
    private final Handler tick = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updateStatus();
            tick.postDelayed(this, 1000);
        }
    };

    private String uid, name;
    private boolean wantVideo, dial;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);

        uid = getIntent().getStringExtra("uid");
        name = getIntent().getStringExtra("name");
        wantVideo = getIntent().getBooleanExtra("video", false);
        dial = getIntent().getBooleanExtra("dial", false);

        buildUi();
        BtCall.addUi(this);

        if (BtCall.state() == BtCall.IDLE) {
            if (!dial || uid == null) {
                finish();
                return;
            }
            if (hasPerms(wantVideo)) doDial();
            else requestPermissions(perms(wantVideo), REQ_DIAL);
        }
        if (BtCall.state() != BtCall.IDLE) onState(BtCall.state());
    }

    private void doDial() {
        if (!BtCall.dial(this, uid, name, wantVideo)) {
            Toast.makeText(this, "ব্লুটুথ লিংক নেই বা আরেকটা কল চলছে", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        remote = new ImageView(this);
        remote.setScaleType(ImageView.ScaleType.CENTER_CROP);
        root.addView(remote, new FrameLayout.LayoutParams(-1, -1));

        local = new ImageView(this);
        local.setScaleType(ImageView.ScaleType.CENTER_CROP);
        local.setVisibility(View.GONE);
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(dp(96), dp(128), Gravity.TOP | Gravity.END);
        llp.setMargins(0, dp(40), dp(14), 0);
        root.addView(local, llp);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setGravity(Gravity.CENTER_HORIZONTAL);
        top.setPadding(dp(20), dp(60), dp(20), 0);
        TextView lab = UiKit.text(this, "BLUETOOTH CALL", 12, 0xFF0A84FF, false);
        nameTv = UiKit.text(this, name == null ? "" : name, 24, Color.WHITE, true);
        nameTv.setPadding(0, dp(10), 0, dp(4));
        statusTv = UiKit.text(this, "", 14, 0xFF32D74B, false);
        top.addView(lab);
        top.addView(nameTv);
        top.addView(statusTv);
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        bottom.setPadding(0, 0, 0, dp(50));

        activeRow = new LinearLayout(this);
        activeRow.setGravity(Gravity.CENTER);
        muteBtn = round("🎤", 0xFF2C2C2E, v -> {
            BtCall.setMuted(!BtCall.isMuted());
            updateButtons();
        });
        TextView end = round("✖", 0xFFFF3B30, v -> BtCall.end(true));
        speakerBtn = round("🔊", 0xFF2C2C2E, v -> {
            BtCall.setSpeaker(!BtCall.isSpeaker());
            updateButtons();
        });
        activeRow.addView(muteBtn);
        activeRow.addView(end);
        activeRow.addView(speakerBtn);
        bottom.addView(activeRow);

        incomingRow = new LinearLayout(this);
        incomingRow.setGravity(Gravity.CENTER);
        incomingRow.addView(round("✖", 0xFFFF3B30, v -> BtCall.end(true)));
        incomingRow.addView(round("📞", 0xFF32D74B, v -> {
            if (hasPerms(BtCall.isVideo())) BtCall.accept();
            else requestPermissions(perms(BtCall.isVideo()), REQ_ACCEPT);
        }));
        bottom.addView(incomingRow);

        root.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        setContentView(root);
    }

    private TextView round(String glyph, int color, View.OnClickListener l) {
        TextView t = UiKit.text(this, glyph, 24, Color.WHITE, false);
        t.setGravity(Gravity.CENTER);
        t.setBackground(UiKit.round(this, color, 32));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(64), dp(64));
        lp.setMargins(dp(14), 0, dp(14), 0);
        t.setLayoutParams(lp);
        t.setOnClickListener(l);
        return t;
    }

    // ---------- BtCall.Ui ----------
    @Override
    public void onState(int s) {
        if (s == BtCall.IDLE) {
            Toast.makeText(this, "কল শেষ", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        if (BtCall.peerName().length() > 0) nameTv.setText(BtCall.peerName());
        incomingRow.setVisibility(s == BtCall.INCOMING ? View.VISIBLE : View.GONE);
        activeRow.setVisibility(s == BtCall.INCOMING ? View.GONE : View.VISIBLE);
        local.setVisibility(s == BtCall.ACTIVE && BtCall.isVideo() ? View.VISIBLE : View.GONE);
        updateButtons();
        updateStatus();
    }

    @Override
    public void onRemoteFrame(Bitmap b) {
        remote.setImageBitmap(b);
    }

    @Override
    public void onLocalFrame(Bitmap b) {
        local.setImageBitmap(b);
    }

    private void updateStatus() {
        int s = BtCall.state();
        if (s == BtCall.OUTGOING) statusTv.setText("Calling via Bluetooth...");
        else if (s == BtCall.INCOMING) statusTv.setText(BtCall.isVideo() ? "Incoming video call" : "Incoming audio call");
        else if (s == BtCall.ACTIVE) {
            long sec = (System.currentTimeMillis() - BtCall.startedAt()) / 1000;
            statusTv.setText(String.format("Connected • %02d:%02d", sec / 60, sec % 60));
        }
    }

    private void updateButtons() {
        muteBtn.setBackground(UiKit.round(this, BtCall.isMuted() ? 0xFFFFFFFF : 0xFF2C2C2E, 32));
        muteBtn.setAlpha(BtCall.isMuted() ? 0.85f : 1f);
        speakerBtn.setBackground(UiKit.round(this, BtCall.isSpeaker() ? 0xFF0A84FF : 0xFF2C2C2E, 32));
    }

    // ---------- অনুমতি ----------
    private String[] perms(boolean video) {
        return video ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA}
                : new String[]{Manifest.permission.RECORD_AUDIO};
    }

    private boolean hasPerms(boolean video) {
        for (String p : perms(video)) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        boolean audioOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
        if (!audioOk) {
            Toast.makeText(this, "কলের জন্য মাইক্রোফোনের অনুমতি লাগবে", Toast.LENGTH_LONG).show();
            if (code == REQ_DIAL) finish();
            else BtCall.end(true);
            return;
        }
        if (code == REQ_DIAL) doDial();
        else if (code == REQ_ACCEPT) BtCall.accept();   // ক্যামেরা না দিলে শুধু আওয়াজ যাবে
    }

    @Override
    protected void onResume() {
        super.onResume();
        tick.post(ticker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        tick.removeCallbacks(ticker);
    }

    @Override
    public void onBackPressed() {
        moveTaskToBack(true);   // কল চলতে থাকে; কাটতে লাল বোতাম
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        BtCall.removeUi(this);
    }

    private int dp(float v) {
        return UiKit.dp(this, v);
    }
}
