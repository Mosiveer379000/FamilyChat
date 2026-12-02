package com.familychat.app;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

public final class CallSignaling {
    public static final class Signal {
        public long id;
        public String callId = "", from = "", kind = "", payload = "";
        public boolean video;
        long received;
    }

    public interface Listener {
        void onSignal(Signal s);
        void onSendError(String error);
    }
    private static final long IDLE_MS = 1500;
    private static final long CALL_MS = 500;
    private static final long BACKLOG_MS = 60_000;

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final Map<String, List<Signal>> BACKLOG = new HashMap<>();
    private static final List<JSONObject> OUT = new ArrayList<>();
    private static Context app;
    private static boolean running = false, pollBusy = false, wantStop = false, sending = false;
    private static String activeCallId;
    private static Listener listener;
    private static Signal pendingOffer;
    private static final Runnable LOOP = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            poll();
            H.postDelayed(this, activeCallId != null ? CALL_MS : IDLE_MS);
        }
    };

    private CallSignaling() {
    }

    public static void start(Context c) {
        app = c.getApplicationContext();
        wantStop = false;
        if (running) return;
        running = true;
        H.post(LOOP);
    }
    public static void stop() {
        if (activeCallId != null) {
            wantStop = true;
            return;
        }
        running = false;
        H.removeCallbacks(LOOP);
    }
    public static boolean isBusy() {
        return activeCallId != null;
    }
    public static boolean begin(String callId) {
        if (activeCallId != null) return false;
        activeCallId = callId;
        return true;
    }

    public static Signal pendingOffer(String callId) {
        return pendingOffer != null && pendingOffer.callId.equals(callId) ? pendingOffer : null;
    }

    public static void attach(String callId, Listener l) {
        listener = l;
        List<Signal> early = BACKLOG.remove(callId);
        if (early == null) return;
        Collections.sort(early, BY_ID);
        for (Signal s : early) {
            if (listener == null) break;
            listener.onSignal(s);
        }
    }

    public static void finish() {
        if (activeCallId != null) BACKLOG.remove(activeCallId);
        activeCallId = null;
        listener = null;
        pendingOffer = null;
        if (wantStop) {
            running = false;
            H.removeCallbacks(LOOP);
        }
    }
    public static void send(String to, String callId, String kind, boolean video, String payload) {
        try {
            OUT.add(new JSONObject().put("call_id", callId).put("to_id", to).put("kind", kind)
                    .put("video", video).put("payload", payload == null ? "" : payload));
        } catch (Exception ignored) {
            return;
        }
        flush();
    }

    private static void flush() {
        if (sending || OUT.isEmpty()) return;
        sending = true;
        JSONArray rows = new JSONArray();
        for (JSONObject o : OUT) rows.put(o);
        OUT.clear();
        try {
            Supa.rpc("send_call_signals", new JSONObject().put("p_rows", rows), (r, err) -> {
                sending = false;
                if (err != null && listener != null) listener.onSendError(err);
                flush();
            });
        } catch (Exception e) {
            sending = false;
        }
    }

    // ==================== আনা ====================
    private static final Comparator<Signal> BY_ID = (a, b) -> Long.compare(a.id, b.id);

    private static void poll() {
        if (Supa.uid() == null || pollBusy) return;
        pollBusy = true;
        Supa.rpc("take_call_signals", null, (arr, err) -> {
            pollBusy = false;
            if (err != null || arr == null || arr.length() == 0) return;
            List<Signal> list = new ArrayList<>();
            long now = System.currentTimeMillis();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null || !o.has("call_id")) continue;
                Signal s = new Signal();
                s.id = o.optLong("id");
                s.callId = o.optString("call_id");
                s.from = o.optString("from_id");
                s.kind = o.optString("kind");
                s.payload = o.isNull("payload") ? "" : o.optString("payload");
                s.video = o.optBoolean("video", false);
                s.received = now;
                list.add(s);
            }
            Collections.sort(list, BY_ID);
            for (Signal s : list) handle(s);
        });
    }

    private static void handle(Signal s) {
        purgeBacklog();

        if ("offer".equals(s.kind)) {
            // ব্যস্ত থাকলে কলারকে জানাই
            if (activeCallId != null) {
                send(s.from, s.callId, "busy", s.video, "");
                return;
            }
            // offer পৌঁছানোর আগেই কলার কেটে দিয়েছে
            List<Signal> early = BACKLOG.get(s.callId);
            if (early != null) {
                for (Signal e : early) {
                    if ("end".equals(e.kind)) {
                        BACKLOG.remove(s.callId);
                        return;
                    }
                }
            }
            if (app == null) return;
            pendingOffer = s;
            activeCallId = s.callId;
            Intent i = new Intent(app, CallActivity.class);
            i.putExtra("incoming", true);
            i.putExtra("call_id", s.callId);
            i.putExtra("uid", s.from);
            i.putExtra("video", s.video);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                app.startActivity(i);
            } catch (Exception e) {
                finish();
            }
            return;
        }

        if (listener != null && s.callId.equals(activeCallId)) {
            listener.onSignal(s);
            return;
        }
        List<Signal> l = BACKLOG.get(s.callId);
        if (l == null) {
            l = new ArrayList<>();
            BACKLOG.put(s.callId, l);
        }
        l.add(s);
    }

    private static void purgeBacklog() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, List<Signal>>> it = BACKLOG.entrySet().iterator();
        while (it.hasNext()) {
            List<Signal> l = it.next().getValue();
            if (l.isEmpty() || now - l.get(0).received > BACKLOG_MS) it.remove();
        }
    }
}
