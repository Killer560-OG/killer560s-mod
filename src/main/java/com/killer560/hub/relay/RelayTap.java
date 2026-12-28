package com.killer560.hub.relay;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModNet;
import org.slf4j.Logger;

import java.net.http.WebSocket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Song Tag's second socket, into the LOBBY room while {@link RelayClient} sits in a party room (the relay keeps one room
 * per socket). Carries only a hello, the {@code np.v1} packets and a keep-alive; no chat, and its join/leave never
 * reaches Mod Chat. Runs on {@link RelayClient}'s thread and shares its sign-in.
 */
public final class RelayTap {

    private static final Logger LOGGER = ModLog.get("killer560smod-relay");
    private static volatile List<String> online = List.of();

    private static volatile String wantUrl = "";
    private static volatile String wantRoom = "";
    private static volatile WebSocket socket;
    private static volatile String activeRoom = "";
    private static volatile long generation;
    private static String connectedRoom = "";
    private static int attempt;
    private static ScheduledFuture<?> retry;
    private static ScheduledFuture<?> keepAlive;
    private static CompletableFuture<Void> sendChain = CompletableFuture.completedFuture(null);

    /** The hello sent on the lobby welcome (null: none), then every lobby event ("welcome", "join", "leave") with the
     *  player's name. Set by legacy (Mod Tag, Song Tag). */
    public static volatile java.util.function.Supplier<JsonObject> hello = () -> null;
    public static volatile java.util.function.BiConsumer<String, String> lobbyEvent = (event, name) -> { };
    /** Mod Tag's answer to the lobby's mod-user table (null: none, or the link closed) and to a mod presence (null: gone). */
    public static volatile java.util.function.Consumer<JsonObject> modUsers = m -> { };
    public static volatile java.util.function.BiConsumer<String, String> modPresence = (name, shared) -> { };

    private RelayTap() {
    }

    /** A null or blank {@code room} means no tap. */
    public static void update(String baseUrl, String room) {
        String url = RelayEndpoint.normalise(baseUrl);
        String target = room == null || room.isBlank() || !RelayEndpoint.isUsable(url) ? "" : room;
        if (url.equals(wantUrl) && target.equals(wantRoom)) return;
        wantUrl = url;
        wantRoom = target;
        RelayClient.WORKER.execute(RelayTap::reconcile);
    }

    public static boolean isConnected() { return socket != null; }

    /** Sends the hello again (the sharing choice changed). Safe when not connected. */
    public static void resendHello() {
        JsonObject hi = socket == null ? null : hello.get();
        if (hi != null) {
            send(hi);
        }
    }

    public static String room() { return activeRoom; }

    public static List<String> online() { return online; }

    /** Whether {@code name} still has a socket in either room (one socket's leave is not a full leave). */
    public static boolean stillHere(String name) { return online.contains(name) || RelayClient.online().contains(name); }

    public static boolean sendData(String key, JsonElement value) {
        if (socket == null) return false;
        JsonObject packet = new JsonObject();
        packet.addProperty("type", "data");
        packet.addProperty("key", key);
        packet.add("value", value);
        return send(packet);
    }

    /** WORKER thread: drops the socket and connects again (account changed). */
    static void reconnect() {
        connectedRoom = "";
        reconcile();
    }

    private static void reconcile() {
        String room = wantRoom;
        if (room.equals(connectedRoom) && (socket != null || retry != null || attempt > 0)) return;
        shutdown();
        if (room.isEmpty()) return;
        attempt = 0;
        connect(wantUrl, room);
    }

    private static void shutdown() {
        generation++;
        if (retry != null) {
            retry.cancel(false);
            retry = null;
        }
        if (keepAlive != null) {
            keepAlive.cancel(false);
            keepAlive = null;
        }
        closeSocket();
        connectedRoom = "";
        attempt = 0;
    }

    private static void closeSocket() {
        WebSocket ws = socket;
        socket = null;
        activeRoom = "";
        online = List.of();
        modUsers.accept(null);
        if (ws != null) {
            try {
                ws.abort();
            } catch (Exception ignored) {
            }
        }
    }

    private static void connect(String url, String room) {
        final long gen = ++generation;
        connectedRoom = room;
        attempt++;
        Socket listener = new Socket(gen);
        RelayCalls.token(url)
                .thenCompose(issued -> ModNet.webSocket(RelayClient.HTTP.newWebSocketBuilder()
                        .connectTimeout(Duration.ofSeconds(15)),
                        RelayEndpoint.websocket(url, room, issued.value()), listener))
                .whenComplete((ws, error) -> RelayClient.WORKER.execute(() -> {
                    if (gen != generation) {
                        if (ws != null) ws.abort();
                        return;
                    }
                    if (error != null) {
                        if (RelayRetry.signInRefused(error)) RelayCalls.dropToken();
                        failed(gen, RelayClient.reason(error));
                        return;
                    }
                    socket = ws;
                    activeRoom = room;
                    attempt = 0;
                    keepAlive = RelayClient.WORKER.scheduleAtFixedRate(() -> {
                        if (gen == generation) send(RelayClient.ping());
                    }, RelayClient.KEEPALIVE_SECONDS, RelayClient.KEEPALIVE_SECONDS, TimeUnit.SECONDS);
                    LOGGER.info("[Relay] Song Tag lobby link connected (room {})", room);
                    listener.live.complete(null);
                }));
    }

    /** A failed connect or dropped socket; backs off like the main socket, with no chat line. */
    private static void failed(long gen, String why) {
        if (gen != generation || wantRoom.isEmpty()) return;
        String room = connectedRoom;
        closeSocket();
        if (keepAlive != null) {
            keepAlive.cancel(false);
            keepAlive = null;
        }
        long delay = RelayRetry.delayMs(attempt, RelayClient.BACKOFF_CAP_MS);
        LOGGER.warn("[Relay] Song Tag lobby link: {} - retrying in {}s", why, delay / 1000);
        retry = RelayClient.WORKER.schedule(() -> {
            retry = null;
            if (gen == generation && room.equals(wantRoom)) connect(wantUrl, room);
        }, delay, TimeUnit.MILLISECONDS);
    }

    private static boolean send(JsonObject packet) {
        String json = packet.toString();
        RelayClient.WORKER.execute(() -> {
            WebSocket ws = socket;
            if (ws == null) return;
            sendChain = sendChain.thenCompose(ignored -> ws.sendText(json, true)).<Void>handle((r, e) -> null);
        });
        return true;
    }

    /** Network thread. */
    static void handle(String text) {
        JsonObject packet;
        try {
            JsonElement parsed = JsonParser.parseString(text);
            if (parsed == null || !parsed.isJsonObject()) return;
            packet = parsed.getAsJsonObject();
        } catch (RuntimeException | StackOverflowError e) {
            return;
        }
        String name = RelayClient.str(packet, "name");
        switch (RelayClient.str(packet, "type")) {
            case "welcome" -> {
                online = RelayClient.names(packet);
                JsonElement mods = packet.get("mods");
                modUsers.accept(mods != null && mods.isJsonObject() ? mods.getAsJsonObject() : null);
                JsonObject hi = hello.get();
                if (hi != null) {
                    send(hi);
                }
                lobbyEvent.accept("welcome", name);
            }
            case "presence" -> {
                String event = RelayClient.str(packet, "event");
                if (packet.has("online")) {
                    online = RelayClient.names(packet);
                }
                if ("mod".equals(event)) {
                    JsonElement shared = packet.get("shareAs");
                    modPresence.accept(name, shared != null && shared.isJsonPrimitive() ? shared.getAsString() : null);
                } else if ("leave".equals(event)) {
                    modPresence.accept(name, null);
                }
                lobbyEvent.accept(event, name);
            }
            case "data" -> {
                RelayClient.uuidData.take(RelayClient.str(packet, "from"), RelayClient.str(packet, "uuid"),
                        RelayClient.str(packet, "key"), packet.get("value"));
            }
            default -> {
            }
        }
    }

    private static final class Socket implements WebSocket.Listener {
        private final long gen;
        private final FrameBuffer frames = new FrameBuffer();

        /** Completed once {@link #connect} set {@link #socket}; an earlier welcome must wait. */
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
            live.thenRun(() -> {
                if (gen == generation) handle(text);
                webSocket.request(1);
            });
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            RelayClient.WORKER.execute(() -> failed(gen, "relay closed the connection"));
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            RelayClient.WORKER.execute(() -> failed(gen, RelayClient.reason(error)));
        }
    }
}
