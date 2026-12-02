package com.familychat.app;

import android.bluetooth.BluetoothSocket;
import android.os.Build;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * একজন কাছের ব্যবহারকারীর সাথে একটি ব্লুটুথ (RFCOMM) সংযোগ।
 *
 * ধাপ:
 *  ১) দুই পক্ষ নিজের ক্ষণস্থায়ী EC কী (secp256r1) বিনিময় করে -> ECDH -> AES-256 চাবি
 *  ২) এরপর প্রতিটি ফ্রেম AES-GCM দিয়ে এনক্রিপ্টেড (আনএনক্রিপ্টেড/ইনসিকিউর RFCOMM হলেও কেউ আড়ি পাততে পারবে না)
 *  ৩) HELLO ফ্রেমে নিজের uid/নাম/ইউজারনেম জানায়
 *
 * ফ্রেম: [int দৈর্ঘ্য][IV 12 বাইট][AES-GCM( [type 1 বাইট][ডেটা] )]
 * কল ও লাইভ অডিও/ভিডিওর জন্য (Step 2) T_CALL/T_AUDIO/T_VIDEO আগে থেকেই রাখা আছে:
 * ওগুলো prio 0 পায়, আর ফাইলের টুকরো (prio 1) তাদের পেছনে অপেক্ষা করে, তাই ফাইল পাঠানোর মধ্যেও কল আটকায় না।
 */
final class BtLink {

    static final int T_HELLO = 1;
    static final int T_MSG = 2;      // মেসেজের হেডার (JSON)
    static final int T_CHUNK = 3;    // ফাইলের টুকরো: [৩৬ বাইট মেসেজ id][বাইট]
    static final int T_ACK = 4;      // পৌঁছানোর নিশ্চিতকরণ: মেসেজ id
    static final int T_CALL = 10;    // কল সংকেত (Step 2)
    static final int T_AUDIO = 11;   // লাইভ অডিও (Step 2)
    static final int T_VIDEO = 12;   // লাইভ ভিডিও ফ্রেম (Step 2)

    private static final int MAX_FRAME = 1 << 20;
    private static final long HELLO_TIMEOUT_MS = 10_000;
    private static final SecureRandom RNG = new SecureRandom();

    interface Listener {
        /** HELLO মিলেছে: এখন থেকে uid/name ব্যবহার করা যাবে */
        void onReady(BtLink l);

        void onFrame(BtLink l, int type, byte[] data);

        void onClosed(BtLink l);
    }

    private static final class Out implements Comparable<Out> {
        final int prio;
        final long seq;
        final int type;
        final byte[] data;

        Out(int prio, long seq, int type, byte[] data) {
            this.prio = prio;
            this.seq = seq;
            this.type = type;
            this.data = data;
        }

        @Override
        public int compareTo(Out o) {
            if (prio != o.prio) return prio < o.prio ? -1 : 1;
            return seq < o.seq ? -1 : (seq == o.seq ? 0 : 1);
        }
    }

    final BluetoothSocket socket;
    final boolean initiator;
    final String address;
    final String deviceName;

    // HELLO থেকে
    volatile String uid = "";
    volatile String name = "";
    volatile String username = "";
    volatile String peerDevice = "";

    volatile boolean ready = false;
    volatile boolean closed = false;

    /** পাঠানো কিন্তু এখনো ACK না পাওয়া মেসেজ (সংযোগ ভাঙলে ব্যর্থ ধরা হয়) */
    final Map<String, Message> pending = new ConcurrentHashMap<>();
    /** গ্রহণ চলছে এমন ফাইল (id -> অবস্থা); BlueConnection ব্যবহার করে */
    final Map<String, Object> incoming = new ConcurrentHashMap<>();

    private final Listener lis;
    private final PriorityBlockingQueue<Out> q = new PriorityBlockingQueue<>();
    private final AtomicLong seq = new AtomicLong();
    private final AtomicBoolean closeNotified = new AtomicBoolean(false);
    private DataInputStream in;
    private DataOutputStream out;
    private SecretKeySpec key;

    BtLink(BluetoothSocket socket, boolean initiator, Listener lis) {
        this.socket = socket;
        this.initiator = initiator;
        this.lis = lis;
        String a = "", n = "";
        try {
            a = socket.getRemoteDevice().getAddress();
            n = socket.getRemoteDevice().getName();
        } catch (Throwable ignored) {
        }
        this.address = a == null ? "" : a;
        this.deviceName = n == null ? "" : n;
    }

    void start() {
        Thread t = new Thread(this::readerMain, "bt-link-reader");
        t.setDaemon(true);
        t.start();
    }

    /** prio 0 = আগে (কল/সংকেত/ছোট মেসেজ), prio 1 = ফাইলের টুকরো */
    void send(int type, byte[] data, int prio) {
        if (closed) return;
        q.add(new Out(prio, seq.incrementAndGet(), type, data == null ? new byte[0] : data));
    }

    /** কিউতে কতগুলো ফ্রেম অপেক্ষা করছে (ফাইল পাঠানোর গতি নিয়ন্ত্রণে লাগে) */
    int queued() {
        return q.size();
    }

    void close() {
        closed = true;
        q.add(new Out(-1, 0, -1, new byte[0]));   // লেখার থ্রেড জাগাও
        try {
            socket.close();
        } catch (Throwable ignored) {
        }
        if (closeNotified.compareAndSet(false, true)) lis.onClosed(this);
    }

    // ---------------------------------------------------------------
    private void readerMain() {
        try {
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 8192));
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 8192));
            handshake();

            Thread w = new Thread(this::writerMain, "bt-link-writer");
            w.setDaemon(true);
            w.start();

            Thread wd = new Thread(() -> {
                try {
                    Thread.sleep(HELLO_TIMEOUT_MS);
                } catch (InterruptedException ignored) {
                }
                if (!ready) close();
            }, "bt-link-watchdog");
            wd.setDaemon(true);
            wd.start();

            JSONObject h = new JSONObject();
            Supa.Acct me = Supa.currentAccount();
            h.put("uid", Supa.uid() == null ? "" : Supa.uid());
            h.put("name", me == null ? "" : me.name);
            h.put("username", me == null ? "" : me.username);
            h.put("device", Build.MODEL == null ? "" : Build.MODEL);
            h.put("v", 1);
            send(T_HELLO, h.toString().getBytes("UTF-8"), 0);

            while (!closed) {
                int len = in.readInt();
                if (len < 12 + 16 + 1 || len > MAX_FRAME) throw new IOException("bad frame");
                byte[] buf = new byte[len];
                in.readFully(buf);
                byte[] pt = decrypt(buf);
                if (pt.length < 1) throw new IOException("empty frame");
                int type = pt[0] & 0xff;
                byte[] data = Arrays.copyOfRange(pt, 1, pt.length);

                if (!ready) {
                    if (type != T_HELLO) throw new IOException("hello expected");
                    JSONObject o = new JSONObject(new String(data, "UTF-8"));
                    String u = o.optString("uid", "").trim();
                    if (u.isEmpty() || u.length() > 64) throw new IOException("bad uid");
                    uid = u;
                    name = clip(o.optString("name", ""), 60);
                    username = clip(o.optString("username", ""), 40);
                    peerDevice = clip(o.optString("device", ""), 40);
                    ready = true;
                    lis.onReady(this);
                } else if (type != T_HELLO) {
                    lis.onFrame(this, type, data);
                }
            }
        } catch (Throwable e) {
            // সংযোগ ভেঙেছে বা ভুল ডেটা: বন্ধ
        } finally {
            close();
        }
    }

    private void writerMain() {
        try {
            while (!closed) {
                Out o = q.take();
                if (o.type < 0) break;
                byte[] pt = new byte[1 + o.data.length];
                pt[0] = (byte) o.type;
                System.arraycopy(o.data, 0, pt, 1, o.data.length);
                byte[] enc = encrypt(pt);
                out.writeInt(enc.length);
                out.write(enc);
                if (q.isEmpty()) out.flush();
            }
        } catch (Throwable ignored) {
        } finally {
            close();
        }
    }

    // ---------------------------------------------------------------
    private void handshake() throws IOException, GeneralSecurityException {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair kp = kpg.generateKeyPair();
        byte[] mine = kp.getPublic().getEncoded();

        out.writeInt(mine.length);
        out.write(mine);
        out.flush();

        int n = in.readInt();
        if (n <= 0 || n > 512) throw new IOException("bad key");
        byte[] theirs = new byte[n];
        in.readFully(theirs);

        PublicKey pk = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(theirs));
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(kp.getPrivate());
        ka.doPhase(pk, true);
        byte[] secret = ka.generateSecret();

        // দুই পক্ষের কী একই ক্রমে মিশিয়ে হ্যাশ: দুজনের চাবি একই হবে
        byte[] a = mine, b = theirs;
        if (compare(a, b) > 0) {
            byte[] t = a;
            a = b;
            b = t;
        }
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        sha.update(secret);
        sha.update(a);
        sha.update(b);
        key = new SecretKeySpec(sha.digest(), "AES");
    }

    private static int compare(byte[] a, byte[] b) {
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) {
            int x = a[i] & 0xff, y = b[i] & 0xff;
            if (x != y) return x < y ? -1 : 1;
        }
        return Integer.compare(a.length, b.length);
    }

    private byte[] encrypt(byte[] pt) throws GeneralSecurityException {
        byte[] iv = new byte[12];
        RNG.nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
        byte[] ct = c.doFinal(pt);
        byte[] r = new byte[12 + ct.length];
        System.arraycopy(iv, 0, r, 0, 12);
        System.arraycopy(ct, 0, r, 12, ct.length);
        return r;
    }

    private byte[] decrypt(byte[] buf) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, buf, 0, 12));
        return c.doFinal(buf, 12, buf.length - 12);
    }

    private static String clip(String s, int max) {
        s = s == null ? "" : s.trim();
        return s.length() > max ? s.substring(0, max) : s;
    }
}
