package com.killer560.hub.phonelink;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Phone App: a paired phone sees what the game is doing and can ask for the actions in {@link PhoneActions}. A device is paired with the
 * PC: every open game with the card on has its own relay socket and its own keys for each one ({@link PhoneStore}); the relay passes on frames it cannot read (docs in the relay's PROTOCOL.md "Phone App").
 *
 * <p>Two threads: everything about links, keys and limits runs on {@link #IO}; the game is read and acted on only on the client thread.
 */
public final class PhoneApp {

    /** What a link sends through: the relay socket, or a test's own end. */
    public interface Wire {
        void send(String frame);

        void close();

        default void keepAlive(long now) {
        }
    }

    public enum PairState { OFF, WAITING, CODE, DIGITS, DONE, FAILED }

    /** One pairing as the menu shows it. */
    public record Pair(PairState state, String code, String message, long until) {
    }

    /** This start of the game, as the relay and the phone tell several open ones apart. */
    static final String GAME = HexFormat.of().formatHex(PhoneCrypto.random(8));

    private record Confirm(long id, String action, JsonObject args, long until) {
    }

    private static final Logger LOGGER = ModLog.get("killer560smod-phonelink");
    static final long PAIR_MS = 5 * 60_000, CONFIRM_MS = 30_000, LATE_MS = 30_000, WATCH_MS = 150_000, STATE_MS = 5_000;
    static final int ADDS_PER_HOUR = 5, ACTIONS_PER_MIN = 30, LINES_PER_10_MIN = 12, CONFIRMED_PER_MIN = 6, CHAT_MS = 3_000;
    /** The relay cuts the line at 40 frames a minute; the state stops first, so answers still fit. */
    private static final int FRAMES_PER_MIN = 38, STATE_FRAMES_PER_MIN = 24;
    /** Plain bytes of one state message: with the encryption and base64 still under the relay's 16 KB. */
    private static final int MAX_STATE = 10_000;
    private static final long MIN_BACKOFF_MS = 5_000, MAX_BACKOFF_MS = 300_000;
    /** The relay's close code for too much data in ten minutes. */
    private static final int FULL = 4012;
    private static final Pair NO_PAIR = new Pair(PairState.OFF, "", "", 0);

    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-phonelink");
        t.setDaemon(true);
        return t;
    });

    /** By phone id. {@link #IO} only. */
    private static final Map<String, Link> LINKS = new LinkedHashMap<>();
    private static volatile boolean watched, stateNow;
    private static boolean wasOn;
    private static int ticks;
    private static long stateAt;
    private static JsonArray lastAutos;

    private static PhonePairing pairing;
    private static PhoneSocket pairSocket;
    private static volatile Pair pair = NO_PAIR;
    private static volatile Runnable watcher;

    private PhoneApp() {
    }

    static void run(Runnable r) {
        IO.execute(() -> {
            try {
                r.run();
            } catch (RuntimeException e) {
                LOGGER.error("[PhoneApp] failed", e);
            }
        });
    }

    static void register() {
        com.killer560.hub.util.OutgoingChat.held = PhoneInput::holdsChat;
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("PhoneApp.send", PhoneActions::tick));
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("PhoneInput", PhoneInput::tick));
        PhoneNote.register();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("PhoneApp", PhoneApp::tick));
        ClientLifecycleEvents.CLIENT_STOPPING.register(c -> run(PhoneApp::closeAll));
        run(PhonePort::sweep);
    }

    private static void tick(Minecraft mc) {
        if (!PhoneConfig.getInstance().isEnabled()) {
            if (wasOn) {
                wasOn = false;
                PhoneDirect.endView("The Phone App was switched off on the PC.");
                PhonePort.closeAny();
                PhoneActions.dropWaiting();
                run(PhoneApp::closeAll);
            }
            return;
        }
        if (!wasOn) run(PhoneStore::forgetStops);
        wasOn = true;
        if (!PhoneConfig.getInstance().isPlay()) PhoneDirect.endView("Phone Can Play was switched off on the PC.");
        if (!PhoneConfig.getInstance().isPlay() || !PhoneConfig.getInstance().isPort()) PhonePort.closeAny();
        boolean second = ++ticks % 20 == 0;
        if (second) {
            run(PhoneApp::maintain);
            PhoneAway.tick(mc);
        }
        if (!watched || !second && !stateNow) return;
        long now = System.currentTimeMillis();
        JsonArray autos = PhoneState.autos();
        if (!stateNow && now - stateAt < STATE_MS && autos.equals(lastAutos)) return;
        stateNow = false;
        stateAt = now;
        lastAutos = autos;
        JsonObject s = PhoneState.collect(mc);
        UUID me = mc.getUser().getProfileId();
        run(() -> {
            long at = System.currentTimeMillis();
            if (LINKS.values().stream().anyMatch(l -> !l.brief && l.watching(at))) PhoneState.slow(s, me);
            for (Link l : LINKS.values()) {
                if (l.watching(System.currentTimeMillis())) l.state(s);
            }
        });
    }

    /** Once a second while the card is on. */
    private static void maintain() {
        long now = System.currentTimeMillis();
        if (PhoneStore.stoppedElsewhere(GAME)) {
            stopAll(r -> {
                PhoneStore.note("Stop Everything", true, r);
                ModChat.log("Phone App", ModChat.text("Stopped from your phone, through another open game: " + r));
            });
        }
        if (PhoneStore.refresh()) {
            // Another game let one in, renamed or removed one.
            for (Link l : List.copyOf(LINKS.values())) {
                PhoneStore.Phone p = PhoneStore.known().stream().filter(x -> x.id().equals(l.phone.id())).findFirst().orElse(null);
                if (p == null) l.gone();
                else l.phone = p;
            }
            changed();
        }
        for (PhoneStore.Phone p : PhoneStore.known()) {
            Link l = LINKS.computeIfAbsent(p.id(), id -> new Link(p));
            if (l.wire == null && now >= l.nextTry) l.dial();
        }
        boolean any = false, here = false;
        for (Link l : LINKS.values()) {
            if (l.wire != null) l.wire.keepAlive(now);
            l.expire(now);
            any |= l.watching(now);
            here |= l.direct() || l.watching(now) && !l.left;
        }
        watched = any;
        PhoneAway.look(here);
        if (pairing != null && now > pair.until()) endPairing(PairState.FAILED, "The code ran out.");
        else if (pairSocket != null) pairSocket.keepAlive(now);
    }

    private static void closeAll() {
        LINKS.values().forEach(Link::close);
        LINKS.clear();
        watched = false;
        endPairing(PairState.OFF, "");
    }

    // ---- pairing -------------------------------------------------------------------------------------------------------

    public static Pair pair() { return pair; }

    /** Told on the client thread when {@link #pair} or the list of phones changes. */
    /** What came of the last router port, for the card. */
    public static String routerPort() { return PhonePort.said(); }

    public static void watch(Runnable r) { watcher = r; }

    private static void show(Pair p) {
        pair = p;
        changed();
    }

    static void changed() {
        Runnable r = watcher;
        if (r != null) Minecraft.getInstance().execute(r);
    }

    public static void startPairing() {
        if (!PhoneConfig.getInstance().isEnabled() || PhoneInput.playing()) return; // a phone that plays does not let in another
        run(() -> {
            endPairing(PairState.OFF, "");
            if (PhoneStore.known().size() >= PhoneStore.MAX_DEVICES) {
                show(new Pair(PairState.FAILED, "", "At most " + PhoneStore.MAX_DEVICES + " devices. Unpair one first.", 0));
                return;
            }
            PhonePairing p = pairing = new PhonePairing(PhoneCrypto.newCode());
            show(new Pair(PairState.WAITING, "", "Asking the relay...", System.currentTimeMillis() + PAIR_MS));
            pairSocket = new PhoneSocket("pair", PhoneCrypto.pairRoom(p.code), new PhoneSocket.Owner() {
                @Override
                public void opened() {
                    if (pairing != p) return;
                    show(new Pair(PairState.CODE, p.code.substring(0, 5) + "-" + p.code.substring(5), "", System.currentTimeMillis() + PAIR_MS));
                }

                @Override
                public void heard(String text) {
                    JsonObject m = pairing == p ? parse(text) : null;
                    if (m == null) return;
                    switch (PhoneActions.text(m, "t")) {
                        case "peer" -> {
                            if (m.has("on") && m.get("on").getAsBoolean()) pairSocket.send(p.first());
                            else endPairing(PairState.FAILED, "The phone left. Get a new code.");
                        }
                        case "p2" -> {
                            String answer = p.answer(m);
                            if (answer == null) return;
                            pairSocket.send(answer);
                            show(new Pair(PairState.DIGITS, "", "", pair.until()));
                        }
                        default -> {
                        }
                    }
                }

                @Override
                public void closed(int code, String why) {
                    if (pairing == p) endPairing(PairState.FAILED, code == -1 ? "Couldn't reach the relay. Try again later." : "The code ran out.");
                }
            });
        });
    }

    /** The six digits the phone shows, typed by the player. One try. */
    public static void typeDigits(String digits) {
        run(() -> {
            PhonePairing p = pairing;
            if (p == null || !p.waitsForDigits()) return;
            if (!p.typed(digits)) {
                pairSocket.send("{\"t\":\"px\",\"why\":\"digits\"}");
                LOGGER.info("[PhoneApp] a pairing ended: wrong digits");
                endPairing(PairState.FAILED, "Wrong numbers. Get a new code.");
                return;
            }
            long now = System.currentTimeMillis();
            if (!PhoneStore.add(PhoneStore.Phone.of("Phone", p.root(), now, now))) {
                endPairing(PairState.FAILED, "The pairing could not be saved. Try again.");
                return;
            }
            pairSocket.send(p.done());
            endPairing(PairState.DONE, "Paired.");
            LOGGER.info("[PhoneApp] a phone was paired");
            ModChat.send("Phone App", ModChat.good("A phone was paired."), ModChat.text(" Remove it on the Phone App card."));
        });
    }

    public static void cancelPairing() { run(() -> endPairing(PairState.OFF, "")); }

    private static void endPairing(PairState state, String message) {
        if (pairSocket != null) pairSocket.close();
        pairSocket = null;
        boolean had = pairing != null;
        pairing = null;
        if (had || pair.state() != state) show(new Pair(state, "", message, 0));
    }

    /** The paired phones for the menu: never the key. */
    public record Paired(String id, String name, long pairedAt, long seenAt) {
    }

    public static List<Paired> paired() {
        return PhoneStore.known().stream().map(p -> new Paired(p.id(), p.name(), p.pairedAt(), p.seenAt())).toList();
    }

    public static void unpair(String id) {
        run(() -> {
            if (!PhoneStore.remove(id)) {
                ModChat.send("Phone App", ModChat.bad("The device was not removed: its file is busy. Try again."));
                return;
            }
            Link l = LINKS.get(id);
            if (l != null) l.gone();
            LOGGER.info("[PhoneApp] a phone was removed");
            changed();
        });
    }

    /** The name typed on the card. The card is not built again for it: he may still be typing. */
    public static void rename(String id, String typed) {
        String name = cleanName(typed);
        if (name != null) run(() -> named(id, name));
    }

    private static boolean named(String id, String name) {
        if (!PhoneStore.update(id, p -> p.named(name))) return false;
        Link l = LINKS.get(id);
        if (l != null) l.phone = l.phone.named(name);
        return true;
    }

    private static String cleanName(String s) {
        String name = s.replaceAll("[\\p{Cntrl}§]", "").strip();
        return name.isEmpty() || name.length() > 24 ? null : name;
    }

    /** Stops every automation here and drops what waits for a confirm. {@code then} hears what stopped, on the link's thread. */
    private static void stopAll(java.util.function.Consumer<String> then) {
        dropConfirms();
        Minecraft.getInstance().execute(() -> {
            List<String> stopped = PhoneActions.stopEverything();
            String said = stopped.isEmpty() ? "Nothing was running." : "Stopped " + String.join(", ", stopped) + ".";
            run(() -> then.accept(said));
        });
    }

    private static JsonObject parse(String text) {
        try {
            JsonElement e = JsonParser.parseString(text);
            return e.isJsonObject() ? e.getAsJsonObject() : null;
        } catch (RuntimeException | StackOverflowError e) {
            return null;
        }
    }

    // ---- one phone -----------------------------------------------------------------------------------------------------

    private static final class Link implements PhoneSocket.Owner, PhoneDirect.Host {
        private PhoneStore.Phone phone;
        private final PhoneChannel channel;
        private Wire wire;
        /** The try at a direct line, or the line: once it is up nothing more goes through the relay. */
        private PhoneDirect direct;
        private final Deque<Long> tries = new ArrayDeque<>();
        /** The phone looks at another game: see {@link PhoneState#BRIEF}. */
        private boolean brief;
        /** The relay said the phone went, and nothing came from it since. A hint: only {@link PhoneAway} goes by it. */
        private boolean left;
        private long nextTry, backoff = MIN_BACKOFF_MS, openedAt, heardAt, lastChat;
        /** Each section as this phone last got it. */
        private final Map<String, JsonElement> told = new HashMap<>();
        private final Map<String, Confirm> confirms = new LinkedHashMap<>();
        private final Deque<Long> frames = new ArrayDeque<>(), actions = new ArrayDeque<>(), confirmed = new ArrayDeque<>();

        private Link(PhoneStore.Phone phone) {
            this.phone = phone;
            channel = new PhoneChannel(phone.root());
        }

        private void dial() { wire = new PhoneSocket("link", phone.id(), this); }

        /** Its device was removed. */
        private void gone() {
            JsonObject o = new JsonObject();
            o.addProperty("r", "unpaired");
            send(o);
            close();
            LINKS.remove(phone.id());
        }

        private void close() {
            if (wire != null) wire.close();
            wire = null;
            if (direct != null) direct.close();
            direct = null;
            reset();
        }

        private boolean direct() { return direct != null && direct.isUp(); }

        private void reset() {
            channel.reset();
            if (direct()) return; // the relay's line went, this one did not
            confirms.clear();
            heardAt = 0;
        }

        @Override
        public void opened() { openedAt = System.currentTimeMillis(); }

        @Override
        public void closed(int code, String why) {
            long now = System.currentTimeMillis();
            if (openedAt > 0 && now - openedAt > 60_000) backoff = MIN_BACKOFF_MS;
            openedAt = 0;
            nextTry = now + backoff + ThreadLocalRandom.current().nextLong(backoff / 2);
            backoff = Math.min(MAX_BACKOFF_MS, backoff * 2);
            if (code == FULL) {
                // "too much data, back in 412 s": sooner it would only be refused again.
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,3}) s$").matcher(why == null ? "" : why);
                int secs = m.find() ? Math.min(600, Integer.parseInt(m.group(1))) : 600;
                nextTry = now + secs * 1000L + ThreadLocalRandom.current().nextLong(3_000);
                backoff = MIN_BACKOFF_MS;
                if (!direct()) ModChat.send("Phone App", ModChat.text("A lot went to " + phone.name() + ", so the line is paused. It comes back by itself in about "
                        + Math.max(1, Math.round(secs / 60f)) + " min."));
            }
            wire = null;
            reset();
            LOGGER.info("[PhoneApp] line closed ({}); next try in {} s", code, (nextTry - now) / 1000);
        }

        private boolean watching(long now) { return (direct() || channel.ready()) && now - heardAt < WATCH_MS; }

        @Override
        public void heard(String text) {
            JsonObject m = parse(text);
            if (m == null) return;
            switch (PhoneActions.text(m, "t")) {
                case "hi" -> {
                    String answer = channel.hello(m);
                    if (answer != null) raw(answer);
                }
                case "m" -> {
                    JsonObject body = channel.open(m);
                    if (body != null) said(body);
                }
                case "peer" -> left = m.has("on") && !m.get("on").getAsBoolean();
                default -> {
                }
            }
        }

        private static boolean room(Deque<Long> times, int most, long now) {
            while (!times.isEmpty() && now - times.peekFirst() >= 60_000) times.removeFirst();
            return times.size() < most;
        }

        private boolean raw(String frame) {
            long now = System.currentTimeMillis();
            if (wire == null || !room(frames, FRAMES_PER_MIN, now)) return false;
            frames.addLast(now);
            wire.send(frame);
            return true;
        }

        @Override
        public void say(JsonObject body) { send(body); }

        @Override
        public void direct(PhoneDirect d, boolean up) {
            if (direct != d) return;
            if (up) {
                told.clear();
                watched = stateNow = true;
            } else {
                direct = null;
            }
        }

        private void send(JsonObject body) {
            if (direct()) {
                body.addProperty("at", System.currentTimeMillis());
                direct.send(body.toString());
                return;
            }
            // Asked first: a sealed frame that is not sent would leave a hole in the counter.
            if (!channel.ready() || wire == null || !room(frames, FRAMES_PER_MIN, System.currentTimeMillis())) return;
            body.addProperty("at", System.currentTimeMillis());
            raw(channel.seal(body));
        }

        /** Sends the sections that changed, in as many messages as their size takes. */
        private void state(JsonObject all) {
            JsonObject part = new JsonObject();
            int size = 0;
            for (Map.Entry<String, JsonElement> e : all.entrySet()) {
                if (brief && !PhoneState.BRIEF.contains(e.getKey()) || e.getValue().equals(told.get(e.getKey()))) continue;
                int n = e.getValue().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
                if (n > MAX_STATE) continue;
                if (size > 0 && size + n > MAX_STATE) {
                    if (!state1(part)) return;
                    part = new JsonObject();
                    size = 0;
                }
                part.add(e.getKey(), e.getValue());
                size += n + 20;
            }
            if (size > 0) state1(part);
        }

        private boolean state1(JsonObject part) {
            if (!direct() && !room(frames, STATE_FRAMES_PER_MIN, System.currentTimeMillis())) return false;
            part.entrySet().forEach(e -> told.put(e.getKey(), e.getValue()));
            JsonObject o = new JsonObject();
            o.addProperty("r", "state");
            o.add("s", part);
            send(o);
            return true;
        }

        private void result(long id, String what, PhoneActions.Result r, JsonArray items) { result(id, what, r, "items", items); }

        private void result(long id, String what, PhoneActions.Result r, String key, JsonElement more) {
            JsonObject o = new JsonObject();
            o.addProperty("r", "result");
            o.addProperty("id", id);
            o.addProperty("ok", r.ok());
            o.addProperty("code", r.code());
            o.addProperty("text", r.text());
            if (more != null) o.add(key, more);
            send(o);
            if (what == null) return;
            PhoneStore.note(what, r.ok(), r.text());
            ModChat.log("Phone App", ModChat.text(phone.name() + ": " + what + (r.ok() ? ": " : " not done: ") + r.text()));
            stateNow = true;
        }

        /** The phone asks for a direct line, answers the offer, or wants the picture. */
        private void line(String a, JsonObject b, long now) {
            if (a.equals("rtc")) {
                if (b.has("sdp")) {
                    if (direct != null) direct.answer(b);
                } else if (!direct() && b.has("n") && room(tries, LINES_PER_10_MIN, now / 10)) {
                    tries.addLast(now / 10);
                    if (direct != null) direct.close();
                    direct = new PhoneDirect(this, b.get("n").getAsLong());
                }
                return;
            }
            boolean on = b.has("on") && b.get("on").getAsBoolean();
            int fps = b.has("fps") && b.get("fps").getAsInt() == 30 ? 30 : PhoneDirect.MAX_FPS;
            PhoneDirect d = direct;
            Minecraft.getInstance().execute(() -> {
                if (!on) PhoneDirect.endView(null);
                else if (d != null && PhoneConfig.getInstance().isEnabled() && PhoneConfig.getInstance().isPlay()) d.view(fps);
            });
        }

        private static boolean fresh(JsonObject b, long now) {
            try {
                return Math.abs(now - b.get("at").getAsLong()) <= LATE_MS;
            } catch (RuntimeException e) {
                return false;
            }
        }

        @Override
        public void said(JsonObject b) {
            long now = System.currentTimeMillis();
            String a = PhoneActions.text(b, "a");
            // Meant for another open game: a relay that mixes up two lines gets nothing done here.
            if (b.has("g") && !a.equals("stop") && !GAME.equals(PhoneActions.text(b, "g"))) return;
            heardAt = now;
            left = false;
            if (a.equals("sync") || a.equals("hb")) {
                boolean was = brief;
                brief = b.has("brief");
                if (a.equals("sync")) told.clear();
                if (a.equals("sync") || was && !brief) watched = stateNow = true;
                if (a.equals("sync") && now - phone.seenAt() > 60_000) {
                    phone = phone.seen(now);
                    PhoneStore.update(phone.id(), p -> p.seen(now));
                }
                return;
            }
            if (a.equals("rtc") || a.equals("view")) {
                // A relay may hold one back: a line or the picture is asked for now or not at all.
                if (!fresh(b, now) && (a.equals("rtc") || b.has("on") && b.get("on").getAsBoolean())) return;
                line(a, b, now);
                return;
            }
            long id;
            try {
                id = b.has("id") ? b.get("id").getAsLong() : 0;
            } catch (RuntimeException e) {
                return;
            }
            boolean late = !fresh(b, now);
            // Before every limit, and before whatever else waits.
            if (a.equals("stop")) {
                stopAll(r -> result(id, "Stop Everything", PhoneActions.Result.ok(r), null));
                PhoneStore.tellStop(GAME);
                return;
            }
            Confirm c = a.equals("confirm") || a.equals("dismiss") ? confirms.remove(PhoneActions.text(b, "cid")) : null;
            if (a.equals("dismiss")) {
                if (c != null) result(c.id(), null, PhoneActions.Result.no("dismissed", "Not done."), null);
                return;
            }
            if (a.equals("confirm")) {
                if (c == null) return;
                if (late || now > c.until()) result(c.id(), c.action(), PhoneActions.Result.no("expired", "The confirm came too late."), null);
                else if (!room(confirmed, CONFIRMED_PER_MIN, now)) result(c.id(), c.action(), tooFast(), null);
                else if (c.action().equals("chat") && now - lastChat < CHAT_MS) result(c.id(), c.action(), tooFast(), null);
                else {
                    confirmed.addLast(now);
                    if (c.action().equals("chat")) lastChat = now;
                    if (c.action().equals("dev.remove")) remove(c.id(), c.args());
                    else act(c.id(), c.action(), c.args(), true);
                }
                return;
            }
            if (!room(actions, ACTIONS_PER_MIN, now)) {
                result(id, null, tooFast(), null);
                return;
            }
            actions.addLast(now);
            if (late) {
                result(id, a.length() > 16 ? "?" : a, PhoneActions.Result.no("late", "It came too late and was not done."), null);
                return;
            }
            switch (a) {
                case "history" -> result(id, null, PhoneActions.Result.ok(""), PhoneStore.history());
                case "name" -> name(id, phone, PhoneActions.text(b, "name"));
                case "dev.name" -> name(id, device(b), PhoneActions.text(b, "name"));
                case "devices" -> {
                    JsonArray items = new JsonArray();
                    for (PhoneStore.Phone p : PhoneStore.known()) {
                        JsonObject o = new JsonObject();
                        o.addProperty("id", p.device());
                        o.addProperty("name", p.name());
                        o.addProperty("me", p.id().equals(phone.id()));
                        o.addProperty("pairedAt", p.pairedAt());
                        o.addProperty("seenAt", p.seenAt() == 0 ? null : p.seenAt());
                        items.add(o);
                    }
                    result(id, null, PhoneActions.Result.ok(""), items);
                }
                case "dev.remove" -> {
                    PhoneStore.Phone p = device(b);
                    if (p == null) result(id, null, GONE, null);
                    else ask(id, a, b, PhoneActions.Plan.ask("Remove " + p.name() + "?",
                            "It can't see or control any of your games until you let it in again.", null), stops);
                }
                case "dev.add" -> letIn(id, b);
                case "unpair" -> {
                    result(id, "Unpair", PhoneActions.Result.ok("Unpaired."), null);
                    unpair(phone.id());
                }
                default -> act(id, a, b, false);
            }
        }

        private static final PhoneActions.Result GONE = PhoneActions.Result.no("args", "That device is not in the list any more.");

        private static PhoneStore.Phone device(JsonObject b) {
            String id = PhoneActions.text(b, "dev");
            return PhoneStore.known().stream().filter(p -> p.device().equals(id)).findFirst().orElse(null);
        }

        private void name(long id, PhoneStore.Phone p, String typed) {
            String name = cleanName(typed);
            if (p == null) result(id, null, GONE, null);
            else if (name == null) result(id, null, PhoneActions.Result.no("args", "A name has 1 to 24 characters."), null);
            else if (!named(p.id(), name)) result(id, null, NOT_SAVED, null);
            else {
                changed();
                result(id, "Name", PhoneActions.Result.ok((p.id().equals(phone.id()) ? "This phone" : p.name()) + " is now " + name + "."), null);
            }
        }

        private static final PhoneActions.Result NOT_SAVED = PhoneActions.Result.no("refused", "The PC could not save it. Try again.");

        private void remove(long id, JsonObject args) {
            PhoneStore.Phone p = device(args);
            if (p == null) result(id, null, GONE, null);
            else {
                result(id, "Remove " + p.name(), PhoneActions.Result.ok(p.name() + " was removed."), null);
                unpair(p.id());
            }
        }

        /**
         * Lets in a device whose key a paired one vouches for: the player compared six digits between the two. The key pair made here is
         * new, so the device that vouched never learns the key it helped to make.
         */
        private void letIn(long id, JsonObject b) {
            long now = System.currentTimeMillis();
            String pub = PhoneActions.text(b, "pub"), typed = cleanName(PhoneActions.text(b, "name")), name = typed == null ? "Device" : typed;
            while (!ADDED.isEmpty() && now - ADDED.peekFirst() >= 3_600_000) ADDED.removeFirst();
            PhoneActions.Result no = PhoneInput.watched() ? PhoneActions.Result.no("refused", "Not while a phone plays. Close Watch and play first.")
                    : PhoneStore.known().size() >= PhoneStore.MAX_DEVICES
                    ? PhoneActions.Result.no("refused", "At most " + PhoneStore.MAX_DEVICES + " devices. Remove one first.")
                    : ADDED.size() >= ADDS_PER_HOUR ? PhoneActions.Result.no("rate", "At most " + ADDS_PER_HOUR + " new devices an hour.")
                    : USED.contains(pub) ? PhoneActions.Result.no("refused", "That device was let in already.") : null;
            if (no != null) {
                result(id, "Let In " + name, no, null);
                return;
            }
            byte[] root, mine, nonce = PhoneCrypto.random(16);
            try {
                byte[] theirs = PhoneCrypto.unb64(pub), n = PhoneCrypto.unb64(PhoneActions.text(b, "n"));
                if (n.length != 16) throw new IllegalArgumentException();
                java.security.KeyPair pair = PhoneCrypto.keyPair();
                mine = PhoneCrypto.rawPublic(pair);
                root = PhoneCrypto.hkdf(PhoneCrypto.agree(pair, theirs),
                        PhoneCrypto.sha("k560phone-dev-v1", theirs, n, mine, nonce, PhoneStore.pcId()), "root", 32);
            } catch (java.security.GeneralSecurityException | RuntimeException e) {
                result(id, null, PhoneActions.Result.no("args", "That is not a device's key."), null);
                return;
            }
            if (!PhoneStore.add(PhoneStore.Phone.of(name, root, now, 0))) {
                result(id, null, NOT_SAVED, null);
                return;
            }
            ADDED.addLast(now);
            USED.add(pub);
            changed();
            JsonObject dev = new JsonObject();
            dev.addProperty("pub", PhoneCrypto.b64(mine));
            dev.addProperty("n", PhoneCrypto.b64(nonce));
            dev.addProperty("pc", PhoneStore.pcId());
            result(id, "Let In " + name, PhoneActions.Result.ok(name + " was let in."), "dev", dev);
            ModChat.send("Phone App", ModChat.good(name + " was let in from " + phone.name() + "."), ModChat.text(" Not you? Unpair both on the Phone App card."));
        }

        private static PhoneActions.Result tooFast() { return PhoneActions.Result.no("rate", "Too many at once. Try again in a moment."); }

        /** Plans on the client thread; runs at once or asks the phone first. */
        private void act(long id, String action, JsonObject args, boolean confirmedNow) {
            int before = stops;
            Minecraft.getInstance().execute(() -> {
                PhoneActions.Plan p = PhoneActions.plan(action, args);
                java.util.function.Consumer<PhoneActions.Result> done = r -> run(() -> result(id, what(action, args), r, null));
                if (p.refused() != null) done.accept(p.refused());
                else if (p.title() == null || confirmedNow) p.run().accept(done);
                else run(() -> ask(id, action, args, p, before));
            });
        }

        private void ask(long id, String action, JsonObject args, PhoneActions.Plan p, int before) {
            if (before != stops) {
                result(id, null, PhoneActions.Result.no("stopped", "Stop Everything came first."), null);
                return;
            }
            String cid = HexFormat.of().formatHex(PhoneCrypto.random(8));
            long until = System.currentTimeMillis() + CONFIRM_MS;
            confirms.put(cid, new Confirm(id, action, args, until));
            JsonObject o = new JsonObject();
            o.addProperty("r", "confirm");
            o.addProperty("id", id);
            o.addProperty("cid", cid);
            o.addProperty("title", p.title());
            o.addProperty("text", p.text());
            o.addProperty("until", until);
            send(o);
        }

        private void expire(long now) {
            for (Map.Entry<String, Confirm> e : new ArrayList<>(confirms.entrySet())) {
                if (now > e.getValue().until() && confirms.remove(e.getKey()) != null) {
                    result(e.getValue().id(), null, PhoneActions.Result.no("expired", "Nobody confirmed it."), null);
                }
            }
        }
    }

    /** New devices let in this hour, and the keys they came with since the game started (at most five an hour). */
    private static final Deque<Long> ADDED = new ArrayDeque<>();
    private static final java.util.Set<String> USED = new java.util.HashSet<>();

    /** Stop Everything presses: a plan made before one is not asked about after it. */
    private static int stops;

    private static void dropConfirms() {
        stops++;
        for (Link l : LINKS.values()) {
            List<Confirm> old = List.copyOf(l.confirms.values());
            l.confirms.clear();
            old.forEach(c -> l.result(c.id(), null, PhoneActions.Result.no("stopped", "Stop Everything came first."), null));
        }
    }

    /** The action as the history and log name it: only words of ours and values already checked, never what a chat line said. */
    private static String what(String action, JsonObject a) {
        String of = switch (action) {
            case "warp", "chat" -> PhoneActions.text(a, "to");
            case "flip.start", "flip.stop" -> PhoneActions.text(a, "side");
            case "flip.set" -> PhoneActions.text(a, "k") + " " + PhoneActions.text(a, "v");
            default -> "";
        };
        String s = (action + " " + of).replaceAll("[\\p{Cntrl}§]", "").strip();
        return s.length() > 140 ? s.substring(0, 140) : s;
    }

    /** Test hook: a paired phone whose other end is {@code out}; what it sends goes into the returned consumer. */
    public static java.util.function.Consumer<String> attachForTest(byte[] root, java.util.function.Consumer<String> out) {
        String id = PhoneCrypto.linkRoom(root);
        run(() -> {
            long now = System.currentTimeMillis();
            PhoneStore.Phone p = PhoneStore.known().stream().filter(x -> x.id().equals(id)).findFirst()
                    .orElseGet(() -> PhoneStore.Phone.of("Test", root, now, now));
            PhoneStore.add(p);
            Link l = new Link(p);
            l.wire = new Wire() {
                @Override
                public void send(String frame) { out.accept(frame); }

                @Override
                public void close() { }
            };
            LINKS.put(id, l);
        });
        return text -> run(() -> {
            Link l = LINKS.get(id);
            if (l != null) l.heard(text);
        });
    }
}
