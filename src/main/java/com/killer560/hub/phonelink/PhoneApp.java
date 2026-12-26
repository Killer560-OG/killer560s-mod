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
 * Phone App: a paired phone sees what the game is doing and can ask for the actions in {@link PhoneActions}. One relay socket per paired
 * phone while the card is on; the relay passes on frames it cannot read (docs in the relay's PROTOCOL.md "Phone App").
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

    private record Confirm(long id, String action, JsonObject args, long until) {
    }

    private static final Logger LOGGER = ModLog.get("killer560smod-phonelink");
    static final long PAIR_MS = 5 * 60_000, CONFIRM_MS = 30_000, LATE_MS = 30_000, WATCH_MS = 150_000, STATE_MS = 5_000;
    static final int ACTIONS_PER_MIN = 30, CONFIRMED_PER_MIN = 6, CHAT_MS = 3_000;
    /** The relay cuts the line at 40 frames a minute; the state stops first, so answers still fit. */
    private static final int FRAMES_PER_MIN = 38, STATE_FRAMES_PER_MIN = 24;
    /** Plain bytes of one state message: with the encryption and base64 still under the relay's 16 KB. */
    private static final int MAX_STATE = 10_000;
    private static final long MIN_BACKOFF_MS = 5_000, MAX_BACKOFF_MS = 60_000;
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
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("PhoneApp.send", PhoneActions::tick));
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("PhoneApp", PhoneApp::tick));
        ClientLifecycleEvents.CLIENT_STOPPING.register(c -> run(PhoneApp::closeAll));
    }

    private static void tick(Minecraft mc) {
        if (!PhoneConfig.getInstance().isEnabled()) {
            if (wasOn) {
                wasOn = false;
                PhoneActions.dropWaiting();
                run(PhoneApp::closeAll);
            }
            return;
        }
        wasOn = true;
        boolean second = ++ticks % 20 == 0;
        if (second) run(PhoneApp::maintain);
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
            PhoneState.slow(s, me);
            for (Link l : LINKS.values()) {
                if (l.watching(System.currentTimeMillis())) l.state(s);
            }
        });
    }

    /** Once a second while the card is on. */
    private static void maintain() {
        long now = System.currentTimeMillis();
        boolean first = !PhoneStore.loaded();
        List<PhoneStore.Phone> phones = PhoneStore.phones();
        if (first) changed();
        for (PhoneStore.Phone p : phones) {
            Link l = LINKS.computeIfAbsent(p.id(), id -> new Link(p));
            if (l.wire == null && now >= l.nextTry) l.dial();
        }
        boolean any = false;
        for (Link l : LINKS.values()) {
            if (l.wire != null) l.wire.keepAlive(now);
            l.expire(now);
            any |= l.watching(now);
        }
        watched = any;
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
    public static void watch(Runnable r) { watcher = r; }

    private static void show(Pair p) {
        pair = p;
        changed();
    }

    private static void changed() {
        Runnable r = watcher;
        if (r != null) Minecraft.getInstance().execute(r);
    }

    public static void startPairing() {
        if (!PhoneConfig.getInstance().isEnabled()) return;
        run(() -> {
            endPairing(PairState.OFF, "");
            if (PhoneStore.phones().size() >= PhoneStore.MAX_PHONES) {
                show(new Pair(PairState.FAILED, "", "At most " + PhoneStore.MAX_PHONES + " phones. Unpair one first.", 0));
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
            PhoneStore.put(new PhoneStore.Phone(PhoneCrypto.linkRoom(p.root()), "Phone", p.root(), now, now));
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
            Link l = LINKS.remove(id);
            if (l != null) {
                JsonObject o = new JsonObject();
                o.addProperty("r", "unpaired");
                l.send(o);
                l.close();
            }
            PhoneStore.remove(id);
            LOGGER.info("[PhoneApp] a phone was removed");
            changed();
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

    private static final class Link implements PhoneSocket.Owner {
        private PhoneStore.Phone phone;
        private final PhoneChannel channel;
        private Wire wire;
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

        private void close() {
            if (wire != null) wire.close();
            wire = null;
            reset();
        }

        private void reset() {
            channel.reset();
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
            wire = null;
            reset();
            LOGGER.info("[PhoneApp] line closed ({}); next try in {} s", code, (nextTry - now) / 1000);
        }

        private boolean watching(long now) { return channel.ready() && now - heardAt < WATCH_MS; }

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

        private void send(JsonObject body) {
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
                if (e.getValue().equals(told.get(e.getKey()))) continue;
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
            if (!room(frames, STATE_FRAMES_PER_MIN, System.currentTimeMillis())) return false;
            part.entrySet().forEach(e -> told.put(e.getKey(), e.getValue()));
            JsonObject o = new JsonObject();
            o.addProperty("r", "state");
            o.add("s", part);
            send(o);
            return true;
        }

        private void result(long id, String what, PhoneActions.Result r, JsonArray items) {
            JsonObject o = new JsonObject();
            o.addProperty("r", "result");
            o.addProperty("id", id);
            o.addProperty("ok", r.ok());
            o.addProperty("code", r.code());
            o.addProperty("text", r.text());
            if (items != null) o.add("items", items);
            send(o);
            if (what == null) return;
            PhoneStore.note(what, r.ok(), r.text());
            ModChat.log("Phone App", ModChat.text(phone.name() + ": " + what + (r.ok() ? ": " : " not done: ") + r.text()));
            stateNow = true;
        }

        private void said(JsonObject b) {
            long now = System.currentTimeMillis();
            heardAt = now;
            String a = PhoneActions.text(b, "a");
            if (a.equals("sync")) {
                told.clear();
                watched = stateNow = true;
                if (now - phone.seenAt() > 60_000) {
                    phone = phone.seen(now);
                    PhoneStore.put(phone);
                }
                return;
            }
            if (a.equals("hb")) return;
            long id;
            boolean late;
            try {
                id = b.has("id") ? b.get("id").getAsLong() : 0;
                late = !a.equals("stop") && Math.abs(now - b.get("at").getAsLong()) > LATE_MS;
            } catch (RuntimeException e) {
                return;
            }
            // Before every limit, and before whatever else waits.
            if (a.equals("stop")) {
                dropConfirms();
                Minecraft.getInstance().execute(() -> {
                    List<String> stopped = PhoneActions.stopEverything();
                    PhoneActions.Result r = PhoneActions.Result.ok(stopped.isEmpty() ? "Nothing was running." : "Stopped " + String.join(", ", stopped) + ".");
                    run(() -> result(id, "Stop Everything", r, null));
                });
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
                    act(c.id(), c.action(), c.args(), true);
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
                case "name" -> {
                    String name = PhoneActions.text(b, "name").replaceAll("[\\p{Cntrl}§]", "").strip();
                    if (name.isEmpty() || name.length() > 24) {
                        result(id, null, PhoneActions.Result.no("args", "A name has 1 to 24 characters."), null);
                        return;
                    }
                    phone = phone.named(name);
                    PhoneStore.put(phone);
                    changed();
                    result(id, "Name", PhoneActions.Result.ok("This phone is now " + name + "."), null);
                }
                case "unpair" -> {
                    result(id, "Unpair", PhoneActions.Result.ok("Unpaired."), null);
                    unpair(phone.id());
                }
                default -> act(id, a, b, false);
            }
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
            PhoneStore.Phone p = new PhoneStore.Phone(id, "Test", root, now, now);
            PhoneStore.put(p);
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
