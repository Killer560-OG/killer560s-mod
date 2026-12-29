package com.killer560.hub.phonelink;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * One try at a direct line between this game and one phone, and the line once it stands. The offer and the answer travel inside the
 * encrypted messages of the pairing, so the relay can neither read nor change them, and the line's own encryption hangs on them.
 * From then on everything goes over it and the relay hears nothing.
 *
 * <p>There is no way round through a server: where the two networks do not let each other in, there is no line.
 */
final class PhoneDirect implements PhoneRtc.Events {

    /** The link this belongs to. Called on the link's thread. */
    interface Host {
        void say(JsonObject body);

        void said(JsonObject body);

        void direct(PhoneDirect d, boolean up);
    }

    static final int BITRATE = 6_000_000, MAX_FPS = 60;
    /** How long the own addresses are looked for at most, and once the public one is known; how long the phone may take to answer (it looks for
     *  its own first), and how long the two ends then try each other. */
    private static final long GATHER_MS = 8_000, FOUND_MS = 700, ANSWER_MS = 25_000, TRY_MS = 25_000;
    private static final int LOOK_MS = 2_000, MAX_WAYS = 200;
    private static final int MAX_PARTS = 16, MAX_PART = 1_200, MAX_LATE = 20;
    private static final Logger LOGGER = ModLog.get("killer560smod-phonelink");
    /** Opening and closing a line blocks, and the first one downloads. Never on a thread the library calls from. */
    private static final ScheduledExecutorService RTC = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-phoneline");
        t.setDaemon(true);
        return t;
    });

    /** Whose phone watches, one at a time. */
    private static volatile PhoneDirect viewer;

    private final Host host;
    private final long n;
    private final String[] parts = new String[MAX_PARTS];
    private volatile PhoneRtc.Line line;
    private volatile boolean up, over;
    private volatile boolean answered;
    private final long startedAt = System.currentTimeMillis();
    /** For the one log line of this try: kinds of addresses, never an address. */
    private volatile String mine = "", theirs = "", state = "not started";
    private volatile int late;
    private boolean logged;
    /** The router's port for this line; null without the switch. */
    private volatile PhonePort port;
    private volatile String noPort = "off";
    private volatile boolean settled;
    private String offer = "";
    private volatile PhoneQuality quality;
    private final PhoneRoom room = new PhoneRoom(BITRATE / 1000.0);
    private final PhoneShape shape = new PhoneShape();
    private volatile double down = 1;
    private volatile boolean reduced;
    /** Every way tried so far, by its name: one that is given up is gone from the library soon. */
    private final java.util.Map<String, Object[]> ways = new java.util.concurrent.ConcurrentHashMap<>();

    PhoneDirect(Host host, long n) {
        this.host = host;
        this.n = n;
        RTC.execute(this::open);
    }

    private void open() {
        if (over) return;
        try {
            if (!PhoneRtc.cached(PhoneStore.library())) tell("wait", "Your PC is downloading a 10 MB part, once.");
            PhoneRtc.load(PhoneStore.library());
            line = PhoneRtc.open(BITRATE, MAX_FPS, this);
            line.offer();
            PhoneConfig cfg = PhoneConfig.getInstance();
            if (cfg.isPort() && cfg.isPlay()) {
                port = PhonePort.ask();
                if (port == null) noPort = "another device has it";
            }
            if (port != null) port.ready.thenRun(() -> offerOut(false));
            if (over && port != null) port.close(); // ended before the port was known here
            RTC.schedule(() -> {
                settled = true;
                offerOut(true);
            }, GATHER_MS, TimeUnit.MILLISECONDS);
            RTC.schedule(() -> {
                if (!answered) end("nodirect", "Your phone's answer never reached your PC.");
            }, GATHER_MS + ANSWER_MS, TimeUnit.MILLISECONDS);
        } catch (IOException | RuntimeException | LinkageError e) {
            LOGGER.warn("[PhoneApp] no direct line", e);
            end("nolib", PhoneRtc.SUPPORTED ? "The direct line could not be set up on your PC: " + e.getMessage() : "The direct line needs Windows on your PC.");
        }
    }

    private void tell(String code, String text) {
        JsonObject o = new JsonObject();
        o.addProperty("r", "rtc");
        o.addProperty("n", n);
        o.addProperty(code.equals("sdp") ? "sdp" : "text", text);
        if (!code.equals("sdp")) o.addProperty("code", code);
        PhoneApp.run(() -> host.say(o));
    }

    /** The phone's answer, in parts: the relay takes 2 KB at a time from a phone; or an address it found later. Link thread. */
    void answer(JsonObject b) {
        try {
            if (b.has("ice")) {
                String c = b.get("ice").getAsString(), mid = b.get("mid").getAsString();
                int index = b.get("line").getAsInt();
                if (b.get("n").getAsLong() != n || c.length() > MAX_PART || mid.length() > 16 || late >= MAX_LATE) return;
                late++;
                theirs += kinds("a=" + c);
                RTC.execute(() -> {
                    if (line != null && !over) line.candidate(mid, index, c);
                });
                return;
            }
            int i = b.get("i").getAsInt(), of = b.get("of").getAsInt();
            String part = b.get("sdp").getAsString();
            if (answered || b.get("n").getAsLong() != n || i < 0 || of < 1 || i >= of || of > MAX_PARTS || part.length() > MAX_PART) return;
            parts[i] = part;
            StringBuilder all = new StringBuilder();
            for (int k = 0; k < of; k++) {
                if (parts[k] == null) return;
                all.append(parts[k]);
            }
            answered = true;
            theirs = kinds(all.toString()) + theirs;
            RTC.schedule(() -> {
                if (!up) end("nodirect", unreached());
            }, TRY_MS, TimeUnit.MILLISECONDS);
            RTC.execute(() -> {
                if (line == null || over) return;
                if (port != null && port.isOpen()) port.let(offer, all.toString());
                line.answer(all.toString());
                RTC.schedule(this::look, 500, TimeUnit.MILLISECONDS);
            });
        } catch (RuntimeException e) {
            // not one of ours
        }
    }

    /** {@link #RTC} only. */
    private void measure() {
        PhoneQuality q = quality;
        if (line == null || over) return;
        line.numbers(n -> {
            // The library does not know that the picture was made less for the line.
            if (reduced) n.put("qualityLimitationReason", "bandwidth");
            String said = q.look(n, viewer == this);
            if (said != null) LOGGER.info("[PhoneApp] direct line, the last minute: {}", said);
        });
        RTC.schedule(this::measure, PhoneQuality.STEP_S, TimeUnit.SECONDS);
    }

    /** {@link #RTC} only. */
    private void seek() {
        PhoneRtc.Line l = line;
        if (l == null || over) return;
        RTC.schedule(this::seek, PhoneRoom.STEP_MS, TimeUnit.MILLISECONDS);
        if (viewer != this) return;
        tryIt(() -> l.numbers(n -> tryIt(() -> {
            if (!(n.get("availableOutgoingBitrate") instanceof Number bits)) return;
            double more, kbit = bits.doubleValue() / 1000;
            quality.room(kbit);
            long now = System.nanoTime() / 1_000_000;
            PhoneShape.Step step;
            synchronized (room) {
                more = room.look(kbit, now);
                step = shape.look(n.get("targetBitrate") instanceof Number t ? t.doubleValue() / 1000 : Double.NaN, "video/H265".equals(n.get("mimeType")), now);
            }
            reduced = step != PhoneShape.STEPS[0];
            if (viewer == this) PhoneView.pace(step.fps());
            if (step.down() != down) {
                down = step.down();
                RTC.execute(() -> tryIt(() -> l.size(step.down())));
            }
            if (more > 0) RTC.execute(() -> tryIt(() -> l.seek(bits.intValue(), (int) (more * 1000))));
        })));
    }

    private volatile boolean lookFailed;

    /** A look for more room that fails costs that look only, never the line. */
    private void tryIt(Runnable what) {
        try {
            what.run();
        } catch (RuntimeException e) {
            if (!lookFailed) LOGGER.info("[PhoneApp] no look for more room: {}", e.toString());
            lookFailed = true;
        }
    }

    private void logQuality() {
        PhoneQuality q = quality;
        String said = q == null ? null : q.end();
        if (said != null) LOGGER.info("[PhoneApp] direct line ended {}", said);
    }

    private String unreached() {
        PhonePort p = port;
        return "Your phone and your PC can't reach each other directly." + (p != null && !p.isOpen()
                ? " Your PC's router did not open a port: " + p.state() + "." : PhoneConfig.getInstance().isPort() ? ""
                : " Open a Router Port on the Phone App card on your PC can help.");
    }

    private String parts() {
        long n = java.util.Arrays.stream(parts).filter(java.util.Objects::nonNull).count();
        return n == 0 ? "nothing" : n + " part(s)";
    }

    /** {@link #RTC} only. */
    private void look() {
        if (line == null || over || up) return;
        line.ways((id, way) -> {
            if (ways.size() < MAX_WAYS || ways.containsKey(id)) ways.put(id, way);
        });
        RTC.schedule(this::look, LOOK_MS, TimeUnit.MILLISECONDS);
    }

    /** " host4>srflx4 2x 14/0/0": the ways of each kind, how often they were asked, answered, and asked by the phone. */
    private String tried() {
        java.util.Map<String, long[]> sums = new java.util.TreeMap<>();
        for (Object[] w : ways.values()) {
            long[] sum = sums.computeIfAbsent((String) w[0], k -> new long[4]);
            sum[0]++;
            for (int i = 1; i < 4; i++) if (w[i] instanceof Number n) sum[i] += n.longValue();
        }
        StringBuilder out = new StringBuilder();
        sums.forEach((k, s) -> out.append(' ').append(k).append(' ').append(s[0]).append("x ").append(s[1]).append('/').append(s[2]).append('/').append(s[3]));
        return out.isEmpty() ? " nothing" : out.toString();
    }

    boolean isUp() { return up; }

    boolean send(String body) {
        PhoneRtc.Line l = line;
        return up && l != null && l.send(body);
    }

    // ---- the library's threads ---------------------------------------------------------------------------------------------

    @Override
    public void gathered() {
        settled = true;
        offerOut(false);
    }

    /** Once this PC's addresses are known and the router has answered, or when there is no more time. */
    private void offerOut(boolean now) {
        RTC.execute(() -> {
            PhonePort p = port;
            if (!settled || !now && p != null && !p.ready.isDone()) return;
            String sdp = line == null || over ? null : line.localOffer();
            if (sdp == null) return;
            if (p != null) sdp = p.into(sdp);
            offer = sdp;
            mine = kinds(sdp);
            tell("sdp", sdp);
        });
    }

    @Override
    public void found() { RTC.schedule(this::gathered, FOUND_MS, TimeUnit.MILLISECONDS); }

    @Override
    public void trying(String state) { this.state = state; }

    /** What the log may say of the addresses in an offer or answer: " host4 srflx4 srflx4". Two srflx4 of one phone are a network that gives
     *  every connection another port, -via6 one that only speaks IPv6. */
    static String kinds(String sdp) {
        StringBuilder out = new StringBuilder();
        for (String l : sdp.split("\\R")) {
            String[] w = l.trim().split(" ");
            if (!l.startsWith("a=candidate:") || w.length < 8 || !w[2].equalsIgnoreCase("udp")) continue;
            out.append(' ').append(PhoneRtc.kind(w[7], w[4]));
            if (w.length > 9 && w[8].equals("raddr") && w[9].contains(":") && !w[4].contains(":")) out.append("-via6");
        }
        return out.toString();
    }

    private void log(String outcome) {
        synchronized (this) {
            if (logged) return;
            logged = true;
        }
        LOGGER.info("[PhoneApp] direct line try: {} after {} s; phone's answer {}, {} later address(es); PC has{}; phone has{}; tried{}; last state {}; router port: {}", outcome,
                (System.currentTimeMillis() - startedAt) / 1000, answered ? "came" : parts() + " of it came", late, mine.isEmpty() ? " nothing" : mine,
                theirs.isEmpty() ? " nothing" : theirs, tried(), state, port == null ? noPort : port.state());
    }

    @Override
    public void up() {
        up = true;
        log("up");
        quality = new PhoneQuality();
        RTC.schedule(this::measure, PhoneQuality.STEP_S, TimeUnit.SECONDS);
        RTC.schedule(this::seek, PhoneRoom.STEP_MS, TimeUnit.MILLISECONDS);
        PhoneApp.run(() -> host.direct(this, true));
    }

    @Override
    public void down() {
        // The phone would wait for its own clock, 20 s more, before it tries again.
        if (up) end(null, null);
        else end("nodirect", unreached());
    }

    @Override
    public void heard(String text) {
        if (over) return;
        JsonObject b;
        try {
            b = JsonParser.parseString(text).getAsJsonObject();
        } catch (RuntimeException | StackOverflowError e) {
            return;
        }
        if (b.has("k")) {
            if (viewer == this) PhoneInput.heard(b);
        } else {
            PhoneApp.run(() -> host.said(b));
        }
    }

    @Override
    public void failed(String why) {
        // The library may quote the offer or answer, with a password or an address in it.
        LOGGER.warn("[PhoneApp] direct line: {}", why.replaceAll("(?s)a=.*", "").replaceAll("[0-9a-fA-F]*[.:][0-9a-fA-F.:]{3,}", "(address)"));
        end("nodirect", "The direct line could not be set up.");
    }

    // ---- the picture -------------------------------------------------------------------------------------------------------

    static boolean watched() { return viewer != null; }

    /** Client thread. */
    void view(int fps) {
        if (!up || over) return;
        PhoneDirect before = viewer;
        viewer = this;
        if (before != null && before != this) before.tellEnd("Another device watches now.");
        PhoneInput.letGo();
        PhoneView.start(line, fps);
    }

    /** Client thread. {@code why} is shown on the phone; null when it asked for it itself. */
    static void endView(String why) {
        PhoneDirect v = viewer;
        if (v == null) return;
        PhoneInput.letGo();
        PhoneInput.ended();
        viewer = null;
        PhoneView.stop();
        if (why != null) v.tellEnd(why);
    }

    private void tellEnd(String why) {
        JsonObject o = new JsonObject();
        o.addProperty("r", "viewend");
        o.addProperty("text", why);
        PhoneApp.run(() -> host.say(o));
    }

    /** Tells the phone what changed about the picture: its size, whose turn it is. */
    static void tellViewer(JsonObject o) {
        PhoneDirect v = viewer;
        if (v != null) v.send(o.toString());
    }

    // ---- the end -----------------------------------------------------------------------------------------------------------

    private void end(String code, String text) {
        synchronized (this) {
            if (over) return;
            over = true;
        }
        up = false;
        log("no line" + (code == null ? "" : " (" + code + ")"));
        logQuality();
        if (code != null) tell(code, text);
        PhoneApp.run(() -> host.direct(this, false));
        close();
    }

    /** What was sent before still goes out. The host is not told. */
    void close() {
        over = true;
        log("ended by the phone or the link");
        logQuality();
        up = false;
        if (viewer == this) Minecraft.getInstance().execute(() -> {
            if (viewer == this) endView(null);
        });
        PhonePort p = port;
        if (p != null) p.close();
        RTC.schedule(() -> {
            PhoneRtc.Line l = line;
            line = null;
            if (l != null) l.close();
        }, 300, TimeUnit.MILLISECONDS);
    }
}
