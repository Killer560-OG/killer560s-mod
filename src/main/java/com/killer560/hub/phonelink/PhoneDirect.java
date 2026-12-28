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
    /** How long the own addresses are looked for, and how long the two ends then try each other. */
    private static final long GATHER_MS = 2_500, TRY_MS = 25_000;
    private static final int MAX_PARTS = 16, MAX_PART = 1_200;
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
    private boolean answered;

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
            RTC.schedule(this::gathered, GATHER_MS, TimeUnit.MILLISECONDS);
            RTC.schedule(() -> {
                if (!up) end("nodirect", "Your phone and your PC can't reach each other directly.");
            }, GATHER_MS + TRY_MS, TimeUnit.MILLISECONDS);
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

    /** The phone's answer, in parts: the relay takes 2 KB at a time from a phone. Link thread. */
    void answer(JsonObject b) {
        try {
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
            RTC.execute(() -> {
                if (line != null && !over) line.answer(all.toString());
            });
        } catch (RuntimeException e) {
            // not one of ours
        }
    }

    boolean isUp() { return up; }

    boolean send(String body) {
        PhoneRtc.Line l = line;
        return up && l != null && l.send(body);
    }

    // ---- the library's threads ---------------------------------------------------------------------------------------------

    @Override
    public void gathered() {
        RTC.execute(() -> {
            String sdp = line == null || over ? null : line.localOffer();
            if (sdp != null) tell("sdp", sdp);
        });
    }

    @Override
    public void up() {
        up = true;
        LOGGER.info("[PhoneApp] direct line up");
        PhoneApp.run(() -> host.direct(this, true));
    }

    @Override
    public void down() { end(null, null); }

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
        LOGGER.warn("[PhoneApp] direct line: {}", why);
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
        if (code != null) tell(code, text);
        PhoneApp.run(() -> host.direct(this, false));
        close();
    }

    /** What was sent before still goes out. The host is not told. */
    void close() {
        over = true;
        up = false;
        if (viewer == this) Minecraft.getInstance().execute(() -> {
            if (viewer == this) endView(null);
        });
        RTC.schedule(() -> {
            PhoneRtc.Line l = line;
            line = null;
            if (l != null) l.close();
        }, 300, TimeUnit.MILLISECONDS);
    }
}
