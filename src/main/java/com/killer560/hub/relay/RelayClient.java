package com.killer560.hub.relay;

import com.killer560.hub.util.ModNet;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The mod's WebSocket connection to the relay, a private channel between mod users. Nothing here runs on the render
 * or client thread: one daemon scheduler thread owns the state machine, and {@link #update} (the only call from the
 * game loop) does nothing unless something changed. When the relay is unreachable it reconnects with backoff and
 * reports one failure per outage. Beyond the {@link RelayAuth} handshake only a keep-alive ping, the hashed room name, a
 * party room's member names ({@link RelayRoom#shownNames}), the hello and explicit {@link #sendData} calls leave the client.
 */
public final class RelayClient {

    public enum State {
        OFF,
        NO_URL,
        /** No room computable yet (Party mode alone, Lobby id unknown), or a party's that the relay keeps this account
         *  out of; never connects to a wider room instead. */
        NO_ROOM,
        CONNECTING,
        CONNECTED,
        /** Waiting out the backoff. */
        RETRYING
    }

    private static final Logger LOGGER = ModLog.get("killer560smod-relay");

    /** The relay's own limit. */
    static final long KEEPALIVE_SECONDS = 30L;
    private static final long BACKOFF_BASE_MS = 2_000L;
    private static final long BACKOFF_CAP_MS = 120_000L;
    private static final long TOKEN_REUSE_MARGIN_MS = 5 * 60_000L;
    /** The relay closes a player who is not on the party's list with this. */
    private static final int NOT_IN_PARTY = 4003;

    static final ScheduledExecutorService WORKER =
            Executors.newSingleThreadScheduledExecutor(daemon("killer560smod-relay"));
    private static final ExecutorService IO = Executors.newCachedThreadPool(daemon("killer560smod-relay-io"));
    static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .executor(IO)
            .build();

    private static final RelayListener NO_LISTENER = new RelayListener() {
    };

    /** Listeners that get every callback alongside the primary one (Mod Chat owns the {@link #setListener} slot). */
    private static final java.util.concurrent.CopyOnWriteArrayList<RelayListener> extraListeners =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    // Written by the client tick, read by WORKER.
    private static volatile boolean wantOn;
    private static volatile String wantUrl = "";
    /** Empty means no room computed yet ({@link State#NO_ROOM}). */
    private static volatile String wantRoom = "";

    // Written by WORKER (and the socket callbacks), read from anywhere including the GUI.
    private static volatile State state = State.OFF;
    private static volatile String lastError = "";
    private static volatile List<String> online = List.of();
    private static volatile String activeRoom = "";
    private static volatile WebSocket socket;
    private static volatile RelayListener listener = NO_LISTENER;

    // WORKER thread only.
    private static String connectedUrl = "";
    private static String connectedRoom = "";
    private static RelayAuth.Token token;
    private static String tokenUrl = "";
    private static String tokenAccount = "";
    private static int attempt;
    /** Bumped on every (re)connect so callbacks from an abandoned socket are ignored. */
    private static volatile long generation;
    private static boolean reportedFailure;
    private static ScheduledFuture<?> retry;
    private static ScheduledFuture<?> keepAlive;
    private static CompletableFuture<Void> sendChain = CompletableFuture.completedFuture(null);

    /** Mod Tag's answer to the welcome's mod-user table (null when absent) and to a player's mod presence (shared variant,
     *  null when he left); data that needs the relay-stamped uuid (Song Tag) is taken by {@link #uuidData}. Set by legacy. */
    public static volatile java.util.function.Consumer<JsonObject> modUsers = m -> { };
    public static volatile java.util.function.BiConsumer<String, String> modPresence = (name, shared) -> { };
    public static volatile UuidData uuidData = (from, uuid, key, value) -> false;

    public interface UuidData {
        /** @return true when the packet was taken, so no listener sees it */
        boolean take(String from, String uuid, String key, JsonElement value);
    }

    private RelayClient() {
    }


    public static void setListener(RelayListener value) { listener = value == null ? NO_LISTENER : value; }

    /** Drops the cached token and reconnects both relay sockets as the account swapped to. */
    public static void forgetToken() {
        WORKER.execute(() -> {
            token = null;
            tokenUrl = "";
            tokenAccount = "";
            connectedUrl = "";
            connectedRoom = "";
            reconcile();
            RelayTap.reconnect();
        });
    }

    private static String currentAccount() {
        net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
        net.minecraft.client.User user = client == null ? null : client.getUser();
        return user == null || user.getProfileId() == null ? "" : user.getProfileId().toString();
    }

    public static void addListener(RelayListener value) {
        if (value != null) {
            extraListeners.add(value);
        }
    }

    /** Safe from a client tick: returns at once unless the wanted state changed. */
    public static void update(boolean on, String baseUrl, String room) {
        String url = RelayEndpoint.normalise(baseUrl);
        // A null or blank room means none could be computed: reconcile() goes NO_ROOM.
        String target = room == null || room.isBlank() ? "" : room;
        if (on == wantOn && url.equals(wantUrl) && target.equals(wantRoom)) return;
        wantOn = on;
        wantUrl = url;
        wantRoom = target;
        WORKER.execute(RelayClient::reconcile);
    }

    /** Tells the relay this build's variant and whether and as what it shows itself. False if not connected. */
    public static boolean sendHello(String variant, boolean share, String shareAs) {
        if (state != State.CONNECTED || socket == null) return false;
        JsonObject packet = new JsonObject();
        packet.addProperty("type", "hello");
        packet.addProperty("variant", variant);
        packet.addProperty("share", share);
        packet.addProperty("shareAs", shareAs);
        return send(packet);
    }

    /** Opaque keyed data sharing. */
    public static boolean sendData(String key, JsonElement value) {
        if (key == null || state != State.CONNECTED || socket == null) return false;
        JsonObject packet = new JsonObject();
        packet.addProperty("type", "data");
        packet.addProperty("key", key);
        packet.add("value", value);
        return send(packet);
    }

    public static State state() { return state; }

    public static boolean isConnected() { return state == State.CONNECTED; }

    public static List<String> online() { return online; }

    public static String room() { return activeRoom; }

    public static String statusText() {
        return switch (state) {
            case OFF -> "off";
            case NO_URL -> "no relay URL set";
            case NO_ROOM -> "no room yet";
            case CONNECTING -> "connecting";
            case CONNECTED -> "connected";
            case RETRYING -> lastError.isEmpty() ? "reconnecting" : "reconnecting - " + lastError;
        };
    }

    private static void reconcile() {
        boolean on = wantOn;
        String url = wantUrl;
        String room = wantRoom;
        if (!on) {
            shutdown(State.OFF, "");
            return;
        }
        if (!RelayEndpoint.isUsable(url)) {
            shutdown(State.NO_URL, "no relay URL set");
            return;
        }
        if (room.isEmpty()) {
            // Stay idle rather than guess a wider room.
            shutdown(State.NO_ROOM, "no room selected");
            return;
        }
        boolean sameTarget = url.equals(connectedUrl) && room.equals(connectedRoom);
        if (sameTarget && (state == State.CONNECTED || state == State.CONNECTING || state == State.RETRYING)) {
            return;
        }
        closeSocket();
        cancelRetry();
        cancelKeepAlive();
        attempt = 0;
        activeRoom = "";
        connect(url, room);
    }

    private static void shutdown(State newState, String reason) {
        generation++;
        cancelRetry();
        cancelKeepAlive();
        closeSocket();
        connectedUrl = "";
        connectedRoom = "";
        token = null;
        tokenUrl = "";
        attempt = 0;
        reportedFailure = false;
        activeRoom = "";
        lastError = reason;
        state = newState;
    }

    private static void connect(String url, String room) {
        generation++;
        final long gen = generation;
        connectedUrl = url;
        connectedRoom = room;
        lastError = "";
        state = State.CONNECTING;
        Socket listener = new Socket(gen);
        WebSocket.Builder builder = HTTP.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(15));
        String names = RelayRoom.shownNames(room);
        if (names != null) builder.header("x-room-names", names);
        tokenFor(url)
                .thenCompose(issued -> ModNet.webSocket(builder,
                        RelayEndpoint.websocket(url, room, issued.value()), listener))
                .whenComplete((ws, error) -> WORKER.execute(() -> {
                    if (gen != generation) {
                        if (ws != null) {
                            ws.abort();
                        }
                        return;
                    }
                    if (error != null) {
                        if (refused(room, error)) stayOut();
                        else failed(reason(error));
                        return;
                    }
                    socket = ws;
                    activeRoom = room;
                    state = State.CONNECTED;
                    attempt = 0;
                    reportedFailure = false;
                    lastError = "";
                    startKeepAlive(gen);
                    LOGGER.info("[Relay] Connected to {} (room {})", url, room);
                    listener.live.complete(null);
                }));
    }

    static CompletableFuture<RelayAuth.Token> tokenFor(String url) {
        String forTest = RelayCalls.tokenForTest();
        if (forTest != null) return CompletableFuture.completedFuture(new RelayAuth.Token(forTest, Long.MAX_VALUE));
        RelayAuth.Token cached = token;
        String account = currentAccount();
        if (cached != null && url.equals(tokenUrl) && account.equals(tokenAccount)
                && cached.expiresAtMs() - System.currentTimeMillis() > TOKEN_REUSE_MARGIN_MS) {
            return CompletableFuture.completedFuture(cached);
        }
        return RelayAuth.authenticate(HTTP, url).thenApply(issued -> {
            WORKER.execute(() -> {
                token = issued;
                tokenUrl = url;
                tokenAccount = account;
            });
            return issued;
        });
    }

    /** Whether the relay said no to this account in this party's room (426: it wants the names, and was not shown them). */
    private static boolean refused(String room, Throwable error) {
        if (!room.startsWith("party:") || !(cause(error) instanceof WebSocketHandshakeException e)) return false;
        int status = e.getResponse().statusCode();
        return status == 403 || status == 426;
    }

    /** The same party would get the same answer: nothing tries again until {@link #update} brings another room. */
    private static void stayOut() {
        LOGGER.info("[Relay] Not let into this party's room; staying out until the party changes");
        shutdown(State.NO_ROOM, "not let into this party's room");
    }

    private static void failed(String why) {
        closeSocket();
        cancelKeepAlive();
        // A stale token looks like an unreachable relay, so always re-authenticate.
        token = null;
        tokenUrl = "";
        lastError = why;
        state = State.RETRYING;
        attempt++;
        long delay = backoffMs(attempt);
        LOGGER.warn("[Relay] {} - retrying in {}s", why, delay / 1000);
        if (!reportedFailure) {
            // Told once per outage, not per retry.
            reportedFailure = true;
            listener.onDisconnected(why);
            for (RelayListener extra : extraListeners) {
                extra.onDisconnected(why);
            }
        }
        cancelRetry();
        retry = WORKER.schedule(RelayClient::retryNow, delay, TimeUnit.MILLISECONDS);
    }

    private static void retryNow() {
        if (!wantOn || !RelayEndpoint.isUsable(wantUrl)) {
            reconcile();
            return;
        }
        connect(wantUrl, wantRoom);
    }

    /** 2s, 4s, 8s ... capped at 2 minutes, with +/-20% jitter. */
    static long backoffMs(int failures) {
        long base = Math.min(BACKOFF_CAP_MS, BACKOFF_BASE_MS << Math.min(Math.max(failures - 1, 0), 6));
        long jitter = base / 5;
        return base + ThreadLocalRandom.current().nextLong(-jitter, jitter + 1);
    }

    private static void startKeepAlive(long gen) {
        cancelKeepAlive();
        keepAlive = WORKER.scheduleAtFixedRate(() -> {
            if (gen != generation) return;
            send(ping());
        }, KEEPALIVE_SECONDS, KEEPALIVE_SECONDS, TimeUnit.SECONDS);
    }

    /** Must stay exactly {"type":"ping"}: the relay answers that text without waking the room. */
    static JsonObject ping() {
        JsonObject packet = new JsonObject();
        packet.addProperty("type", "ping");
        return packet;
    }

    private static boolean send(JsonObject packet) {
        String json = packet.toString();
        WORKER.execute(() -> {
            WebSocket ws = socket;
            if (ws == null) return;
            // A second sendText before the previous completes is forbidden, so sends are chained.
            sendChain = sendChain
                    .thenCompose(ignored -> ws.sendText(json, true))
                    .<Void>handle((result, error) -> {
                        if (error != null) {
                            LOGGER.warn("[Relay] Send failed: {}", reason(error));
                        }
                        return null;
                    });
        });
        return true;
    }

    private static void closeSocket() {
        WebSocket ws = socket;
        socket = null;
        online = List.of();
        if (ws != null) {
            try {
                ws.abort();
            } catch (Exception ignored) {
            }
        }
    }

    private static void cancelRetry() {
        if (retry != null) {
            retry.cancel(false);
            retry = null;
        }
    }

    private static void cancelKeepAlive() {
        if (keepAlive != null) {
            keepAlive.cancel(false);
            keepAlive = null;
        }
    }


    private static final class Socket implements WebSocket.Listener {

        private final long gen;
        private final FrameBuffer frames = new FrameBuffer();

        /** Completed once {@link #connect} made this the live socket; the welcome can arrive earlier and must wait. */
        final CompletableFuture<Void> live = new CompletableFuture<>();

        private Socket(long gen) { this.gen = gen; }

        @Override
        public void onOpen(WebSocket webSocket) { webSocket.request(1); }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            String text = frames.add(data, last);
            if (text == null) {
                webSocket.request(1);
                return null;
            }
            // The next message is requested only after this one ran, which keeps order.
            live.thenRun(() -> {
                if (gen == generation) {
                    try {
                        handle(text);
                    } catch (RuntimeException e) {
                        LOGGER.warn("[Relay] Bad packet: {}", e.toString());
                    }
                }
                webSocket.request(1);
            });
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String closeReason) {
            dropped(gen, closeReason == null || closeReason.isBlank()
                    ? "relay closed the connection"
                    : closeReason, statusCode == NOT_IN_PARTY);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) { dropped(gen, reason(error), false); }
    }

    private static void dropped(long gen, String why, boolean refused) {
        WORKER.execute(() -> {
            if (gen != generation) return;
            if (!wantOn) shutdown(State.OFF, "");
            else if (refused) stayOut();
            else failed(why);
        });
    }

    private static void handle(String text) {
        // Network thread: an unreadable packet is dropped, never thrown.
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(text);
        } catch (RuntimeException | StackOverflowError e) {
            LOGGER.warn("[Relay] Unreadable packet ({} chars): {}", text.length(), e.toString());
            return;
        }
        if (parsed == null || !parsed.isJsonObject()) return;
        JsonObject packet = parsed.getAsJsonObject();
        RelayListener target = listener;
        switch (str(packet, "type")) {
            case "welcome" -> {
                List<String> names = names(packet);
                online = names;
                JsonElement mods = packet.get("mods");
                modUsers.accept(mods != null && mods.isJsonObject() ? mods.getAsJsonObject() : null);
                target.onConnected(activeRoom, names);
                for (RelayListener extra : extraListeners) {
                    extra.onConnected(activeRoom, names);
                }
            }
            case "presence" -> {
                List<String> names = names(packet);
                online = names;
                String event = str(packet, "event");
                if ("mod".equals(event)) {
                    JsonElement shared = packet.get("shareAs");
                    modPresence.accept(str(packet, "name"),
                            shared != null && shared.isJsonPrimitive() ? shared.getAsString() : null);
                } else if ("leave".equals(event)) {
                    modPresence.accept(str(packet, "name"), null);
                }
                target.onPresence(str(packet, "event"), str(packet, "name"), names);
                for (RelayListener extra : extraListeners) {
                    extra.onPresence(str(packet, "event"), str(packet, "name"), names);
                }
            }
            case "data" -> {
                // Needs the relay-stamped uuid, which RelayListener.onData does not carry.
                if (uuidData.take(str(packet, "from"), str(packet, "uuid"), str(packet, "key"), packet.get("value"))) {
                    return;
                }
                target.onData(str(packet, "from"), str(packet, "key"), packet.get("value"));
                for (RelayListener extra : extraListeners) {
                    extra.onData(str(packet, "from"), str(packet, "key"), packet.get("value"));
                }
            }
            case "pong" -> {
            }
            case "error" -> LOGGER.warn("[Relay] Relay rejected a packet: {}", str(packet, "error"));
            default -> LOGGER.debug("[Relay] Ignoring unknown packet type {}", str(packet, "type"));
        }
    }

    static List<String> names(JsonObject packet) {
        JsonElement element = packet.get("online");
        if (element == null || !element.isJsonArray()) return List.of();
        JsonArray array = element.getAsJsonArray();
        List<String> out = new ArrayList<>(array.size());
        for (JsonElement entry : array) {
            if (entry != null && entry.isJsonPrimitive()) {
                out.add(entry.getAsString());
            }
        }
        return List.copyOf(out);
    }

    static String str(JsonObject packet, String key) {
        JsonElement element = packet.get(key);
        if (element == null || !element.isJsonPrimitive()) return "";
        try {
            return element.getAsString();
        } catch (Exception e) {
            return "";
        }
    }

    private static Throwable cause(Throwable error) {
        Throwable cause = error;
        while ((cause instanceof CompletionException || cause instanceof java.util.concurrent.ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    /** One short phrase a player can act on. */
    static String reason(Throwable error) {
        Throwable cause = cause(error);
        if (cause instanceof RelayAuth.RelayAuthException) return cause.getMessage();
        if (cause instanceof UnknownHostException) return "relay address not found";
        if (cause instanceof ConnectException) return "couldn't reach the relay";
        if (cause instanceof HttpTimeoutException || cause instanceof TimeoutException) return "relay timed out";
        String message = cause == null ? null : cause.getMessage();
        return message == null || message.isBlank() ? "relay unavailable" : message;
    }

    private static java.util.concurrent.ThreadFactory daemon(String name) {
        return runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            // Not lower: with every core busy Windows leaves a low thread's work waiting for up to 4 s, and party messages with it.
            thread.setPriority(Thread.NORM_PRIORITY);
            return thread;
        };
    }
}
