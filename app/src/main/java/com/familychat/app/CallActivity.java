package com.familychat.app;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.RelativeLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONObject;
import org.webrtc.AudioSource;
import org.webrtc.AudioTrack;
import org.webrtc.Camera1Enumerator;
import org.webrtc.Camera2Enumerator;
import org.webrtc.CameraEnumerator;
import org.webrtc.CameraVideoCapturer;
import org.webrtc.DataChannel;
import org.webrtc.DefaultVideoDecoderFactory;
import org.webrtc.DefaultVideoEncoderFactory;
import org.webrtc.EglBase;
import org.webrtc.IceCandidate;
import org.webrtc.MediaConstraints;
import org.webrtc.MediaStream;
import org.webrtc.MediaStreamTrack;
import org.webrtc.PeerConnection;
import org.webrtc.PeerConnectionFactory;
import org.webrtc.RendererCommon;
import org.webrtc.RtpReceiver;
import org.webrtc.RtpTransceiver;
import org.webrtc.SdpObserver;
import org.webrtc.SessionDescription;
import org.webrtc.SurfaceTextureHelper;
import org.webrtc.SurfaceViewRenderer;
import org.webrtc.VideoCapturer;
import org.webrtc.VideoSource;
import org.webrtc.VideoTrack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * অডিও / ভিডিও কলের স্ক্রিন (WebRTC, শুধু ফ্রি STUN)।
 *
 * বের হওয়া কল খুলতে:
 *   Intent i = new Intent(ctx, CallActivity.class);
 *   i.putExtra("uid", অন্যজনের_uid);
 *   i.putExtra("video", true/false);
 *
 * ইনকামিং কল CallSignaling নিজেই খোলে (extras: incoming, call_id, uid, video)।
 */
public class CallActivity extends AppCompatActivity implements CallSignaling.Listener {

    private static final int REQ_PERMS = 77;
    private static final int REQ_CAM = 78;
    private static final long RING_TIMEOUT_MS = 45_000;

    private static final String[] STUN = {
            "stun:stun.l.google.com:19302",
            "stun:stun1.l.google.com:19302",
            "stun:stun2.l.google.com:19302",
            "stun:stun3.l.google.com:19302",
            "stun:stun4.l.google.com:19302"
    };

    private static boolean webrtcReady = false;

    private final Handler ui = new Handler(Looper.getMainLooper());

    // কলের তথ্য
    private boolean incoming, video;
    private String callId, other;
    private CallSignaling.Signal offer;

    // অবস্থা
    private boolean ended, accepted, answered, remoteSet, connected, errorShown, viewsReady, mediaReleased, remoteFrame;
    private final List<IceCandidate> pendingIce = new ArrayList<>();
    private Runnable afterPerms;

    // স্ক্রিনের অংশ
    private SurfaceViewRenderer remoteView, localView;
    private View layoutInfo, layoutIncoming, layoutControls;
    private TextView tvTitle, tvName, tvStatus;
    private ImageView btnVideo, btnMute, btnSpeaker, btnSwitchCam, btnEndCall;

    // WebRTC
    private EglBase egl;
    private PeerConnectionFactory factory;
    private PeerConnection pc;
    private AudioSource audioSource;
    private AudioTrack audioTrack;
    private VideoSource videoSource;
    private VideoTrack videoTrack, remoteVideoTrack;
    private VideoCapturer capturer;
    private SurfaceTextureHelper helper;

    // সাউন্ড
    private AudioManager am;
    private int oldMode;
    private boolean audioSaved, muted, speakerOn;
    private Ringtone ringtone;

    // সময়
    private long connectedAt;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (ended || !connected) return;
            long s = (System.currentTimeMillis() - connectedAt) / 1000;
            tvStatus.setText(String.format("%02d:%02d", s / 60, s % 60));
            ui.postDelayed(this, 1000);
        }
    };
    private final Runnable ringTimeout = new Runnable() {
        @Override
        public void run() {
            if (!answered && !connected) finishCall("Not answered", true, "end");
        }
    };

    // ==================== শুরু ====================
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        setContentView(R.layout.activity_call);

        incoming = getIntent().getBooleanExtra("incoming", false);
        other = getIntent().getStringExtra("uid");
        video = getIntent().getBooleanExtra("video", false);

        if (Supa.uid() == null || other == null) {
            ended = true;
            if (incoming) CallSignaling.finish();
            finish();
            return;
        }

        if (incoming) {
            callId = getIntent().getStringExtra("call_id");
            offer = callId == null ? null : CallSignaling.pendingOffer(callId);
            if (offer == null) {
                ended = true;
                CallSignaling.finish();
                finish();
                return;
            }
        } else {
            callId = UUID.randomUUID().toString();
            if (!CallSignaling.begin(callId)) {
                ended = true;
                Toast.makeText(this, "Another One is Active", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
        }

        bindViews();
        am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);

        ProfileCache.get(other, p -> tvName.setText(p.name));
        AvatarLoader.load((ImageView) findViewById(R.id.ivAvatar), other);

        if (incoming) {
            layoutIncoming.setVisibility(View.VISIBLE);
            layoutControls.setVisibility(View.GONE);
            tvTitle.setVisibility(View.GONE);
            tvStatus.setText(video ? "Incoming video call..." : "Incoming audio call...");
            startRingtone();
        } else {
            layoutIncoming.setVisibility(View.GONE);
            layoutControls.setVisibility(View.VISIBLE);
            tvTitle.setVisibility(video ? View.GONE : View.VISIBLE);   // "Calling to..." (শুধু অডিও কলে)
            tvStatus.setText("Calling...");
        }

        // সিগন্যাল শোনা শুরু (আগে জমে থাকা ice/end থাকলে এখনই আসবে)
        CallSignaling.attach(callId, this);

        if (!incoming) {
            if (hasPerms()) startOutgoing();
            else askPerms(this::startOutgoing);
        }
    }

    private void bindViews() {
        remoteView = findViewById(R.id.remote_video_view);
        localView = findViewById(R.id.local_video_view);
        layoutInfo = findViewById(R.id.layoutInfo);
        layoutIncoming = findViewById(R.id.layoutIncoming);
        layoutControls = findViewById(R.id.layoutControls);
        tvTitle = findViewById(R.id.tvTitle);
        tvName = findViewById(R.id.tvName);
        tvStatus = findViewById(R.id.tvStatus);
        btnVideo = findViewById(R.id.btnVideo);
        btnEndCall = findViewById(R.id.btnEndCall);
        btnMute = findViewById(R.id.btnMute);
        btnSpeaker = findViewById(R.id.btnSpeaker);
        btnSwitchCam = findViewById(R.id.btnSwitchCam);

        // গোল ছবি (ইমোজি নয়, যার সাথে কথা বলছি তার ছবি)
        ImageView av = findViewById(R.id.ivAvatar);
        av.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        av.setClipToOutline(true);

        egl = EglBase.create();

        if (video) {
            initVideoViews();
        } else {
            remoteView.setVisibility(View.GONE);
            localView.setVisibility(View.GONE);
        }

        btnEndCall.setOnClickListener(v -> hangUp());
        findViewById(R.id.btnDecline).setOnClickListener(v -> finishCall("প্রত্যাখ্যান করা হয়েছে", true, "decline"));
        findViewById(R.id.btnAccept).setOnClickListener(v -> accept());
        btnMute.setOnClickListener(v -> toggleMute());
        btnSpeaker.setOnClickListener(v -> toggleSpeaker());
        btnSwitchCam.setOnClickListener(v -> switchCamera());
        btnVideo.setOnClickListener(v -> onVideoButton());
    }

    // ==================== ভিডিও স্ক্রিন ====================
    /** ভিডিওর জন্য দুটি ভিউ চালু করে (ভিডিও কল শুরুতে, বা অডিও কল থেকে রূপান্তরের সময়)। */
    private void initVideoViews() {
        if (viewsReady) return;
        remoteView.init(egl.getEglBaseContext(), new RendererCommon.RendererEvents() {
            @Override
            public void onFirstFrameRendered() {
                ui.post(() -> {
                    remoteFrame = true;
                    updateVideoUi();
                });
            }

            @Override
            public void onFrameResolutionChanged(int w, int h, int rotation) {
            }
        });
        remoteView.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL);
        remoteView.setEnableHardwareScaler(true);
        remoteView.setVisibility(View.VISIBLE);

        localView.init(egl.getEglBaseContext(), null);
        localView.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL);
        localView.setZOrderMediaOverlay(true);
        localView.setEnableHardwareScaler(true);
        localView.setMirror(true);
        viewsReady = true;

        // ভিডিও কলে: ভিডিও/মাইক/ক্যামেরা-ঘোরানো/কল-কাটা (স্পিকার নিজে থেকেই চালু)
        btnSwitchCam.setVisibility(View.VISIBLE);
        btnSpeaker.setVisibility(View.GONE);
        btnEndCall.setImageResource(R.drawable.call_cancel);
        if (am != null && audioSaved) {
            speakerOn = true;
            am.setSpeakerphoneOn(true);
        }
        updateVideoUi();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /**
     * ভিডিও কলের স্ক্রিন:
     * অন্যজনের ছবি আসার আগে নিজের ক্যামেরা পুরো স্ক্রিনে + উপরে ছবি/নাম/অবস্থা (২নং ছবি);
     * অন্যজনের ভিডিও এলে সে পুরো স্ক্রিনে, নিজের ছোট হয়ে কোণে।
     */
    private void updateVideoUi() {
        if (ended || !viewsReady) return;
        localView.setVisibility(videoTrack != null ? View.VISIBLE : View.GONE);

        RelativeLayout.LayoutParams lp;
        if (remoteFrame) {
            lp = new RelativeLayout.LayoutParams(dp(110), dp(150));
            lp.addRule(RelativeLayout.ALIGN_PARENT_TOP);
            lp.addRule(RelativeLayout.ALIGN_PARENT_END);
            lp.topMargin = dp(40);
            lp.setMarginEnd(dp(16));
        } else {
            lp = new RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        localView.setLayoutParams(lp);

        ViewGroup.MarginLayoutParams ip = (ViewGroup.MarginLayoutParams) layoutInfo.getLayoutParams();
        ip.topMargin = dp(50);
        layoutInfo.setLayoutParams(ip);
        layoutInfo.setVisibility(remoteFrame ? View.GONE : View.VISIBLE);
        tvTitle.setVisibility(View.GONE);
    }

    // ==================== অনুমতি ====================
    private boolean hasPerms() {
        boolean mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
        boolean cam = !video || ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
        return mic && cam;
    }

    private void askPerms(Runnable then) {
        afterPerms = then;
        String[] need = video
                ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA}
                : new String[]{Manifest.permission.RECORD_AUDIO};
        ActivityCompat.requestPermissions(this, need, REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAM) {
            if (ended) return;
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startCameraAndOffer();
            } else {
                Toast.makeText(this, "Give permission", Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (requestCode != REQ_PERMS || ended) return;
        if (hasPerms()) {
            Runnable r = afterPerms;
            afterPerms = null;
            if (r != null) r.run();
        } else {
            Toast.makeText(this, "Give permission", Toast.LENGTH_LONG).show();
            finishCall("Not Allowed", true, incoming && !accepted ? "decline" : "end");
        }
    }

    // ==================== বের হওয়া কল ====================
    private void startOutgoing() {
        if (ended) return;
        if (!initMedia()) return;
        createPc();
        if (pc == null) return;
        pc.createOffer(new SdpAdapter() {
            @Override
            public void onCreateSuccess(SessionDescription sd) {
                pc.setLocalDescription(new SdpAdapter() {
                    @Override
                    public void onSetSuccess() {
                        ui.post(() -> {
                            if (ended) return;
                            sendSdp("offer", sd);
                            tvStatus.setText("Ringing..");
                            ui.postDelayed(ringTimeout, RING_TIMEOUT_MS);
                        });
                    }
                }, sd);
            }
        }, new MediaConstraints());
    }

    // ==================== ইনকামিং কল ====================
    private void accept() {
        if (ended || accepted) return;
        stopRingtone();
        if (hasPerms()) doAccept();
        else askPerms(this::doAccept);
    }

    private void doAccept() {
        if (ended || accepted) return;
        accepted = true;
        layoutIncoming.setVisibility(View.GONE);
        layoutControls.setVisibility(View.VISIBLE);
        tvStatus.setText("Connecting...");
        setEndIcon(false);   // রিসিভ করার পর লাল কল-কাটা আইকন
        if (!initMedia()) return;
        createPc();
        if (pc == null) return;

        String sdp = sdpOf(offer.payload);
        if (sdp == null) {
            finishCall("Connection not stablished", true, "end");
            return;
        }
        pc.setRemoteDescription(new SdpAdapter() {
            @Override
            public void onSetSuccess() {
                ui.post(() -> {
                    if (ended || pc == null) return;
                    remoteSet = true;
                    drainIce();
                    pc.createAnswer(new SdpAdapter() {
                        @Override
                        public void onCreateSuccess(SessionDescription sd) {
                            pc.setLocalDescription(new SdpAdapter() {
                                @Override
                                public void onSetSuccess() {
                                    ui.post(() -> {
                                        if (!ended) sendSdp("answer", sd);
                                    });
                                }
                            }, sd);
                        }
                    }, new MediaConstraints());
                });
            }
        }, new SessionDescription(SessionDescription.Type.OFFER, sdp));
    }

    // ==================== সিগন্যাল গ্রহণ ====================
    @Override
    public void onSignal(CallSignaling.Signal s) {
        if (ended || !s.callId.equals(callId)) return;
        switch (s.kind) {
            case "answer":
                if (incoming || pc == null || remoteSet) return;
                String sdp = sdpOf(s.payload);
                if (sdp == null) return;
                pc.setRemoteDescription(new SdpAdapter() {
                    @Override
                    public void onSetSuccess() {
                        ui.post(() -> {
                            if (ended) return;
                            remoteSet = true;
                            answered = true;
                            ui.removeCallbacks(ringTimeout);
                            tvTitle.setVisibility(View.GONE);
                            setEndIcon(false);
                            if (!connected) tvStatus.setText("Connecting...");
                            drainIce();
                        });
                    }
                }, new SessionDescription(SessionDescription.Type.ANSWER, sdp));
                break;
            case "ice":
                try {
                    JSONObject o = new JSONObject(s.payload);
                    IceCandidate c = new IceCandidate(o.optString("sdpMid"),
                            o.optInt("sdpMLineIndex"), o.optString("candidate"));
                    if (pc != null && remoteSet) pc.addIceCandidate(c);
                    else pendingIce.add(c);
                } catch (Exception ignored) {
                }
                break;
            case "reoffer":
                handleReoffer(s.payload);
                break;
            case "reanswer":
                handleReanswer(s.payload);
                break;
            case "end":
                finishCall(incoming && !accepted ? "Missed Call" : "Call ended", false, null);
                break;
            case "decline":
                finishCall("Call suspended", false, null);
                break;
            case "busy":
                finishCall("Another one is connected", false, null);
                break;
            default:
                break;
        }
    }

    @Override
    public void onSendError(String error) {
        if (errorShown || ended) return;
        errorShown = true;
        Toast.makeText(this, "Unable to call: " + error, Toast.LENGTH_LONG).show();
    }

    private void drainIce() {
        if (pc == null || !remoteSet) return;
        for (IceCandidate c : pendingIce) pc.addIceCandidate(c);
        pendingIce.clear();
    }

    private void sendSdp(String kind, SessionDescription sd) {
        try {
            String payload = new JSONObject().put("sdp", sd.description).toString();
            CallSignaling.send(other, callId, kind, video, payload);
        } catch (Exception ignored) {
        }
    }

    private static String sdpOf(String payload) {
        try {
            return new JSONObject(payload).getString("sdp");
        } catch (Exception e) {
            return null;
        }
    }

    // ==================== WebRTC তৈরি ====================
    private boolean initMedia() {
        try {
            if (!webrtcReady) {
                PeerConnectionFactory.initialize(
                        PeerConnectionFactory.InitializationOptions.builder(getApplicationContext())
                                .createInitializationOptions());
                webrtcReady = true;
            }
            factory = PeerConnectionFactory.builder()
                    .setVideoEncoderFactory(new DefaultVideoEncoderFactory(egl.getEglBaseContext(), true, true))
                    .setVideoDecoderFactory(new DefaultVideoDecoderFactory(egl.getEglBaseContext()))
                    .createPeerConnectionFactory();

            // সাউন্ড
            oldMode = am.getMode();
            audioSaved = true;
            am.setMode(AudioManager.MODE_IN_COMMUNICATION);
            speakerOn = video;   // ভিডিও কলে স্পিকার চালু, অডিও কলে কানের স্পিকার
            am.setSpeakerphoneOn(speakerOn);
            updateButtons();

            audioSource = factory.createAudioSource(new MediaConstraints());
            audioTrack = factory.createAudioTrack("fc_a0", audioSource);
            audioTrack.setEnabled(true);

            // ক্যামেরা (শুধু ভিডিও কলে)
            if (video) startCamera();
            return true;
        } catch (Exception e) {
            finishCall("Call not reached", true, incoming ? "decline" : "end");
            return false;
        }
    }

    private void startCamera() {
        CameraEnumerator en = Camera2Enumerator.isSupported(this)
                ? new Camera2Enumerator(this) : new Camera1Enumerator(true);
        String use = null, any = null;
        for (String n : en.getDeviceNames()) {
            if (en.isFrontFacing(n)) {
                use = n;
                break;
            }
            if (any == null) any = n;
        }
        if (use == null) use = any;
        if (use == null) return;

        capturer = en.createCapturer(use, null);
        if (capturer == null) return;
        helper = SurfaceTextureHelper.create("FcCapture", egl.getEglBaseContext());
        videoSource = factory.createVideoSource(capturer.isScreencast());
        capturer.initialize(helper, getApplicationContext(), videoSource.getCapturerObserver());
        capturer.startCapture(640, 480, 30);
        videoTrack = factory.createVideoTrack("fc_v0", videoSource);
        videoTrack.setEnabled(true);
        videoTrack.addSink(localView);
        updateVideoUi();
    }

    private void createPc() {
        List<PeerConnection.IceServer> servers = new ArrayList<>();
        for (String u : STUN) servers.add(PeerConnection.IceServer.builder(u).createIceServer());

        PeerConnection.RTCConfiguration cfg = new PeerConnection.RTCConfiguration(servers);
        cfg.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN;
        cfg.continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY;

        pc = factory.createPeerConnection(cfg, new PeerConnection.Observer() {
            @Override
            public void onSignalingChange(PeerConnection.SignalingState s) {
            }

            @Override
            public void onIceConnectionChange(PeerConnection.IceConnectionState s) {
                ui.post(() -> iceState(s));
            }

            @Override
            public void onIceConnectionReceivingChange(boolean b) {
            }

            @Override
            public void onIceGatheringChange(PeerConnection.IceGatheringState s) {
            }

            @Override
            public void onIceCandidate(IceCandidate c) {
                ui.post(() -> {
                    if (ended) return;
                    try {
                        String payload = new JSONObject()
                                .put("sdpMid", c.sdpMid)
                                .put("sdpMLineIndex", c.sdpMLineIndex)
                                .put("candidate", c.sdp).toString();
                        CallSignaling.send(other, callId, "ice", video, payload);
                    } catch (Exception ignored) {
                    }
                });
            }

            @Override
            public void onIceCandidatesRemoved(IceCandidate[] c) {
            }

            @Override
            public void onAddStream(MediaStream s) {
            }

            @Override
            public void onRemoveStream(MediaStream s) {
            }

            @Override
            public void onDataChannel(DataChannel d) {
            }

            @Override
            public void onRenegotiationNeeded() {
            }

            public void onAddTrack(RtpReceiver r, MediaStream[] streams) {
                attachRemote(r.track());
            }

            public void onTrack(RtpTransceiver t) {
                attachRemote(t.getReceiver().track());
            }
        });

        if (pc == null) {
            finishCall("call not reached", true, incoming ? "decline" : "end");
            return;
        }
        pc.addTrack(audioTrack, Collections.singletonList("fc_stream"));
        if (videoTrack != null) pc.addTrack(videoTrack, Collections.singletonList("fc_stream"));
    }

    private void attachRemote(MediaStreamTrack track) {
        if (!(track instanceof VideoTrack)) return;
        final VideoTrack vt = (VideoTrack) track;
        ui.post(() -> {
            if (ended || !viewsReady || remoteVideoTrack != null) return;
            remoteVideoTrack = vt;
            vt.addSink(remoteView);
        });
    }

    private void iceState(PeerConnection.IceConnectionState s) {
        if (ended) return;
        switch (s) {
            case CONNECTED:
            case COMPLETED:
                if (!connected) {
                    connected = true;
                    answered = true;
                    tvTitle.setVisibility(View.GONE);
                    setEndIcon(false);
                    ui.removeCallbacks(ringTimeout);
                    connectedAt = System.currentTimeMillis();
                    ui.post(tick);
                }
                break;
            case DISCONNECTED:
                if (!connected) tvStatus.setText("Weak Signal");
                break;
            case FAILED:
                finishCall("Signal.Disconnected", true, "end");
                break;
            default:
                break;
        }
    }

    // ==================== অডিও → ভিডিও রূপান্তর ====================
    /** ভিডিও আইকনে ট্যাপ: অডিও কলে ভিডিও চালু; ভিডিও কলে ক্যামেরা চালু/বন্ধ। */
    private void onVideoButton() {
        if (ended || pc == null) return;
        if (video && videoTrack != null) {
            videoTrack.setEnabled(!videoTrack.enabled());
            updateButtons();
            return;
        }
        if (!remoteSet) return;   // কল সংযুক্ত হওয়ার আগে নয়
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            startCameraAndOffer();
        } else {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.CAMERA}, REQ_CAM);
        }
    }

    private void startCameraAndOffer() {
        if (ended || pc == null || factory == null) return;
        video = true;
        initVideoViews();
        startCamera();
        if (videoTrack == null) {
            Toast.makeText(this, "Unable to open camera", Toast.LENGTH_SHORT).show();
            updateButtons();
            return;
        }
        pc.addTrack(videoTrack, Collections.singletonList("fc_stream"));
        updateVideoUi();
        updateButtons();
        renegotiate();
    }

    /** কলের মাঝে নতুন offer পাঠায় (ভিডিও যোগ হলে) */
    private void renegotiate() {
        if (ended || pc == null || !remoteSet) return;
        pc.createOffer(new SdpSoft() {
            @Override
            public void onCreateSuccess(SessionDescription sd) {
                pc.setLocalDescription(new SdpSoft() {
                    @Override
                    public void onSetSuccess() {
                        ui.post(() -> {
                            if (!ended) sendSdp("reoffer", sd);
                        });
                    }
                }, sd);
            }
        }, new MediaConstraints());
    }

    /** অন্যজন ভিডিও চালু করেছে: স্ক্রিন ভিডিও মোডে যায়, নিজের ক্যামেরা নিজে থেকে চালু হয় না */
    private void handleReoffer(String payload) {
        String sdp = sdpOf(payload);
        if (sdp == null || pc == null || !remoteSet) return;
        video = true;
        initVideoViews();
        updateVideoUi();
        updateButtons();
        pc.setRemoteDescription(new SdpSoft() {
            @Override
            public void onSetSuccess() {
                ui.post(() -> {
                    if (ended || pc == null) return;
                    pc.createAnswer(new SdpSoft() {
                        @Override
                        public void onCreateSuccess(SessionDescription sd) {
                            pc.setLocalDescription(new SdpSoft() {
                                @Override
                                public void onSetSuccess() {
                                    ui.post(() -> {
                                        if (!ended) sendSdp("reanswer", sd);
                                    });
                                }
                            }, sd);
                        }
                    }, new MediaConstraints());
                });
            }
        }, new SessionDescription(SessionDescription.Type.OFFER, sdp));
    }

    private void handleReanswer(String payload) {
        String sdp = sdpOf(payload);
        if (sdp == null || pc == null) return;
        pc.setRemoteDescription(new SdpSoft(),
                new SessionDescription(SessionDescription.Type.ANSWER, sdp));
    }

    // ==================== বোতাম ====================
    private void hangUp() {
        if (incoming && !accepted) finishCall("Call Suspended", true, "decline");
        else finishCall("Call ended", true, "end");
    }

    private void toggleMute() {
        if (audioTrack == null) return;
        muted = !muted;
        audioTrack.setEnabled(!muted);
        updateButtons();
    }

    private void toggleSpeaker() {
        if (am == null) return;
        speakerOn = !speakerOn;
        am.setSpeakerphoneOn(speakerOn);
        updateButtons();
    }

    private void switchCamera() {
        if (capturer instanceof CameraVideoCapturer) {
            ((CameraVideoCapturer) capturer).switchCamera(new CameraVideoCapturer.CameraSwitchHandler() {
                @Override
                public void onCameraSwitchDone(boolean front) {
                    ui.post(() -> {
                        if (viewsReady) localView.setMirror(front);
                    });
                }

                @Override
                public void onCameraSwitchError(String error) {
                }
            });
        }
    }

    /** রিং হওয়ার সময় সাদা X (outgoing_x), কথা শুরু হলে লাল কল-কাটা (call_cancel) */
    private void setEndIcon(boolean ringing) {
        btnEndCall.setImageResource(ringing && !video ? R.drawable.outgoing_x : R.drawable.call_cancel);
    }

    private void updateButtons() {
        // মাইক: চালু = mic_unmute, বন্ধ = mic_mute
        btnMute.setImageResource(muted ? R.drawable.mic_mute : R.drawable.mic_unmute);
        // স্পিকার: চালু = উজ্জ্বল নীল, বন্ধ = ঝাপসা
        btnSpeaker.setAlpha(speakerOn ? 1f : 0.45f);
        // ভিডিও: ক্যামেরা চালু = turn_video, বন্ধ/শুরু হয়নি (ভিডিও মোডে) = off_video
        boolean camOn = video && videoTrack != null && videoTrack.enabled();
        btnVideo.setImageResource(video && !camOn ? R.drawable.off_video : R.drawable.turn_video);
    }

    // ==================== রিংটোন ====================
    private void startRingtone() {
        try {
            ringtone = RingtoneManager.getRingtone(this,
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE));
            if (ringtone != null) ringtone.play();
        } catch (Exception ignored) {
        }
    }

    private void stopRingtone() {
        try {
            if (ringtone != null) ringtone.stop();
        } catch (Exception ignored) {
        }
        ringtone = null;
    }

    // ==================== শেষ ====================
    /**
     * কল শেষ করে। notifyRemote হলে অন্যজনকে kind ("end" / "decline") পাঠায়।
     */
    private void finishCall(String msg, boolean notifyRemote, String kind) {
        if (ended) return;
        ended = true;
        if (notifyRemote && kind != null) CallSignaling.send(other, callId, kind, video, "");
        CallSignaling.finish();

        stopRingtone();
        ui.removeCallbacks(tick);
        ui.removeCallbacks(ringTimeout);
        releaseMedia();

        if (msg != null && tvStatus != null) {
            tvTitle.setVisibility(View.GONE);
            tvStatus.setText(msg);
            layoutInfo.setVisibility(View.VISIBLE);
            layoutIncoming.setVisibility(View.GONE);
            layoutControls.setVisibility(View.GONE);
            ui.postDelayed(this::finish, 1200);
        } else {
            finish();
        }
    }

    private void releaseMedia() {
        if (mediaReleased) return;
        mediaReleased = true;
        try {
            if (remoteVideoTrack != null && viewsReady) remoteVideoTrack.removeSink(remoteView);
            if (videoTrack != null && viewsReady) videoTrack.removeSink(localView);
            remoteVideoTrack = null;
            if (capturer != null) {
                try {
                    capturer.stopCapture();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                capturer.dispose();
                capturer = null;
            }
            if (pc != null) {
                pc.close();
                pc.dispose();
                pc = null;
            }
            if (videoTrack != null) videoTrack.dispose();
            if (videoSource != null) videoSource.dispose();
            if (helper != null) helper.dispose();
            if (audioTrack != null) audioTrack.dispose();
            if (audioSource != null) audioSource.dispose();
            if (factory != null) factory.dispose();
        } catch (Exception ignored) {
        }
        videoTrack = null;
        videoSource = null;
        helper = null;
        audioTrack = null;
        audioSource = null;
        factory = null;

        if (am != null && audioSaved) {
            am.setSpeakerphoneOn(false);
            am.setMode(oldMode);
        }
    }

    @Override
    public void onBackPressed() {
        hangUp();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (!ended) finishCall(null, true, incoming && !accepted ? "decline" : "end");
        releaseMedia();
        if (viewsReady) {
            remoteView.release();
            localView.release();
            viewsReady = false;
        }
        if (egl != null) {
            egl.release();
            egl = null;
        }
        super.onDestroy();
    }

    // ==================== SDP সহায়ক ====================
    /** কলের মাঝের নতুন offer/answer ব্যর্থ হলে কল কাটে না */
    private class SdpSoft extends SdpAdapter {
        @Override
        protected void fail() {
        }
    }

    private class SdpAdapter implements SdpObserver {
        @Override
        public void onCreateSuccess(SessionDescription sd) {
        }

        @Override
        public void onSetSuccess() {
        }

        @Override
        public void onCreateFailure(String error) {
            fail();
        }

        @Override
        public void onSetFailure(String error) {
            fail();
        }

        protected void fail() {
            ui.post(() -> finishCall("Connection failed", true, incoming && !accepted ? "decline" : "end"));
        }
    }
}
