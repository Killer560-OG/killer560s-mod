package com.killer560.hub.phonelink.rtc;

import com.killer560.hub.phonelink.PhoneRtc;
import dev.onvoid.webrtc.CreateSessionDescriptionObserver;
import dev.onvoid.webrtc.PeerConnectionFactory;
import dev.onvoid.webrtc.PeerConnectionObserver;
import dev.onvoid.webrtc.RTCBundlePolicy;
import dev.onvoid.webrtc.RTCConfiguration;
import dev.onvoid.webrtc.RTCDataChannel;
import dev.onvoid.webrtc.RTCDataChannelBuffer;
import dev.onvoid.webrtc.RTCDataChannelInit;
import dev.onvoid.webrtc.RTCDataChannelObserver;
import dev.onvoid.webrtc.RTCDataChannelState;
import dev.onvoid.webrtc.RTCDegradationPreference;
import dev.onvoid.webrtc.RTCIceCandidate;
import dev.onvoid.webrtc.RTCIceConnectionState;
import dev.onvoid.webrtc.RTCIceGatheringState;
import dev.onvoid.webrtc.RTCIceServer;
import dev.onvoid.webrtc.RTCOfferOptions;
import dev.onvoid.webrtc.RTCPeerConnection;
import dev.onvoid.webrtc.RTCPeerConnectionState;
import dev.onvoid.webrtc.RTCRtpCodecCapability;
import dev.onvoid.webrtc.RTCRtpSendParameters;
import dev.onvoid.webrtc.RTCRtpSender;
import dev.onvoid.webrtc.RTCRtpTransceiver;
import dev.onvoid.webrtc.RTCRtpTransceiverDirection;
import dev.onvoid.webrtc.RTCRtpTransceiverInit;
import dev.onvoid.webrtc.RTCSdpType;
import dev.onvoid.webrtc.RTCSessionDescription;
import dev.onvoid.webrtc.RTCStats;
import dev.onvoid.webrtc.SetSessionDescriptionObserver;
import dev.onvoid.webrtc.media.FourCC;
import dev.onvoid.webrtc.media.MediaType;
import dev.onvoid.webrtc.media.audio.HeadlessAudioDeviceModule;
import dev.onvoid.webrtc.media.video.CustomVideoSource;
import dev.onvoid.webrtc.media.video.NativeI420Buffer;
import dev.onvoid.webrtc.media.video.VideoBufferConverter;
import dev.onvoid.webrtc.media.video.VideoContentHint;
import dev.onvoid.webrtc.media.video.VideoFrame;
import dev.onvoid.webrtc.media.video.VideoTrack;
import dev.onvoid.webrtc.media.video.codec.HardwareVideoEncoderFactory;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * One direct line to a phone: the picture out, input in. Named only through {@link PhoneRtc}, whose loader defines this class
 * beside the downloaded library; nothing else in the mod may refer to it.
 */
public final class RtcLine implements PhoneRtc.Line {

    /** Longest message a phone may send. */
    private static final int MAX_MESSAGE = 4096;

    private final PhoneRtc.Events events;
    private final HeadlessAudioDeviceModule audio = new HeadlessAudioDeviceModule();
    private final PeerConnectionFactory factory;
    private final CustomVideoSource source = new CustomVideoSource();
    private final VideoTrack track;
    private final RTCPeerConnection pc;
    private final RTCRtpSender sender;
    private final RTCRtpTransceiver video;
    private final RTCDataChannel state, orders;
    private boolean closed, offered, answered;
    /** Addresses that came before the answer was taken in. */
    private final List<RTCIceCandidate> early = new ArrayList<>();

    public RtcLine(String[] stun, int bitrate, int fps, PhoneRtc.Events events) {
        this.events = events;
        factory = PeerConnectionFactory.builder().setAudioDeviceModule(audio).setVideoEncoderFactory(new HardwareVideoEncoderFactory()).build();
        track = factory.createVideoTrack("game", source);
        track.setContentHint(VideoContentHint.MOTION);

        RTCConfiguration cfg = new RTCConfiguration();
        for (String url : stun) {
            RTCIceServer s = new RTCIceServer();
            s.urls.add(url);
            cfg.iceServers.add(s);
        }
        cfg.bundlePolicy = RTCBundlePolicy.MAX_BUNDLE; // one socket for everything
        pc = factory.createPeerConnection(cfg, new PeerConnectionObserver() {
            @Override
            public void onIceCandidate(RTCIceCandidate candidate) {
                if (candidate.sdp.contains(" typ srflx")) events.found();
            }

            @Override
            public void onIceConnectionChange(RTCIceConnectionState s) { events.trying(s.name().toLowerCase(java.util.Locale.ROOT)); }

            @Override
            public void onIceGatheringChange(RTCIceGatheringState s) {
                if (s == RTCIceGatheringState.COMPLETE) events.gathered();
            }

            @Override
            public void onConnectionChange(RTCPeerConnectionState s) {
                switch (s) {
                    case CONNECTED -> events.up();
                    case FAILED, CLOSED -> events.down();
                    default -> {
                    }
                }
            }
        });
        RTCRtpTransceiverInit init = new RTCRtpTransceiverInit();
        init.direction = RTCRtpTransceiverDirection.SEND_ONLY;
        video = pc.addTransceiver(track, init);
        // H.264 first: every iPhone decodes it in hardware. VP8 is what every browser has. Fewer codecs keep the answer short.
        List<RTCRtpCodecCapability> keep = new ArrayList<>(), rest = new ArrayList<>();
        for (RTCRtpCodecCapability c : factory.getRtpSenderCapabilities(MediaType.VIDEO).getCodecs()) {
            if (c.getName().equalsIgnoreCase("H264")) {
                if ("1".equals(c.getSDPFmtp().get("packetization-mode")) && c.getSDPFmtp().getOrDefault("profile-level-id", "").startsWith("42e0")) keep.add(c);
            } else if (c.getName().equalsIgnoreCase("VP8") || c.getName().equalsIgnoreCase("rtx")) {
                rest.add(c);
            }
        }
        keep.addAll(rest);
        video.setCodecPreferences(keep);
        sender = video.getSender();
        RTCRtpSendParameters p = sender.getParameters();
        p.degradationPreference = RTCDegradationPreference.MAINTAIN_FRAMERATE;
        p.encodings.get(0).maxBitrate = bitrate;
        p.encodings.get(0).maxFramerate = (double) fps;
        sender.setParameters(p);
        pc.setBitrate(150_000, Math.min(bitrate, 2_000_000), bitrate);

        // What is held down: only the newest counts, a lost one is replaced by the next.
        RTCDataChannelInit loose = new RTCDataChannelInit();
        loose.ordered = false;
        loose.maxRetransmits = 0;
        state = channel("s", loose);
        orders = channel("o", new RTCDataChannelInit());
    }

    private RTCDataChannel channel(String label, RTCDataChannelInit init) {
        RTCDataChannel c = pc.createDataChannel(label, init);
        c.registerObserver(new RTCDataChannelObserver() {
            @Override
            public void onBufferedAmountChange(long sent) { }

            @Override
            public void onStateChange() { }

            @Override
            public void onMessage(RTCDataChannelBuffer b) {
                int n = b.data.remaining();
                if (b.binary || n == 0 || n > MAX_MESSAGE) return;
                byte[] bytes = new byte[n];
                b.data.get(bytes);
                events.heard(new String(bytes, StandardCharsets.UTF_8));
            }
        });
        return c;
    }

    @Override
    public void offer() {
        pc.createOffer(new RTCOfferOptions(), new CreateSessionDescriptionObserver() {
            @Override
            public void onSuccess(RTCSessionDescription d) {
                pc.setLocalDescription(d, new Done("offer"));
            }

            @Override
            public void onFailure(String error) { events.failed("offer: " + error); }
        });
    }

    @Override
    public synchronized String localOffer() {
        if (closed || offered) return null;
        RTCSessionDescription d = pc.getLocalDescription();
        if (d == null) return null;
        offered = true;
        return d.sdp;
    }

    @Override
    public synchronized void answer(String sdp) {
        if (!closed) pc.setRemoteDescription(new RTCSessionDescription(RTCSdpType.ANSWER, sdp), new Done("answer"));
    }

    @Override
    public synchronized void candidate(String mid, int index, String candidate) {
        RTCIceCandidate c = new RTCIceCandidate(mid, index, candidate);
        if (closed) return;
        if (answered) pc.addIceCandidate(c);
        else early.add(c);
    }

    private final class Done implements SetSessionDescriptionObserver {
        private final String what;

        private Done(String what) { this.what = what; }

        @Override
        public void onSuccess() {
            if (!what.equals("answer")) return;
            synchronized (RtcLine.this) {
                answered = true;
                if (!closed) early.forEach(pc::addIceCandidate);
                early.clear();
            }
        }

        @Override
        public void onFailure(String error) { events.failed(what + ": " + error); }
    }

    @Override
    public synchronized void frame(ByteBuffer rgba, int w, int h) throws Exception {
        if (closed) return;
        NativeI420Buffer yuv = NativeI420Buffer.allocate(w, h);
        try {
            // R, G, B, A in memory is what this library calls ABGR.
            VideoBufferConverter.convertToI420(rgba, yuv, FourCC.ABGR);
            source.pushFrame(new VideoFrame(yuv, System.nanoTime()));
        } finally {
            yuv.release();
        }
    }

    @Override
    public synchronized boolean send(String text) {
        if (closed || orders.getState() != RTCDataChannelState.OPEN || orders.getBufferedAmount() > 65_536) return false;
        orders.sendAsync(new RTCDataChannelBuffer(ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8)), false));
        return true;
    }

    @Override
    public synchronized void stats(Consumer<String> out) {
        if (closed) return;
        pc.getStats(report -> {
            StringBuilder b = new StringBuilder();
            for (RTCStats s : report.getStats().values()) {
                switch (s.getType()) {
                    case OUTBOUND_RTP, REMOTE_INBOUND_RTP -> b.append(s).append('\n');
                    case CANDIDATE_PAIR -> {
                        if (Boolean.TRUE.equals(s.getAttributes().get("nominated"))) b.append(s).append('\n');
                    }
                    default -> {
                    }
                }
            }
            out.accept(b.toString());
        });
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        state.unregisterObserver();
        orders.unregisterObserver();
        pc.close();
        state.dispose();
        orders.dispose();
        // The library refuses to free a track something still holds.
        sender.dispose();
        video.dispose();
        track.dispose();
        source.dispose();
        factory.dispose();
        audio.dispose();
    }
}
