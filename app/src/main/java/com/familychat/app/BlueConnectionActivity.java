package com.familychat.app;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;

import java.util.List;

/**
 * Settings > Blue-Connection (HTML ডিজাইনের মতো):
 *  - "Bluetooth Discovery" কার্ড + অন/অফ সুইচ
 *  - চালু হলে "NEARBY ACTIVE USERS" তালিকা, ↻ Scan
 *  - প্রতিটি ইউজারের পাশে চ্যাট / অডিও কল / ভিডিও কল বোতাম
 */
public class BlueConnectionActivity extends AppCompatActivity implements BlueConnection.Listener {

    private static final int REQ_PERM = 71, REQ_ENABLE = 72, REQ_VISIBLE = 73;
    private static final int BLUE = 0xFF0A84FF, GREEN = 0xFF32D74B;

    private SwitchCompat sw;
    private boolean binding = false;
    private boolean autoTried = false, askedPerm = false;
    private TextView badge, hint, scanBtn, status, empty;
    private LinearLayout card2, listBox, section;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Supa.uid() == null) {
            finish();
            return;
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);

        // ---------- হেডার ----------
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(18), dp(16), dp(18), dp(10));
        TextView back = UiKit.text(this, "←", 26, Color.WHITE, false);
        back.setPadding(0, 0, dp(18), 0);
        back.setOnClickListener(v -> finish());
        head.addView(back);
        ImageView ic = new ImageView(this);
        ic.setImageResource(R.drawable.blue_connection);
        head.addView(ic, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView title = UiKit.text(this, "Blue-Connection", 20, Color.WHITE, true);
        title.setPadding(dp(8), 0, 0, 0);
        head.addView(title);
        root.addView(head);

        ScrollView sc = new ScrollView(this);
        root.addView(sc, new LinearLayout.LayoutParams(-1, 0, 1f));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(6), dp(16), dp(30));
        sc.addView(body);

        // ---------- Bluetooth Discovery কার্ড ----------
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(strokeRound(0xFF121214, 0xFF262629, 12));
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(UiKit.text(this, "Bluetooth Discovery", 15, Color.WHITE, true));
        badge = UiKit.text(this, "", 12, GREEN, false);
        hint = UiKit.text(this, "Turn on to connect with nearby Family Chat users", 12, 0xFF8E8E93, false);
        hint.setOnClickListener(v -> fixProblem());
        left.addView(badge);
        left.addView(hint);
        card.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));
        sw = new SwitchCompat(this);
        sw.setOnCheckedChangeListener((v, on) -> {
            if (!binding) onToggle(on);
        });
        card.addView(sw);
        body.addView(card);

        // ---------- দৃশ্যমান হওয়া / পেয়ার ----------
        card2 = new LinearLayout(this);
        card2.setOrientation(LinearLayout.HORIZONTAL);
        card2.setPadding(0, dp(12), 0, 0);
        TextView vis = pill("Make me visible (5 min)");
        vis.setOnClickListener(v -> makeVisible());
        TextView pair = pill("Pair a device");
        pair.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        card2.addView(vis);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginStart(dp(8));
        card2.addView(pair, lp);
        body.addView(card2);

        // ---------- কাছের ইউজার ----------
        section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(0, dp(18), 0, 0);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView st = UiKit.text(this, "NEARBY ACTIVE USERS", 13, 0xFF9A9A9A, true);
        row.addView(st, new LinearLayout.LayoutParams(0, -2, 1f));
        scanBtn = UiKit.text(this, "↻ Scan", 13, 0xFF2D88FF, false);
        scanBtn.setPadding(dp(8), dp(6), 0, dp(6));
        scanBtn.setOnClickListener(v -> startScan());
        row.addView(scanBtn);
        section.addView(row);
        status = UiKit.text(this, "", 12, 0xFF8E8E93, false);
        section.addView(status);
        empty = UiKit.text(this, "কাছে এখনো কেউ যুক্ত নেই। বন্ধুর ফোনেও Blue-Connection চালু করান, "
                + "দুজনেই \"Make me visible\" চাপুন, তারপর Scan করুন।", 13, 0xFF8E8E93, false);
        empty.setPadding(0, dp(10), 0, dp(10));
        section.addView(empty);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, dp(8), 0, 0);
        section.addView(listBox);
        body.addView(section);
    }

    @Override
    protected void onResume() {
        super.onResume();
        BlueConnection.addListener(this);
        BlueConnection.ensure();
        render();
        // সুইচ আগে থেকেই ON কিন্তু সার্ভিস চলছে না (অনুমতি/ব্লুটুথ বন্ধ) — একবার নিজে থেকে ঠিক করার চেষ্টা
        if (!autoTried && BlueConnection.isEnabled() && !BlueConnection.isActive()) {
            autoTried = true;
            onToggle(true);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        BlueConnection.removeListener(this);
    }

    @Override
    public void onChanged() {
        render();
    }

    // ================== অন/অফ ==================
    private void onToggle(boolean on) {
        if (!on) {
            BlueConnection.setEnabled(false);
            toast("Blue-Connection turned Off");
            render();
            return;
        }
        BluetoothAdapter ad = BlueConnection.adapter();
        if (ad == null) {
            toast("এই ফোনে ব্লুটুথ নেই");
            render();
            return;
        }
        if (!BlueConnection.hasPermissions(this)) {
            askedPerm = true;
            requestPermissions(BlueConnection.requiredPermissions(this), REQ_PERM);
            return;
        }
        if (!ad.isEnabled()) {
            try {
                startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE);
            } catch (Exception e) {
                toast("ব্লুটুথ চালু করা যাচ্ছে না");
                render();
            }
            return;
        }
        turnOn();
    }

    /** "চালু আছে কিন্তু চলছে না" লেখায় ট্যাপ করলে কারণ অনুযায়ী ঠিক করে */
    private void fixProblem() {
        String r = BlueConnection.inactiveReason(this);
        if (BlueConnection.R_NO_PERM.equals(r) && askedPerm) {
            // আগেই চাওয়া হয়েছে, তবু নেই = "আর দেখাবেন না" চাপা হয়েছে → অ্যাপ সেটিংসে যেতে হবে
            toast("Permissions > Nearby devices ও Location চালু করুন");
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null)));
            } catch (Exception e) {
                toast("সেটিংস খোলা যাচ্ছে না");
            }
            return;
        }
        onToggle(true);
    }

    private void turnOn() {
        BlueConnection.setEnabled(true);
        toast("Blue-Connection turned On");
        render();
        startScan();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code != REQ_PERM) return;
        if (BlueConnection.hasPermissions(this)) onToggle(true);
        else {
            toast("Blue-Connection চালাতে ব্লুটুথ ও লোকেশন অনুমতি লাগবে");
            render();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_ENABLE) {
            if (res == Activity.RESULT_OK) turnOn();
            else {
                toast("ব্লুটুথ চালু না করলে Blue-Connection চলবে না");
                render();
            }
        }
    }

    private void makeVisible() {
        if (!BlueConnection.isActive()) {
            toast("আগে Blue-Connection চালু করুন");
            return;
        }
        Intent i = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
        i.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300);
        try {
            startActivityForResult(i, REQ_VISIBLE);
        } catch (Exception e) {
            toast("দৃশ্যমান করা যাচ্ছে না");
        }
    }

    private void startScan() {
        if (!BlueConnection.isActive()) {
            toast("আগে Blue-Connection চালু করুন");
            return;
        }
        toast("Scanning for active Family Chat Bluetooth users...");
        BlueConnection.scan();
    }

    // ================== আঁকা ==================
    private void render() {
        boolean on = BlueConnection.isEnabled();
        boolean active = BlueConnection.isActive();
        binding = true;
        sw.setChecked(on);
        binding = false;

        Supa.Acct me = Supa.currentAccount();
        String handle = me == null || me.username.isEmpty() ? "" : " (@" + me.username + ")";
        badge.setText(on && active ? "● Active on Bluetooth" + handle : "");
        badge.setVisibility(on && active ? View.VISIBLE : View.GONE);
        hint.setVisibility(on && active ? View.GONE : View.VISIBLE);
        String why = BlueConnection.inactiveReason(this);
        String msg;
        if (!on || active) msg = "Turn on to connect with nearby Family Chat users";
        else if (BlueConnection.R_NO_ADAPTER.equals(why)) msg = "এই ফোনে ব্লুটুথ নেই";
        else if (BlueConnection.R_NO_PERM.equals(why))
            msg = "Nearby devices / Location অনুমতি নেই — এখানে ট্যাপ করে অনুমতি দিন";
        else if (BlueConnection.R_BT_OFF.equals(why))
            msg = "ফোনের Bluetooth বন্ধ — এখানে ট্যাপ করে চালু করুন";
        else msg = "ব্লুটুথ সার্ভিস চালু হয়নি — এখানে ট্যাপ করে আবার চেষ্টা করুন";
        hint.setText(msg);
        hint.setClickable(on && !active);

        section.setVisibility(on && active ? View.VISIBLE : View.GONE);
        card2.setVisibility(on && active ? View.VISIBLE : View.GONE);
        scanBtn.setEnabled(!BlueConnection.isScanning());
        scanBtn.setAlpha(BlueConnection.isScanning() ? 0.4f : 1f);
        status.setText(BlueConnection.isScanning() ? "Scanning…" : "");

        listBox.removeAllViews();
        List<BlueConnection.Peer> ps = BlueConnection.peers();
        empty.setVisibility(ps.isEmpty() && !BlueConnection.isScanning() ? View.VISIBLE : View.GONE);
        for (BlueConnection.Peer p : ps) listBox.addView(peerCard(p));
    }

    private View peerCard(final BlueConnection.Peer p) {
        LinearLayout c = new LinearLayout(this);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        c.setBackground(strokeRound(0xFF111113, 0xFF232326, 12));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.bottomMargin = dp(10);
        c.setLayoutParams(clp);

        // অবতার (নেট না থাকলে নামের প্রথম অক্ষর) + নীল ডট
        FrameLayout av = new FrameLayout(this);
        TextView letter = UiKit.text(this, p.label().substring(0, 1).toUpperCase(), 18, Color.WHITE, true);
        letter.setGravity(Gravity.CENTER);
        letter.setBackground(UiKit.round(this, 0xFF2C2C2E, 22));
        av.addView(letter, new FrameLayout.LayoutParams(dp(44), dp(44)));
        ImageView iv = new ImageView(this);
        av.addView(iv, new FrameLayout.LayoutParams(dp(44), dp(44)));
        AvatarLoader.load(iv, p.uid);
        View dot = new View(this);
        dot.setBackground(strokeRound(BLUE, 0xFF111113, 7));
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.BOTTOM | Gravity.END);
        av.addView(dot, dlp);
        c.addView(av, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, -2, 1f);
        ilp.setMarginStart(dp(12));
        TextView un = UiKit.text(this, p.username.isEmpty() ? p.label() : "@" + p.username, 15, Color.WHITE, true);
        un.setSingleLine(true);
        info.addView(un);
        if (!p.name.isEmpty()) info.addView(UiKit.text(this, p.name, 12, 0xFFB0B0B5, false));
        TextView dev = UiKit.text(this, (p.device.isEmpty() ? "Device" : p.device) + " • Bluetooth Active",
                10, 0xFF6A6A70, false);
        dev.setSingleLine(true);
        info.addView(dev);
        c.addView(info, ilp);

        c.addView(circleBtn("💬", v -> openChat(p)));
        c.addView(circleBtn("📞", v -> call(p, false)));
        c.addView(circleBtn("🎥", v -> call(p, true)));
        return c;
    }

    private void call(BlueConnection.Peer p, boolean video) {
        Intent i = new Intent(this, BtCallActivity.class);
        i.putExtra("uid", p.uid).putExtra("name", p.label()).putExtra("video", video).putExtra("dial", true);
        startActivity(i);
    }

    private void openChat(BlueConnection.Peer p) {
        Intent i = new Intent(this, ChatActivity.class);
        i.putExtra("uid", p.uid);
        i.putExtra("name", p.label());
        startActivity(i);
    }

    // ================== ছোট সহায়ক ==================
    private TextView circleBtn(String glyph, View.OnClickListener l) {
        TextView t = UiKit.text(this, glyph, 15, Color.WHITE, false);
        t.setGravity(Gravity.CENTER);
        t.setBackground(UiKit.round(this, 0xFF222226, 17));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(34), dp(34));
        lp.setMarginStart(dp(6));
        t.setLayoutParams(lp);
        t.setOnClickListener(l);
        return t;
    }

    private TextView pill(String label) {
        TextView t = UiKit.text(this, label, 12, 0xFF2D88FF, false);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        t.setBackground(strokeRound(0xFF121214, 0xFF262629, 16));
        return t;
    }

    private GradientDrawable strokeRound(int fill, int stroke, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(r));
        g.setStroke(dp(1), stroke);
        return g;
    }

    private int dp(float v) {
        return UiKit.dp(this, v);
    }

    private void toast(String m) {
        Toast.makeText(this, m, Toast.LENGTH_SHORT).show();
    }
}
