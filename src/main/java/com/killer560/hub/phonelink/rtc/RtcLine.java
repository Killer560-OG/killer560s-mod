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
import dev.onvoid.webrtc.RTCStatsType;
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

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-phonelink");
    private final PhoneRtc.Events events;
    private static final int LEAST = 150_000;
    /**
     * The library's own numbers but for these. The picture's size is looked at every second or two, not every five, and for a larger one the last two
     * seconds count, not the last ten (the two memories must be equal: with a shorter second one it drops both). After losses the room may grow
     * threefold in a second, not by a third, and a look for more may ask for as much.
     */
    private static final java.util.Map<String, String> TRIALS = java.util.Map.of(
            "WebRTC-Video-QualityScalerSettings", "sampling_period_ms:2000,initial_scale_factor:1,scale_factor:0.5",
            "WebRTC-Video-QualityScaling", "Enabled-29,95,149,205,26,37,26,36,0.9995,0.9995,1",
            "WebRTC-Bwe-LossBasedBweV2", "MaxIncreaseFactor:3,BwRampupUpperBoundFactor:3,InstantUpperBoundTemporalWeightFactor:0.6",
            "WebRTC-Bwe-ProbingConfiguration", "loss_limited_scale:3");

    private final HeadlessAudioDeviceModule audio = new HeadlessAudioDeviceModule();
    private final PeerConnectionFactory factory;
    private final CustomVideoSource source = new CustomVideoSource();
    private final VideoTrack track;
    private final RTCPeerConnection pc;
    private final RTCRtpSender sender;
    private final RTCRtpTransceiver video;
    private final RTCDataChannel state, orders;
    private volatile boolean closed;
    private boolean offered;
    /** {@link #early} is its lock: the library's thread never waits for this line's own, someone may hold that and wait for the library. */
    private boolean answered;
    /** Addresses that came before the answer was taken in. */
    private final List<RTCIceCandidate> early = new ArrayList<>();

    public RtcLine(String[] stun, int bitrate, int fps, PhoneRtc.Events events) {
        this.events = events;
        factory = PeerConnectionFactory.builder().setFieldTrials(TRIALS).setAudioDeviceModule(audio).setVideoEncoderFactory(new HardwareVideoEncoderFactory()).build();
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
        prefer(RTCDegradationPreference.MAINTAIN_FRAMERATE);
        RTCRtpSendParameters p = sender.getParameters();
        p.encodings.get(0).maxBitrate = bitrate;
        p.encodings.get(0).maxFramerate = (double) fps;
        sender.setParameters(p);
        pc.setBitrate(LEAST, Math.min(bitrate, 2_000_000), bitrate);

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
    public void candidate(String mid, int index, String candidate) {
        RTCIceCandidate c = new RTCIceCandidate(mid, index, candidate);
        synchronized (early) {
            if (!answered) {
                early.add(c);
                return;
            }
        }
        synchronized (this) {
            if (!closed) pc.addIceCandidate(c);
        }
    }

    private final class Done implements SetSessionDescriptionObserver {
        private final String what;

        private Done(String what) { this.what = what; }

        @Override
        public void onSuccess() {
            if (!what.equals("answer")) return;
            List<RTCIceCandidate> now;
            synchronized (early) {
                answered = true;
                now = List.copyOf(early);
                early.clear();
            }
            if (!closed) now.forEach(pc::addIceCandidate);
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
    public synchronized void numbers(Consumer<java.util.Map<String, Object>> out) {
        if (closed) return;
        pc.getStats(report -> {
            java.util.Map<String, Object> all = new java.util.HashMap<>();
            for (RTCStats s : report.getStats().values()) {
                boolean way = s.getType() == RTCStatsType.CANDIDATE_PAIR;
                if (way ? Boolean.TRUE.equals(s.getAttributes().get("nominated")) : s.getType() == RTCStatsType.OUTBOUND_RTP || s.getType() == RTCStatsType.REMOTE_INBOUND_RTP) {
                    // The way counts bytes and packets too, those of the picture are the ones asked for.
                    s.getAttributes().forEach((k, v) -> {
                        if (!way || k.equals("availableOutgoingBitrate") || k.equals("currentRoundTripTime")) all.put(k, v);
                    });
                }
            }
            out.accept(all);
        });
    }

    @Override
    public synchronized void seek(int room, int more) {
        if (closed) return;
        // Only a raised limit makes the library look. The lower one stays above the estimate, so it takes nothing away.
        int[] l = limits(room, more);
        pc.setBitrate(LEAST, null, l[0]);
        pc.setBitrate(LEAST, null, l[1]);
    }

    /** The lower and the higher limit of a look, both above {@link #LEAST}: the library refuses one below it. */
    int[] limits(int room, int more) {
        int low = Math.max(LEAST + 1, Math.min(more - 1, room + room / 10));
        return new int[]{low, Math.max(low + 1, more)};
    }

    /** Only a wish: the line goes on without it. */
    private void prefer(RTCDegradationPreference what) {
        try {
            RTCRtpSendParameters p = sender.getParameters();
            p.degradationPreference = what;
            sender.setParameters(p);
        } catch (RuntimeException e) {
            LOGGER.info("[PhoneApp] the picture's preference {} was refused: {}", what, e.toString());
        }
    }

    @Override
    public synchronized void full() {
        if (closed) return;
        // Going to or from BALANCED is what makes the library forget the size it went down to.
        prefer(RTCDegradationPreference.BALANCED);
        prefer(RTCDegradationPreference.MAINTAIN_FRAMERATE);
    }

    @Override
    public synchronized void ways(java.util.function.BiConsumer<String, Object[]> out) {
        if (closed) return;
        pc.getStats(report -> report.getStats().forEach((id, s) -> {
            if (s.getType() != RTCStatsType.CANDIDATE_PAIR) return;
            var a = s.getAttributes();
            RTCStats here = report.getStats().get(String.valueOf(a.get("localCandidateId"))), there = report.getStats().get(String.valueOf(a.get("remoteCandidateId")));
            if (here != null && there != null) out.accept(id, new Object[]{kind(here) + ">" + kind(there), a.get("requestsSent"), a.get("responsesReceived"), a.get("requestsReceived")});
        }));
    }

    private static String kind(RTCStats s) {
        Object ip = s.getAttributes().getOrDefault("address", s.getAttributes().get("ip"));
        return PhoneRtc.kind(String.valueOf(s.getAttributes().get("candidateType")).toLowerCase(java.util.Locale.ROOT), ip == null ? null : ip.toString());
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
