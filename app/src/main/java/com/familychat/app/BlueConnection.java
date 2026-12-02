package com.familychat.app;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Blue-Connection: ইন্টারনেট ছাড়া কাছের Family Chat ব্যবহারকারীর সাথে ব্লুটুথে চ্যাট।
 *
 *  - চালু থাকলে এই ফোন ব্লুটুথে "Family Chat" সার্ভিস খুলে রাখে (RFCOMM, ইনসিকিউর = পেয়ারিং/পিন লাগে না;
 *    নিরাপত্তা আসে BtLink-এর নিজস্ব ECDH + AES-GCM থেকে)।
 *  - Scan: কাছের ডিভাইস খুঁজে প্রতিটিতে সংযোগের চেষ্টা; Family Chat চালু থাকলে HELLO মেলে, তাকে তালিকায় দেখায়।
 *  - মেসেজ/ছবি/ভিডিও/ভয়েস সরাসরি ব্লুটুথে যায়। গ্রহীতার ফোনে ChatStore-এ বসে (আগের চ্যাট স্ক্রিনেই দেখা যায়)
 *    এবং ফাইল ফাইল ম্যানেজারে সেভ হয় (Pictures/Movies/Music -> FamilyChat)।
 *  - নেট ফিরলে কিছুই আলাদা করে করতে হয় না: ChatActivity ব্লুটুথ-লিংক না থাকলে আগের মতো সার্ভারের পথেই পাঠায়।
 *
 * Step 2-তে কল (T_CALL/T_AUDIO/T_VIDEO) এই লিংকের উপর বসবে।
 */
final class BlueConnection implements BtLink.Listener {

    static final UUID APP_UUID = UUID.fromString("7d0f6b1c-3c5a-4f0e-9a52-6fa1b7c2e4d1");

    private static final String PREFS = "bt_conn";
    private static final long MAX_FILE = 25L * 1024 * 1024;
    private static final int CHUNK = 16 * 1024;
    private static final int MAX_TEXT = 5000;
    private static final long SKIP_MS = 45_000;

    /** UI-র জন্য একজন কাছের ব্যবহারকারীর তথ্য */
    static final class Peer {
        String uid = "", name = "", username = "", device = "", address = "";

        String label() {
            if (!name.isEmpty()) return name;
            if (!username.isEmpty()) return username;
            return "Family Chat user";
        }
    }

    interface Listener {
        /** তালিকা বা স্ক্যানের অবস্থা বদলেছে (মেইন থ্রেডে ডাকা হয়) */
        void onChanged();
    }

    private static final BlueConnection I = new BlueConnection();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newCachedThreadPool();
    private static final Map<String, BtLink> PEERS = new ConcurrentHashMap<>();
    private static final Set<BtLink> LINKS = Collections.newSetFromMap(new ConcurrentHashMap<BtLink, Boolean>());
    private static final Map<String, Long> SKIP = new ConcurrentHashMap<>();
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private static Context app;
    private static volatile boolean running = false;
    private static volatile boolean scanning = false;
    private static volatile String runUid = null;
    private static volatile BluetoothServerSocket server = null;
    private static boolean serviceUp = false;

    private BlueConnection() {
    }

    // ======================= চালু/বন্ধ =======================
    static void init(Context c) {
        if (app != null) return;
        app = c.getApplicationContext();
        app.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent i) {
                ensure();
                fire();
            }
        }, new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED));
        // নেট ফিরলেই অপেক্ষায় থাকা মেসেজ সার্ভারে যাবে
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) cm.registerDefaultNetworkCallback(new android.net.ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(android.net.Network n) {
                    Outbox.flush(app);
                }
            });
        } catch (Throwable ignored) {
        }
        ensure();
    }

    private static SharedPreferences sp() {
        return app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** এই অ্যাকাউন্টে Blue-Connection চালু করা আছে কি */
    static boolean isEnabled() {
        String uid = Supa.uid();
        return app != null && uid != null && sp().getBoolean("on_" + uid, false);
    }

    static void setEnabled(boolean on) {
        String uid = Supa.uid();
        if (app == null || uid == null) return;
        sp().edit().putBoolean("on_" + uid, on).apply();
        ensure();
        fire();
    }

    /** ব্লুটুথ সার্ভিস সত্যি চলছে কি (চালু + অনুমতি + ব্লুটুথ অন) */
    static boolean isActive() {
        return running;
    }

    /** চালু করা আছে কিন্তু সার্ভিস চলছে না — কেন? (UI-তে কারণ দেখাতে) */
    static final String R_NONE = "", R_NO_ADAPTER = "no_adapter", R_NO_PERM = "no_perm",
            R_BT_OFF = "bt_off", R_FAILED = "failed";

    static String inactiveReason(Context c) {
        if (running) return R_NONE;
        BluetoothAdapter ad = adapter();
        if (ad == null) return R_NO_ADAPTER;
        if (!hasPermissions(c)) return R_NO_PERM;
        if (!isOn(ad)) return R_BT_OFF;
        return R_FAILED;
    }

    private static int retries = 0;

    static BluetoothAdapter adapter() {
        try {
            return BluetoothAdapter.getDefaultAdapter();
        } catch (Throwable e) {
            return null;
        }
    }

    static String[] requiredPermissions(Context c) {
        List<String> l = new ArrayList<>();
        l.add(Manifest.permission.ACCESS_FINE_LOCATION);   // স্ক্যানের জন্য
        if (Build.VERSION.SDK_INT >= 31 && c.getApplicationInfo().targetSdkVersion >= 31) {
            l.add("android.permission.BLUETOOTH_SCAN");
            l.add("android.permission.BLUETOOTH_CONNECT");
            l.add("android.permission.BLUETOOTH_ADVERTISE");
        }
        return l.toArray(new String[0]);
    }

    static boolean hasPermissions(Context c) {
        for (String p : requiredPermissions(c)) {
            if (ContextCompat.checkSelfPermission(c, p) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    /** অবস্থা মিলিয়ে নেয়: চালু থাকা দরকার হলে সার্ভার খোলে, নইলে বন্ধ করে। যতবার খুশি ডাকা যায় */
    static synchronized void ensure() {
        if (app == null) return;
        String uid = Supa.uid();
        BluetoothAdapter ad = adapter();
        boolean want = uid != null && isEnabled() && ad != null && hasPermissions(app) && isOn(ad);
        if (!want) {
            if (running) stop();
            syncService(false);
            return;
        }
        syncService(true);
        if (running && uid.equals(runUid)) return;
        if (running) stop();
        startServer(uid);
    }

    private static boolean isOn(BluetoothAdapter ad) {
        try {
            return ad.isEnabled();
        } catch (Throwable e) {
            return false;
        }
    }

    private static void syncService(boolean up) {
        if (up == serviceUp) return;
        try {
            Intent i = new Intent(app, BlueConnectionService.class);
            if (up) {
                if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i);
                else app.startService(i);
            } else {
                app.stopService(i);
            }
            serviceUp = up;
        } catch (Throwable ignored) {
            // ব্যাকগ্রাউন্ড থেকে ফোরগ্রাউন্ড সার্ভিস শুরু নিষিদ্ধ হলে অ্যাপ খোলার সময় আবার চেষ্টা হবে
        }
    }

    private static void startServer(final String uid) {
        running = true;
        runUid = uid;
        Thread t = new Thread(() -> acceptLoop(uid), "bt-accept");
        t.setDaemon(true);
        t.start();
    }

    private static void acceptLoop(String uid) {
        BluetoothServerSocket ss = null;
        try {
            ss = adapter().listenUsingInsecureRfcommWithServiceRecord("FamilyChat", APP_UUID);
            server = ss;
            retries = 0;
            while (running && uid.equals(runUid)) {
                BluetoothSocket s = ss.accept();
                attach(s, false);
            }
        } catch (Throwable ignored) {
        } finally {
            try {
                if (ss != null) ss.close();
            } catch (Throwable ignored) {
            }
            boolean died = false;
            if (server == ss) {
                server = null;
                if (uid.equals(runUid)) {
                    running = false;
                    died = true;
                }
            }
            fire();
            // হঠাৎ বন্ধ হলে (যেমন ব্লুটুথ চালু হতে দেরি) নিজে থেকে আবার চেষ্টা — সর্বোচ্চ ৫ বার
            if (died && retries < 5) {
                retries++;
                MAIN.postDelayed(BlueConnection::ensure, 2000L * retries);
            }
        }
    }

    private static synchronized void stop() {
        running = false;
        runUid = null;
        scanning = false;
        try {
            if (server != null) server.close();
        } catch (Throwable ignored) {
        }
        server = null;
        for (BtLink l : new ArrayList<>(LINKS)) l.close();
        PEERS.clear();
    }

    private static void attach(BluetoothSocket s, boolean initiator) {
        BtLink l = new BtLink(s, initiator, I);
        LINKS.add(l);
        l.start();
    }

    // ======================= কাছের মানুষ খোঁজা =======================
    static boolean isScanning() {
        return scanning;
    }

    static List<Peer> peers() {
        List<Peer> out = new ArrayList<>();
        for (BtLink l : PEERS.values()) {
            if (!l.ready || l.closed) continue;
            Peer p = new Peer();
            p.uid = l.uid;
            p.name = l.name;
            p.username = l.username;
            p.device = l.peerDevice.isEmpty() ? l.deviceName : l.peerDevice;
            p.address = l.address;
            out.add(p);
        }
        Collections.sort(out, (a, b) -> a.label().compareToIgnoreCase(b.label()));
        return out;
    }

    /** এই ব্যক্তির চালু লিংক (কলের ফ্রেম পাঠাতে) */
    static BtLink linkOf(String uid) {
        BtLink l = uid == null ? null : PEERS.get(uid);
        return l != null && l.ready && !l.closed ? l : null;
    }

    static boolean isLinked(String uid) {
        BtLink l = uid == null ? null : PEERS.get(uid);
        return l != null && l.ready && !l.closed;
    }

    private static final class ScanJob extends BroadcastReceiver {
        final List<BluetoothDevice> found = new CopyOnWriteArrayList<>();
        final AtomicBoolean done = new AtomicBoolean(false);

        @Override
        public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (BluetoothDevice.ACTION_FOUND.equals(a)) {
                BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (d != null && !found.contains(d)) found.add(d);
            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(a)) {
                finish();
            }
        }

        void finish() {
            if (!done.compareAndSet(false, true)) return;
            try {
                app.unregisterReceiver(this);
            } catch (Throwable ignored) {
            }
            IO.execute(() -> connectPhase(found));
        }
    }

    /** কাছের ডিভাইস খোঁজে, তারপর প্রতিটিতে Family Chat আছে কি না দেখে সংযোগ করে */
    static synchronized void scan() {
        if (!running || scanning) return;
        BluetoothAdapter ad = adapter();
        if (ad == null || !isOn(ad)) return;
        scanning = true;
        SKIP.clear();
        fire();

        final ScanJob job = new ScanJob();
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothDevice.ACTION_FOUND);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        app.registerReceiver(job, f);

        boolean started = false;
        try {
            started = ad.startDiscovery();
        } catch (Throwable ignored) {
        }
        if (!started) job.finish();                 // শুধু আগে পেয়ার করা ডিভাইসগুলোতে চেষ্টা
        else MAIN.postDelayed(job::finish, 20_000); // নিরাপত্তার সময়সীমা
    }

    private static void connectPhase(List<BluetoothDevice> found) {
        BluetoothAdapter ad = adapter();
        try {
            if (ad != null) ad.cancelDiscovery();     // সংযোগের আগে ডিসকভারি বন্ধ না করলে ধীর/ব্যর্থ হয়
        } catch (Throwable ignored) {
        }
        List<BluetoothDevice> all = new ArrayList<>(found);
        try {
            if (ad != null) all.addAll(ad.getBondedDevices());
        } catch (Throwable ignored) {
        }
        Set<String> seen = new HashSet<>();
        long now = System.currentTimeMillis();
        for (BluetoothDevice d : all) {
            if (!running) break;
            String addr = d.getAddress();
            if (addr == null || !seen.add(addr)) continue;
            if (linkedByAddress(addr)) continue;
            Long until = SKIP.get(addr);
            if (until != null && until > now) continue;
            if (!plausible(d)) continue;
            tryConnect(d);
        }
        scanning = false;
        fire();
    }

    /** হেডফোন/স্পিকারে সংযোগ চেষ্টা করে সময় নষ্ট না করার ছোট ছাঁকনি */
    private static boolean plausible(BluetoothDevice d) {
        try {
            BluetoothClass bc = d.getBluetoothClass();
            if (bc == null) return true;
            int major = bc.getMajorDeviceClass();
            return major == BluetoothClass.Device.Major.PHONE
                    || major == BluetoothClass.Device.Major.COMPUTER
                    || major == BluetoothClass.Device.Major.UNCATEGORIZED;
        } catch (Throwable e) {
            return true;
        }
    }

    private static boolean linkedByAddress(String addr) {
        for (BtLink l : LINKS) {
            if (!l.closed && addr.equals(l.address)) return true;
        }
        return false;
    }

    private static void tryConnect(BluetoothDevice d) {
        BluetoothSocket s = null;
        try {
            s = d.createInsecureRfcommSocketToServiceRecord(APP_UUID);
            s.connect();
            attach(s, true);
        } catch (Throwable e) {
            try {
                if (s != null) s.close();
            } catch (Throwable ignored) {
            }
            SKIP.put(d.getAddress(), System.currentTimeMillis() + SKIP_MS);
        }
    }

    // ======================= লিংকের ঘটনা =======================
    @Override
    public void onReady(BtLink l) {
        String me = Supa.uid();
        if (me == null || l.uid.equals(me)) {
            l.close();
            return;
        }
        BtLink old = PEERS.get(l.uid);
        if (old != null && old != l && !old.closed) {
            // দুজনে একসাথে সংযোগ করলে দুটো লিংক হয়: একটাই রাখি, দুই ফোন একই সিদ্ধান্ত নেয়
            boolean preferInitiator = me.compareTo(l.uid) < 0;
            BtLink keep = old.initiator == l.initiator ? l : (old.initiator == preferInitiator ? old : l);
            if (keep == old) {
                l.close();
                return;
            }
            PEERS.put(l.uid, l);
            old.pending.clear();   // নতুন লিংক চালু হয়েছে, পুরোনোর অপেক্ষমাণ মেসেজ ব্যর্থ ধরো না
            old.close();
        } else {
            PEERS.put(l.uid, l);
        }
        fire();
        Outbox.flush(app);   // এই ব্যক্তির জন্য জমে থাকা মেসেজ এখনই ব্লুটুথে
    }

    @Override
    public void onClosed(BtLink l) {
        LINKS.remove(l);
        if (l.ready) PEERS.remove(l.uid, l);
        if (l.ready && !isLinked(l.uid)) BtCall.onLinkClosed(l.uid);   // কলের লিংক ভাঙলে কল শেষ
        for (Object o : l.incoming.values()) {
            if (o instanceof Incoming) ((Incoming) o).abort();
        }
        l.incoming.clear();

        // অপেক্ষমাণ মেসেজ মুছি না: outbox-এ থেকে যায়, লিংক ফিরলে বা নেট এলে নিজে নিজে যাবে
        l.pending.clear();
        fire();
    }

    @Override
    public void onFrame(BtLink l, int type, byte[] data) {
        try {
            switch (type) {
                case BtLink.T_MSG:
                    handleMsg(l, data);
                    break;
                case BtLink.T_CHUNK:
                    handleChunk(l, data);
                    break;
                case BtLink.T_ACK:
                    String ackId = new String(data, "UTF-8");
                    l.pending.remove(ackId);
                    ChatStore.of(app).unqueue(ackId);
                    ChatStore.notifyChanged();
                    break;
                case BtLink.T_CALL:
                    BtCall.onSignal(l.uid, data);
                    break;
                case BtLink.T_AUDIO:
                    BtCall.onAudio(l.uid, data);
                    break;
                case BtLink.T_VIDEO:
                    BtCall.onVideo(l.uid, data);
                    break;
                default:
                    break;
            }
        } catch (Throwable e) {
            l.close();
        }
    }

    // ======================= পাঠানো =======================
    /**
     * মেসেজটা ব্লুটুথ লিংক দিয়ে পাঠায় (ব্যাকগ্রাউন্ডে)। লিংক না থাকলে false: তখন চ্যাট আগের মতো সার্ভারে পাঠাবে।
     * মেসেজ আগে থেকেই ChatStore-এ রাখা থাকতে হবে। ফাইল থাকলে (ছবি/ভিডিও/ভয়েস) file দিন।
     */
    static boolean send(String toUid, final Message m, final File file) {
        final BtLink l = toUid == null ? null : PEERS.get(toUid);
        if (l == null || !l.ready || l.closed) return false;
        if (file != null && (!file.exists() || file.length() > MAX_FILE)) return false;
        if (l.pending.containsKey(m.id)) return true;   // এই লিংকে আগেই পাঠানো হয়েছে, ACK-এর অপেক্ষা
        final long size = file == null ? 0 : file.length();
        try {
            ChatStore.of(app).queue(m.id);   // ACK না আসা পর্যন্ত "অপেক্ষায়"; লিংক ভাঙলে পরে আবার যাবে
        } catch (Throwable ignored) {
        }
        l.pending.put(m.id, m);
        ChatStore.notifyChanged();
        IO.execute(() -> {
            try {
                JSONObject h = new JSONObject()
                        .put("id", m.id)
                        .put("type", m.type)
                        .put("text", m.text == null ? "" : m.text)
                        .put("dur", m.dur)
                        .put("time", m.time)
                        .put("size", size);
                l.send(BtLink.T_MSG, h.toString().getBytes("UTF-8"), 0);
                if (file == null) return;

                byte[] id = m.id.getBytes("US-ASCII");
                byte[] buf = new byte[CHUNK];
                try (FileInputStream in = new FileInputStream(file)) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (l.closed) return;
                        while (l.queued() > 48 && !l.closed) Thread.sleep(5);   // কিউ ফুলে না ওঠে
                        byte[] p = new byte[id.length + n];
                        System.arraycopy(id, 0, p, 0, id.length);
                        System.arraycopy(buf, 0, p, id.length, n);
                        l.send(BtLink.T_CHUNK, p, 1);
                    }
                }
            } catch (Throwable e) {
                l.close();
            }
        });
        return true;
    }

    // ======================= গ্রহণ =======================
    private static final class Incoming {
        Message m;
        String chatId, ext;
        File part;
        FileOutputStream fos;
        long size, got;

        void abort() {
            try {
                if (fos != null) fos.close();
            } catch (Throwable ignored) {
            }
            if (part != null) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        }
    }

    private static void handleMsg(BtLink l, byte[] data) throws Exception {
        String me = Supa.uid();
        if (me == null) return;
        JSONObject o = new JSONObject(new String(data, "UTF-8"));
        String id = o.optString("id", "");
        if (id.length() != 36) return;
        String type = o.optString("type", "text");
        if (!("text".equals(type) || "image".equals(type) || "voice".equals(type) || "video".equals(type))) return;

        ChatStore store = ChatStore.of(app);
        if (store.has(id)) {                       // আগেই পেয়েছি
            l.send(BtLink.T_ACK, id.getBytes("UTF-8"), 0);
            return;
        }

        Message m = new Message();
        m.id = id;
        m.senderId = l.uid;
        m.type = type;
        m.text = o.optString("text", "");
        if (m.text.length() > MAX_TEXT) m.text = m.text.substring(0, MAX_TEXT);
        m.dur = Math.max(0, o.optLong("dur", 0));
        m.time = System.currentTimeMillis();
        String chatId = DbPaths.chatId(me, l.uid);

        if ("text".equals(type)) {
            if (store.insert(m, chatId, l.uid, null)) arrived(me);
            l.send(BtLink.T_ACK, id.getBytes("UTF-8"), 0);
            return;
        }

        long size = o.optLong("size", 0);
        if (size <= 0 || size > MAX_FILE) return;
        Incoming in = new Incoming();
        in.m = m;
        in.chatId = chatId;
        in.ext = "image".equals(type) ? "jpg" : "video".equals(type) ? "mp4" : "m4a";
        in.size = size;
        in.part = MediaUtil.privateFile(app, id + ".part", in.ext);
        in.fos = new FileOutputStream(in.part);
        l.incoming.put(id, in);
    }

    private static void handleChunk(BtLink l, byte[] data) throws Exception {
        if (data.length <= 36) return;
        String id = new String(data, 0, 36, "US-ASCII");
        Object o = l.incoming.get(id);
        if (!(o instanceof Incoming)) return;
        Incoming in = (Incoming) o;
        int n = data.length - 36;
        if (in.got + n > in.size) {                // ঘোষণার চেয়ে বেশি ডেটা: বাতিল
            in.abort();
            l.incoming.remove(id);
            return;
        }
        in.fos.write(data, 36, n);
        in.got += n;
        if (in.got < in.size) return;

        // সম্পূর্ণ এসেছে
        in.fos.close();
        l.incoming.remove(id);
        String me = Supa.uid();
        if (me == null) {
            in.abort();
            return;
        }
        File f = MediaUtil.privateFile(app, id, in.ext);
        if (!in.part.renameTo(f)) {
            in.abort();
            return;
        }
        // ফোনের ফাইল ম্যানেজারে সেভ (Inbox-এর মতোই)
        if ("image".equals(in.m.type)) {
            byte[] b = MediaUtil.fileToBytes(f);
            if (b != null) MediaUtil.saveImage(app, b, "FamilyChat_" + id + ".jpg", false);
        } else if ("video".equals(in.m.type)) {
            MediaUtil.saveVideo(app, f, "FamilyChat_" + id + ".mp4", false);
        } else {
            MediaUtil.saveAudio(app, f, "FamilyChat_voice_" + id + ".m4a", false);
        }
        if (ChatStore.of(app).insert(in.m, in.chatId, l.uid, f.getAbsolutePath())) arrived(me);
        l.send(BtLink.T_ACK, id.getBytes("UTF-8"), 0);
    }

    private static void arrived(String me) {
        BadgeStore.add(app, me, 1);
        ChatStore.notifyChanged();
    }

    // ======================= শ্রোতা ও সহায়ক =======================
    static void addListener(Listener l) {
        LISTENERS.addIfAbsent(l);
    }

    static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    private static void fire() {
        MAIN.post(() -> {
            for (Listener l : LISTENERS) l.onChanged();
        });
    }

    private static void toast(final String msg) {
        MAIN.post(() -> Toast.makeText(app, msg, Toast.LENGTH_LONG).show());
    }
}
