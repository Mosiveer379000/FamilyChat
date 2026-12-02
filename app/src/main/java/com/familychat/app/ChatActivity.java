package com.familychat.app;

import android.Manifest;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class ChatActivity extends AppCompatActivity implements MessageAdapter.MediaHandler {

    private static final int REQ_PICK_IMAGE = 201;
    private static final int REQ_AUDIO_PERM = 202;
    private static final int REQ_CAMERA_PHOTO = 203;
    private static final int REQ_CAMERA_VIDEO = 204;
    private static final int REQ_CAMERA_PERM = 205;
    private static final int MAX_BYTES = 15 * 1024 * 1024; // একটি ছবি/ভয়েসের সর্বোচ্চ আকার
    private static final int MAX_VIDEO_BYTES = 25 * 1024 * 1024; // একটি ভিডিওর সর্বোচ্চ আকার
    private static final int MAX_VIDEO_SEC = 60;           // ভিডিও সর্বোচ্চ ১ মিনিট

    private static final String[] EMOJIS = {
            "😀", "😃", "😄", "😁", "😆", "😅", "😂", "🤣", "😊", "😇", "🙂", "🙃", "😉", "😌", "😍", "🥰",
            "😘", "😗", "😙", "😚", "😋", "😛", "😜", "🤪", "😝", "🤑", "🤗", "🤭", "🤫", "🤔", "🤐", "😐",
            "😑", "😶", "😏", "😒", "🙄", "😬", "😮", "😯", "😲", "😳", "🥺", "😢", "😭", "😤", "😠", "😡",
            "🤬", "😱", "😨", "😰", "😥", "😓", "🤤", "😴", "😷", "🤒", "🤕", "🤢", "🤮", "🥵", "🥶", "😵",
            "🤯", "🤠", "😎", "🤓", "🧐", "😕", "😟", "🙁", "☹️", "😩", "😫", "🥱", "😈", "👿", "💀", "👻",
            "👍", "👎", "👌", "✌️", "🤞", "🤟", "🤘", "🤙", "👈", "👉", "👆", "👇", "☝️", "✋", "🖐️", "👋",
            "👏", "🙌", "👐", "🤲", "🤝", "🙏", "💪", "🦾", "✍️", "💅", "🤳", "👀", "👅", "👄", "🧠", "🦷",
            "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "🤍", "🤎", "💔", "❣️", "💕", "💞", "💓", "💗", "💖",
            "💘", "💝", "💟", "💯", "💢", "💥", "💫", "💦", "💨", "🔥", "✨", "⭐", "🌟", "⚡", "🎉", "🎊",
            "🎁", "🎂", "🍰", "🍕", "🍔", "🍟", "🍗", "🍎", "🍌", "🍉", "☕", "🍵", "🥤", "🌹", "🌸", "🌻",
            "🌙", "☀️", "🌈", "☁️", "🌧️", "❄️", "🐶", "🐱", "🐭", "🐰", "🦁", "🐯", "🐵", "🐔", "🕌", "🕋",
            "📿", "🤲", "🏠", "🚗", "✈️", "⚽", "🏏", "🎵", "🎶", "📷", "📱", "💻", "💰", "✅", "❌", "⚠️"
    };
    private static final int MAX_RECORD_SEC = 60;   // সর্বোচ্চ ভয়েস সময়

    private String me, other, otherName, chatId;
    private boolean canSend = false;

    private ChatStore store;
    private long lastSeq = 0;
    private final Runnable onStoreChanged = this::refresh;
    private boolean resumed = false;

    // নতুন চ্যাট UI
    private View leftIcons, emojiPanel;
    private ImageView btnEmoji, btnLike, btnSend;
    private boolean pendingVideo = false;   // ক্যামেরা: false = ছবি, true = ভিডিও
    private File camFile;

    // Seen (চ্যাট দেখা হয়েছে) — Supabase-এর chat_seen টেবিল
    private boolean seenSupported = true;
    private int seenFails = 0;
    private long lastSeenPost = 0;
    private boolean seenPending = false;
    private final Runnable seenPoll = new Runnable() {
        @Override
        public void run() {
            if (!resumed || !seenSupported) return;
            Supa.get(DbPaths.CHAT_SEEN + "?chat_id=eq." + chatId + "&user_id=eq." + other
                    + "&select=seen_time&limit=1", (arr, err) -> {
                if (err != null) {
                    if (++seenFails >= 3) seenSupported = false;   // টেবিল নেই: চুপচাপ বন্ধ
                } else {
                    seenFails = 0;
                    if (arr != null && arr.length() > 0) {
                        adapter.setSeenTime(arr.optJSONObject(0).optLong("seen_time", 0));
                    }
                }
            });
            handler.postDelayed(this, 4000);
        }
    };

    // "কতক্ষণ আগে" লেখা প্রতি ৩০ সেকেন্ডে নতুন হয়
    private final Runnable agoTicker = new Runnable() {
        @Override
        public void run() {
            adapter.refreshAgo();
            handler.postDelayed(this, 30000);
        }
    };

    private final List<Message> list = new ArrayList<>();
    private MessageAdapter adapter;
    private RecyclerView rv;
    private EditText etMsg;
    private TextView tvNotice, tvRecording;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private LruCache<String, Bitmap> imgCache;

    // রেকর্ডিং
    private MediaRecorder recorder;
    private File recFile;
    private long recStart;
    private boolean recording = false;
    private final Runnable autoStop = () -> stopRecording(true);

    // প্লে
    private MediaPlayer player;
    private String playingId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        me = Supa.uid();
        other = getIntent().getStringExtra("uid");
        otherName = getIntent().getStringExtra("name");
        if (me == null || other == null) {
            finish();
            return;
        }
        chatId = DbPaths.chatId(me, other);

        setContentView(R.layout.activity_chat);
        ((TextView) findViewById(R.id.tvTitle)).setText(otherName);
        tvNotice = findViewById(R.id.tvNotice);
        tvRecording = findViewById(R.id.tvRecording);
        etMsg = findViewById(R.id.etMsg);
        rv = findViewById(R.id.rv);
        leftIcons = findViewById(R.id.leftIcons);
        emojiPanel = findViewById(R.id.emojiPanel);
        btnEmoji = findViewById(R.id.btnEmoji);
        btnLike = findViewById(R.id.btnLike);
        btnSend = findViewById(R.id.btnSend);
        AvatarLoader.load((ImageView) findViewById(R.id.ivAvatar), other);

        prefs = getSharedPreferences("family_chat_saved", MODE_PRIVATE);
        int cacheKb = (int) (Runtime.getRuntime().maxMemory() / 1024 / 8);
        imgCache = new LruCache<String, Bitmap>(cacheKb) {
            @Override
            protected int sizeOf(String key, Bitmap b) {
                return b.getByteCount() / 1024;
            }
        };

        LinearLayoutManager lm = new LinearLayoutManager(this);
        lm.setStackFromEnd(true);
        rv.setLayoutManager(lm);
        adapter = new MessageAdapter(list, me, other, this);
        rv.setAdapter(adapter);
        StoryCache.check(other, has -> adapter.setOtherHasStory(has));

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        btnSend.setOnClickListener(v -> sendText());
        btnLike.setOnClickListener(v -> sendLike());
        findViewById(R.id.btnGallery).setOnClickListener(v -> pickMedia());
        findViewById(R.id.btnCamera).setOnClickListener(v -> openCameraChooser());
        btnEmoji.setOnClickListener(v -> toggleEmoji());

        // ডেমো বোতাম (পরে কাজ যোগ হবে)
        View.OnClickListener soon = v -> Toast.makeText(this, "শীঘ্রই আসছে", Toast.LENGTH_SHORT).show();
        findViewById(R.id.btnPlus).setOnClickListener(soon);
        findViewById(R.id.btnTag).setOnClickListener(soon);
        findViewById(R.id.btnInfo).setOnClickListener(soon);

        // অডিও / ভিডিও কল
        findViewById(R.id.btnCall).setOnClickListener(v -> startCall(false));
        findViewById(R.id.btnVideoCall).setOnClickListener(v -> startCall(true));

        // লেখা থাকলে লাইকের জায়গায় পাঠানোর বোতাম, আর বাঁয়ের আইকনগুলো সরে যায়
        etMsg.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                boolean has = e.toString().trim().length() > 0;
                btnSend.setVisibility(has ? View.VISIBLE : View.GONE);
                btnLike.setVisibility(has ? View.GONE : View.VISIBLE);
                leftIcons.setVisibility(has ? View.GONE : View.VISIBLE);
            }
        });
        etMsg.setOnClickListener(v -> {
            if (emojiPanel.getVisibility() == View.VISIBLE) hideEmoji(false);
        });
        setupEmoji();

        View btnMic = findViewById(R.id.btnMic);
        btnMic.setOnTouchListener((v, ev) -> {
            switch (ev.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    startRecording();
                    return true;
                case MotionEvent.ACTION_UP:
                    stopRecording(true);
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    stopRecording(false);
                    return true;
                default:
                    return true;
            }
        });

        store = ChatStore.of(this);
        refresh();
        ChatStore.addListener(onStoreChanged);
        Inbox.pollNow();
        checkBlocked();
    }

    // ==================== মেসেজ দেখানো (ফোনের ডেটাবেস থেকে) ====================
    /** ডেটাবেসে নতুন যা এসেছে তা তালিকায় যোগ করে */
    private void refresh() {
        // যে মেসেজগুলো "⏳ অপেক্ষায়" ছিল, পাঠানো হয়ে গেলে চিহ্ন সরাও
        java.util.Set<String> still = null;
        for (int i = 0; i < list.size(); i++) {
            Message x = list.get(i);
            if (!x.waiting) continue;
            if (still == null) still = store.waitingIds(chatId);
            if (!still.contains(x.id)) {
                x.waiting = false;
                adapter.notifyItemChanged(i);
            }
        }
        List<Message> fresh = store.after(chatId, lastSeq);
        if (fresh.isEmpty()) return;
        if (resumed) {
            store.markRead(chatId);   // চ্যাট খোলা অবস্থায় যা এলো তা দেখা হয়ে গেছে
            for (Message x : fresh) {
                if (!me.equals(x.senderId)) {
                    markSeenOnServer();
                    break;
                }
            }
        }
        int start = list.size();
        for (Message m : fresh) {
            list.add(m);
            if (m.seq > lastSeq) lastSeq = m.seq;
        }
        adapter.notifyItemRangeInserted(start, fresh.size());
        rv.scrollToPosition(list.size() - 1);
    }

    // ==================== টেক্সট পাঠানো ====================
    /** অন্যজনকে কল করে (video=true হলে ভিডিও কল) */
    private void startCall(boolean video) {
        // নেট নেই কিন্তু কাছে ব্লুটুথ লিংক আছে: ব্লুটুথ কল
        if (!Outbox.online(this) && BlueConnection.isLinked(other)) {
            Intent b = new Intent(this, BtCallActivity.class);
            b.putExtra("uid", other).putExtra("name", otherName).putExtra("video", video).putExtra("dial", true);
            startActivity(b);
            return;
        }
        Intent i = new Intent(this, CallActivity.class);
        i.putExtra("uid", other);
        i.putExtra("video", video);
        startActivity(i);
    }

    private void sendText() {
        String text = etMsg.getText().toString().trim();
        if (text.isEmpty()) return;
        if (!canSend) {
            toast("এখন মেসেজ পাঠানো যাবে না");
            return;
        }
        Message m = newMessage("text", text, 0);
        store.insert(m, chatId, other, null);
        ChatStore.notifyChanged();
        etMsg.setText("");
        if (BlueConnection.send(other, m, null)) return;   // কাছে ব্লুটুথ লিংক থাকলে সেখান দিয়েই
        if (!Outbox.online(this)) {                        // নেটও নেই, লিংকও নেই: অপেক্ষায় থাকবে
            Outbox.hold(this, m);
            return;
        }
        postToServer(m, null);
    }

    /** ছোট লাইক বোতাম: চ্যাটে বড় লাইক বসে */
    private void sendLike() {
        if (!canSend) {
            toast("এখন মেসেজ পাঠানো যাবে না");
            return;
        }
        Message m = newMessage("text", MessageAdapter.LIKE, 0);
        store.insert(m, chatId, other, null);
        ChatStore.notifyChanged();
        if (BlueConnection.send(other, m, null)) return;
        if (!Outbox.online(this)) {
            Outbox.hold(this, m);
            return;
        }
        postToServer(m, null);
    }

    private Message newMessage(String type, String text, long dur) {
        Message m = new Message();
        m.id = UUID.randomUUID().toString();
        m.senderId = me;
        m.type = type;
        m.text = text == null ? "" : text;
        m.dur = dur;
        m.time = System.currentTimeMillis();
        return m;
    }

    /** সার্ভারের ডাকঘরে রাখে; ব্যর্থ হলে ফোনের কপি সরিয়ে জানায় */
    private void postToServer(final Message m, String mediaKey) {
        try {
            JSONObject row = new JSONObject()
                    .put("id", m.id)
                    .put("chat_id", chatId)
                    .put("senderid", me)
                    .put("type", m.type)
                    .put("time", m.time);
            if (!m.text.isEmpty()) row.put("text", m.text);
            if (m.dur > 0) row.put("dur", m.dur);
            if (mediaKey != null) row.put("media_key", mediaKey);
            Supa.insert(DbPaths.MESSAGES, row, (r, err) -> {
                if (err != null) {
                    store.delete(m.id);
                    reloadAll();
                    toast("পাঠানো যায়নি: " + err);
                }
            });
        } catch (Exception e) {
            toast("পাঠানো যায়নি: " + e.getMessage());
        }
    }

    /** পাঠানো ব্যর্থ হলে তালিকা নতুন করে সাজায় */
    private void reloadAll() {
        list.clear();
        lastSeq = 0;
        adapter.notifyDataSetChanged();
        refresh();
    }

    // ==================== গ্যালারি / ক্যামেরা (ছবি ও ভিডিও) ====================
    /** ফোনের গ্যালারি (সব ফোল্ডার): ছবি ও ভিডিও দুটোই বাছা যায় */
    private void pickMedia() {
        if (!canSend) {
            toast("এখন ছবি পাঠানো যাবে না");
            return;
        }
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        i.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(Intent.createChooser(i, "গ্যালারি"), REQ_PICK_IMAGE);
    }

    private void openCameraChooser() {
        if (!canSend) {
            toast("এখন ছবি/ভিডিও পাঠানো যাবে না");
            return;
        }
        new AlertDialog.Builder(this)
                .setItems(new String[]{"📷   ছবি তুলুন", "🎥   ভিডিও রেকর্ড (সর্বোচ্চ ১ মিনিট)"},
                        (d, which) -> {
                            pendingVideo = which == 1;
                            startCamera();
                        })
                .show();
    }

    /** ফোনের নিজের ক্যামেরা অ্যাপ খোলে */
    private void startCamera() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.CAMERA}, REQ_CAMERA_PERM);
            return;
        }
        try {
            if (pendingVideo) {
                Intent i = new Intent(MediaStore.ACTION_VIDEO_CAPTURE);
                i.putExtra(MediaStore.EXTRA_DURATION_LIMIT, MAX_VIDEO_SEC);
                i.putExtra(MediaStore.EXTRA_VIDEO_QUALITY, 0);   // ছোট সাইজ (সার্ভারের জায়গা বাঁচাতে)
                i.putExtra(MediaStore.EXTRA_SIZE_LIMIT, (long) MAX_VIDEO_BYTES);
                startActivityForResult(i, REQ_CAMERA_VIDEO);
            } else {
                File dir = new File(getCacheDir(), "camera");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                camFile = new File(dir, "IMG_" + System.currentTimeMillis() + ".jpg");
                Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", camFile);
                Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                i.putExtra(MediaStore.EXTRA_OUTPUT, uri);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                i.setClipData(ClipData.newRawUri("photo", uri));
                startActivityForResult(i, REQ_CAMERA_PHOTO);
            }
        } catch (Exception e) {
            toast("ক্যামেরা খোলা যায়নি");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK) return;
        if (requestCode == REQ_PICK_IMAGE && data != null && data.getData() != null) {
            Uri u = data.getData();
            String type = getContentResolver().getType(u);
            if (type != null && type.startsWith("video/")) sendVideo(u);
            else sendImage(u, null);
        } else if (requestCode == REQ_CAMERA_PHOTO) {
            if (camFile != null && camFile.exists() && camFile.length() > 0) {
                sendImage(Uri.fromFile(camFile), camFile);
            } else {
                toast("ছবি পাওয়া যায়নি");
            }
        } else if (requestCode == REQ_CAMERA_VIDEO) {
            if (data != null && data.getData() != null) sendVideo(data.getData());
            else toast("ভিডিও পাওয়া যায়নি");
        }
    }

    private void sendImage(final Uri uri, final File tempToDelete) {
        toast("ছবি পাঠানো হচ্ছে...");
        new Thread(() -> {
            byte[] jpg = MediaUtil.imageToJpeg(this, uri);
            if (tempToDelete != null) {
                //noinspection ResultOfMethodCallIgnored
                tempToDelete.delete();
            }
            if (jpg == null || jpg.length > MAX_BYTES) {
                runOnUiThread(() -> toast("ছবিটি পাঠানো যাচ্ছে না (খুব বড় বা পড়া যায়নি)"));
                return;
            }
            final Message m = newMessage("image", null, 0);
            File f = MediaUtil.privateFile(this, m.id, "jpg");
            if (!MediaUtil.bytesToFile(jpg, f)) {
                runOnUiThread(() -> toast("ছবি সেভ করা যায়নি"));
                return;
            }
            // নিজের ফোনেও ফাইল ম্যানেজারে (Pictures/FamilyChat/Sent)
            MediaUtil.saveImage(this, jpg, "FamilyChat_" + m.id + ".jpg", true);
            runOnUiThread(() -> uploadAndPost(m, f, jpg, "image/jpeg", "jpg"));
        }).start();
    }

    /** ভিডিও: সর্বোচ্চ ১ মিনিট, ২৫ MB */
    private void sendVideo(final Uri uri) {
        toast("ভিডিও পাঠানো হচ্ছে...");
        new Thread(() -> {
            final Message m = newMessage("video", null, 0);
            String mime = getContentResolver().getType(uri);
            if (mime == null || !mime.startsWith("video/")) mime = "video/mp4";
            final String mimeF = mime;
            File f = MediaUtil.privateFile(this, m.id, "mp4");
            long size = MediaUtil.copyUriToFile(this, uri, f, MAX_VIDEO_BYTES);
            if (size <= 0) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                runOnUiThread(() -> toast("ভিডিওটি পাঠানো যাচ্ছে না (২৫ MB-এর বেশি বা পড়া যায়নি)"));
                return;
            }
            long sec = MediaUtil.videoSeconds(f);
            if (sec > MAX_VIDEO_SEC + 2) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                runOnUiThread(() -> toast("সর্বোচ্চ ১ মিনিটের ভিডিও পাঠানো যায়"));
                return;
            }
            m.dur = Math.max(1, sec);
            byte[] bytes = MediaUtil.fileToBytes(f);
            if (bytes == null) {
                runOnUiThread(() -> toast("ভিডিও সেভ করা যায়নি"));
                return;
            }
            // নিজের ফোনেও ফাইল ম্যানেজারে (Movies/FamilyChat/Sent)
            MediaUtil.saveVideo(this, f, "FamilyChat_" + m.id + ".mp4", true);
            runOnUiThread(() -> uploadAndPost(m, f, bytes, mimeF, "mp4"));
        }).start();
    }

    /** ফোনে আগে দেখায়, তারপর R2-তে তুলে সার্ভারের ডাকঘরে রাখে */
    private void uploadAndPost(final Message m, File f, byte[] bytes, String mime, String ext) {
        store.insert(m, chatId, other, f.getAbsolutePath());
        ChatStore.notifyChanged();
        if (BlueConnection.send(other, m, f)) return;   // ছবি/ভিডিও/ভয়েস ব্লুটুথে সরাসরি
        if (!Outbox.online(this)) {
            Outbox.hold(this, m);
            return;
        }
        R2.upload(bytes, m.id + "." + ext, mime, (key, err) -> {
            if (key == null) {
                store.delete(m.id);
                reloadAll();
                toast("পাঠানো যায়নি: " + err);
                return;
            }
            postToServer(m, key);
        });
    }

    // ==================== ভয়েস রেকর্ড ====================
    private void startRecording() {
        if (!canSend) {
            toast("এখন ভয়েস পাঠানো যাবে না");
            return;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO_PERM);
            return;
        }
        try {
            recFile = new File(getCacheDir(), "rec_" + System.currentTimeMillis() + ".m4a");
            recorder = new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioChannels(1);
            recorder.setAudioSamplingRate(44100);
            recorder.setAudioEncodingBitRate(32000);
            recorder.setOutputFile(recFile.getAbsolutePath());
            recorder.prepare();
            recorder.start();
            recStart = SystemClock.elapsedRealtime();
            recording = true;
            tvRecording.setVisibility(View.VISIBLE);
            handler.postDelayed(autoStop, MAX_RECORD_SEC * 1000L);
        } catch (Exception e) {
            recording = false;
            releaseRecorder();
            toast("রেকর্ড শুরু করা যায়নি: " + e.getMessage());
        }
    }

    private void stopRecording(boolean send) {
        if (!recording) return;
        recording = false;
        handler.removeCallbacks(autoStop);
        tvRecording.setVisibility(View.GONE);

        long ms = SystemClock.elapsedRealtime() - recStart;
        boolean ok = true;
        try {
            recorder.stop();
        } catch (RuntimeException e) {
            ok = false;
        }
        releaseRecorder();

        if (!send) return;
        if (!ok || ms < 1000) {
            toast("ধরে রাখুন, ছেড়ে দিলে ভয়েস পাঠানো হবে");
            return;
        }
        final File src = recFile;
        final long sec = Math.max(1, ms / 1000);
        new Thread(() -> {
            byte[] bytes = MediaUtil.fileToBytes(src);
            if (bytes == null || bytes.length > MAX_BYTES) {
                runOnUiThread(() -> toast("ভয়েসটি পাঠানো যাচ্ছে না (খুব বড়)"));
                return;
            }
            final Message m = newMessage("voice", null, sec);
            File f = MediaUtil.privateFile(this, m.id, "m4a");
            if (!MediaUtil.bytesToFile(bytes, f)) {
                runOnUiThread(() -> toast("ভয়েস সেভ করা যায়নি"));
                return;
            }
            // নিজের ফোনেও ফাইল ম্যানেজারে (Music/FamilyChat/Sent)
            MediaUtil.saveAudio(this, f, "FamilyChat_voice_" + m.id + ".m4a", true);
            //noinspection ResultOfMethodCallIgnored
            src.delete();
            runOnUiThread(() -> uploadAndPost(m, f, bytes, "audio/mp4", "m4a"));
        }).start();
    }

    private void releaseRecorder() {
        if (recorder != null) {
            try {
                recorder.release();
            } catch (Exception ignored) {
            }
            recorder = null;
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAMERA_PERM) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) startCamera();
            else toast("ক্যামেরার অনুমতি ছাড়া ছবি/ভিডিও তোলা যাবে না");
            return;
        }
        if (requestCode == REQ_AUDIO_PERM) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                toast("অনুমতি পাওয়া গেছে। এবার ভয়েস বাটন ধরে রাখুন");
            } else {
                toast("মাইক্রোফোনের অনুমতি ছাড়া ভয়েস পাঠানো যাবে না");
            }
        }
    }

    // ==================== ছবি দেখানো (MediaHandler) — ফোনের ফাইল থেকে ====================
    @Override
    public void loadImage(String msgId, ImageView iv, boolean mine) {
        Bitmap cached = imgCache.get(msgId);
        if (cached != null) {
            iv.setImageBitmap(cached);
            return;
        }
        final String path = store.fileOf(msgId);
        if (path == null) return;
        new Thread(() -> {
            Bitmap bm = MediaUtil.fileToBitmap(new File(path), 800);
            if (bm == null) return;
            imgCache.put(msgId, bm);
            runOnUiThread(() -> {
                if (msgId.equals(iv.getTag())) iv.setImageBitmap(bm);
            });
        }).start();
    }

    // ==================== ভিডিও (MediaHandler) — ফোনের ফাইল থেকে ====================
    @Override
    public void loadVideoThumb(String msgId, ImageView iv) {
        final String key = "v" + msgId;
        Bitmap cached = imgCache.get(key);
        if (cached != null) {
            iv.setImageBitmap(cached);
            return;
        }
        final String path = store.fileOf(msgId);
        if (path == null) return;
        new Thread(() -> {
            Bitmap bm = videoFrame(path);
            if (bm == null) return;
            imgCache.put(key, bm);
            runOnUiThread(() -> {
                if (msgId.equals(iv.getTag())) iv.setImageBitmap(bm);
            });
        }).start();
    }

    /** ভিডিওর প্রথম ফ্রেম বড় সাইজে (আগের ছোট থাম্বনেইলের বদলে) */
    private Bitmap videoFrame(String path) {
        Bitmap out = null;
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(path);
            Bitmap f = r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (f != null) {
                int max = Math.max(f.getWidth(), f.getHeight());
                if (max > 800) {
                    float k = 800f / max;
                    out = Bitmap.createScaledBitmap(f, Math.max(1, (int) (f.getWidth() * k)),
                            Math.max(1, (int) (f.getHeight() * k)), true);
                } else {
                    out = f;
                }
            }
        } catch (Exception ignored) {
        } finally {
            try {
                r.release();
            } catch (Exception ignored) {
            }
        }
        if (out == null) {
            out = ThumbnailUtils.createVideoThumbnail(path, MediaStore.Video.Thumbnails.MINI_KIND);
        }
        return out;
    }

    @Override
    public void playVideo(String msgId) {
        if (msgId == null) return;
        String path = store.fileOf(msgId);
        File f = path == null ? null : new File(path);
        if (f == null || !f.exists() || f.length() == 0) {
            toast("ভিডিওটি পাওয়া যায়নি");
            return;
        }
        stopPlayer();
        Intent i = new Intent(this, VideoPlayerActivity.class);
        i.putExtra("path", f.getAbsolutePath());
        startActivity(i);
    }

    // ==================== ইমোজি (ফোনের নিজের ইমোজি) ====================
    private void setupEmoji() {
        GridView grid = findViewById(R.id.gridEmoji);
        final float d = getResources().getDisplayMetrics().density;
        grid.setAdapter(new BaseAdapter() {
            @Override
            public int getCount() {
                return EMOJIS.length;
            }

            @Override
            public Object getItem(int p) {
                return EMOJIS[p];
            }

            @Override
            public long getItemId(int p) {
                return p;
            }

            @Override
            public View getView(int p, View v, ViewGroup parent) {
                TextView tv = v instanceof TextView ? (TextView) v : new TextView(ChatActivity.this);
                tv.setLayoutParams(new GridView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (48 * d)));
                tv.setGravity(android.view.Gravity.CENTER);
                tv.setTextSize(26);
                tv.setText(EMOJIS[p]);
                return tv;
            }
        });
        grid.setOnItemClickListener((parent, v, pos, id) -> {
            int a = Math.max(0, Math.min(etMsg.getSelectionStart(), etMsg.getSelectionEnd()));
            int b = Math.max(0, Math.max(etMsg.getSelectionStart(), etMsg.getSelectionEnd()));
            etMsg.getText().replace(a, b, EMOJIS[pos]);
        });
    }

    private void toggleEmoji() {
        if (emojiPanel.getVisibility() == View.VISIBLE) {
            hideEmoji(true);
            return;
        }
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(etMsg.getWindowToken(), 0);
        emojiPanel.setVisibility(View.VISIBLE);
        btnEmoji.setImageResource(R.drawable.ic_chat_keyboard);
        if (list.size() > 0) rv.scrollToPosition(list.size() - 1);
    }

    private void hideEmoji(boolean showKeyboard) {
        emojiPanel.setVisibility(View.GONE);
        btnEmoji.setImageResource(R.drawable.ic_chat_emoji);
        if (showKeyboard) {
            etMsg.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(etMsg, 0);
        }
    }

    @Override
    public void onBackPressed() {
        if (emojiPanel != null && emojiPanel.getVisibility() == View.VISIBLE) {
            hideEmoji(false);
            return;
        }
        super.onBackPressed();
    }

    // ==================== Seen (দেখা হয়েছে) ====================
    /** আমি চ্যাট দেখছি — অন্যজনের স্ক্রিনে "Seen" দেখাতে সার্ভারে সময় রাখে */
    private void markSeenOnServer() {
        if (!seenSupported || me == null) return;
        long now = System.currentTimeMillis();
        if (now - lastSeenPost < 2500) {
            if (!seenPending) {
                seenPending = true;
                handler.postDelayed(() -> {
                    seenPending = false;
                    if (resumed) markSeenOnServer();
                }, 2600);
            }
            return;
        }
        lastSeenPost = now;
        try {
            JSONObject row = new JSONObject().put("chat_id", chatId).put("user_id", me).put("seen_time", now);
            Supa.upsert(DbPaths.CHAT_SEEN, "chat_id,user_id", row, (r, err) -> {
                if (err != null && ++seenFails >= 3) seenSupported = false;
            });
        } catch (Exception ignored) {
        }
    }

    // ==================== ভয়েস চালানো (MediaHandler) — ফোনের ফাইল থেকে ====================
    @Override
    public void playVoice(String msgId, boolean mine) {
        if (msgId == null) return;
        if (msgId.equals(playingId)) {
            stopPlayer();
            return;
        }
        String path = store.fileOf(msgId);
        File f = path == null ? null : new File(path);
        if (f == null || !f.exists() || f.length() == 0) {
            toast("ভয়েসটি পাওয়া যায়নি");
            return;
        }
        startPlayer(f, msgId);
    }

    private void startPlayer(File f, String msgId) {
        stopPlayer();
        try {
            player = new MediaPlayer();
            player.setDataSource(f.getAbsolutePath());
            player.prepare();
            player.setOnCompletionListener(mp -> stopPlayer());
            player.start();
            playingId = msgId;
            adapter.setPlayingId(msgId);
        } catch (Exception e) {
            stopPlayer();
            toast("ভয়েস চালানো যায়নি");
        }
    }

    private void stopPlayer() {
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
            }
            player.release();
            player = null;
        }
        if (playingId != null) {
            playingId = null;
            adapter.setPlayingId(null);
        }
    }

    // ==================== রেস্ট্রিকশন যাচাই ====================
    private void checkBlocked() {
        Supa.get(DbPaths.BLOCKS + "?blocker_id=eq." + other + "&blocked_id=eq." + me + "&select=blocker_id&limit=1",
                (arr, err) -> {
                    if (err != null) verifyFailed(err);
                    else if (arr.length() > 0) deny("এই ব্যবহারকারী আপনাকে মেসেজ করা থেকে বিরত রেখেছেন");
                    else checkPrivacy();
                });
    }

    private void checkPrivacy() {
        Supa.get(DbPaths.CHAT_PRIVACY + "?user_id=eq." + other + "&select=message_from&limit=1", (arr, err) -> {
            if (err != null) {
                verifyFailed(err);
                return;
            }
            String mode = "everyone";
            if (arr.length() > 0 && !arr.optJSONObject(0).isNull("message_from")) {
                mode = arr.optJSONObject(0).optString("message_from", "everyone");
            }
            switch (mode) {
                case "nobody":
                    deny("এই ব্যবহারকারী কারো মেসেজ নিচ্ছেন না");
                    break;
                case "followers":
                    // আমি তাকে ফলো করি কি না
                    requireRelation(me, other, "শুধু ফলোয়াররা মেসেজ করতে পারবে");
                    break;
                case "following":
                    // সে আমাকে ফলো করে কি না
                    requireRelation(other, me, "শুধু যাদের তিনি ফলো করেন তারা মেসেজ করতে পারবে");
                    break;
                default:
                    allow();
            }
        });
    }

    private void requireRelation(String follower, String followee, String denyMsg) {
        Supa.get(DbPaths.FOLLOWS + "?follower_id=eq." + follower + "&followee_id=eq." + followee
                + "&select=follower_id&limit=1", (arr, err) -> {
            if (err != null) verifyFailed(err);
            else if (arr.length() > 0) allow();
            else deny(denyMsg);
        });
    }

    /**
     * সার্ভারে যাচাই হলো না (সাধারণত নেট নেই)। Blue-Connection চালু থাকলে ব্লুটুথে পাঠানো যাবে:
     * গ্রহীতার ফোন নিজেই তার প্রাইভেসি সেটিং মিলিয়ে নেয়, তাই এখানে আটকাই না।
     */
    private void verifyFailed(String err) {
        if (BlueConnection.isEnabled()) {
            canSend = true;
            tvNotice.setText(BlueConnection.isLinked(other)
                    ? "নেট নেই — ব্লুটুথে যুক্ত, মেসেজ সরাসরি যাবে"
                    : "নেট ও ব্লুটুথ লিংক নেই — মেসেজ অপেক্ষায় থাকবে, সংযোগ পেলে নিজে পাঠিয়ে দেবে");
            tvNotice.setVisibility(View.VISIBLE);
            return;
        }
        deny("যাচাই করা যায়নি: " + err);
    }

    private void allow() {
        canSend = true;
        tvNotice.setVisibility(View.GONE);
    }

    private void deny(String reason) {
        canSend = false;
        tvNotice.setText(reason);
        tvNotice.setVisibility(View.VISIBLE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (store == null) return;
        resumed = true;
        Outbox.flush(this);                // অপেক্ষায় থাকা মেসেজ থাকলে পাঠাও
        ChatStore.setActiveChat(chatId);   // এই চ্যাট এখন খোলা: হোমে বোল্ড/নীল ডট থাকবে না
        store.markRead(chatId);
        markSeenOnServer();
        handler.removeCallbacks(seenPoll);
        handler.post(seenPoll);
        handler.removeCallbacks(agoTicker);
        handler.postDelayed(agoTicker, 30000);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (store == null) return;
        store.markRead(chatId);            // বের হওয়ার আগের পর্যন্ত সব মেসেজ দেখা হয়েছে
        resumed = false;
        handler.removeCallbacks(seenPoll);
        handler.removeCallbacks(agoTicker);
        ChatStore.setActiveChat(null);
    }

    // ==================== সহায়ক ====================
    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ChatStore.removeListener(onStoreChanged);
        handler.removeCallbacks(autoStop);
        handler.removeCallbacks(seenPoll);
        handler.removeCallbacks(agoTicker);
        if (recording) {
            recording = false;
            try {
                recorder.stop();
            } catch (Exception ignored) {
            }
        }
        releaseRecorder();
        stopPlayer();
    }
}
