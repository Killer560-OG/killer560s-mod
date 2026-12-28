package com.killer560.hub.modchat;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.notify.ModOverlayMessage;
import com.killer560.hub.relay.RelayCalls;
import com.killer560.hub.relay.RelayEndpoint;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.OutgoingChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModNet;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Mod Chat's socket: the global channel ({@code /kc <text>}) and direct messages ({@code /kc msg}, {@code /kc r}). While
 * Mod Chat is on and the game is on a server, ONE hibernating relay socket ({@code /dm}, relay src/dm.ts). Connected lazily
 * from a tick, backed off 5 s .. 10 min, reconnected on an account switch, closed when Mod Chat goes off. Idle it sends only
 * WebSocket ping frames (answered by the relay runtime without waking anything).
 */
public final class ModChatDm {

    private static final Logger LOGGER = ModLog.get("killer560smod-modchat");
    private static final long MIN_BACKOFF_MS = 5_000, MAX_BACKOFF_MS = 600_000, PING_MS = 50_000;
    private static final int MAX_TEXT = ModChatFeature.MAX_TEXT;
    static final java.util.regex.Pattern NAME = java.util.regex.Pattern.compile("[A-Za-z0-9_]{1,16}");

    /** Set by ModChatFeature's room check: Mod Chat on and connected to a server. */
    static volatile boolean wanted;

    private static HttpClient http;
    private static volatile WebSocket socket;
    private static volatile boolean connecting;
    private static volatile int generation;
    private static long nextTryMs, backoffMs = MIN_BACKOFF_MS, lastPingMs;
    private static String account = "";
    private static int ticks;
    private static long slowSaidMs;
    /** Who {@code /kc r} answers: the last player who messaged you, else the last you messaged. */
    private static volatile String replyTo;

    private ModChatDm() {
    }

    static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.end("ModChatDm.tick", c -> {
            if (++ticks % 20 == 0) tick(c);
        }));
        ClientLifecycleEvents.CLIENT_STOPPING.register(c -> close());
    }

    private static void tick(Minecraft mc) {
        var user = mc.getUser();
        String who = user == null ? "" : String.valueOf(user.getProfileId());
        if (!wanted || !who.equals(account)) {
            if (socket != null || connecting) close();
            account = who;
            if (!wanted) return;
        }
        WebSocket ws = socket;
        long now = System.currentTimeMillis();
        if (ws == null) {
            if (!connecting && now >= nextTryMs) connect();
        } else if (now - lastPingMs >= PING_MS) {
            lastPingMs = now;
            ws.sendPing(ByteBuffer.allocate(0));
        }
    }

    private static void connect() {
        connecting = true;
        int gen = generation;
        String base = RelayEndpoint.normalise(RelayEndpoint.DEFAULT_BASE_URL).replaceFirst("^http", "ws");
        RelayCalls.bearer().thenCompose(token -> ModNet.webSocket(client().newWebSocketBuilder(),
                URI.create(base + "/dm?token=" + URLEncoder.encode(token, StandardCharsets.UTF_8)), new Listener(gen)))
                .whenComplete((ws, err) -> {
                    if (gen != generation) {
                        if (ws != null) ws.abort();
                        return;
                    }
                    connecting = false;
                    if (err != null) failed("connect: " + err);
                });
    }

    private static synchronized HttpClient client() {
        if (http == null) http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        return http;
    }

    private static void failed(String why) {
        socket = null;
        nextTryMs = System.currentTimeMillis() + backoffMs + ThreadLocalRandom.current().nextLong(backoffMs / 2 + 1);
        LOGGER.info("[ModChat] direct messages: {}; next try in {} s", why, (nextTryMs - System.currentTimeMillis()) / 1000);
        backoffMs = Math.min(MAX_BACKOFF_MS, backoffMs * 2);
    }

    private static void close() {
        generation++;
        connecting = false;
        WebSocket ws = socket;
        socket = null;
        if (ws != null) ws.sendClose(WebSocket.NORMAL_CLOSURE, "off").exceptionally(e -> null);
    }

    /** A line into the global channel. Client thread. @return false (with a red line) when nothing was sent. */
    static boolean chat(String text) {
        String body = ModChatFeature.clean(text == null ? "" : text.trim(), MAX_TEXT);
        String problem = !ModChatConfig.getInstance().isEnabled() ? "Mod Chat is off - turn it on in its settings tab."
                : socket == null ? "Not connected to the relay - nothing was sent." : null;
        if (problem != null) {
            ModChat.send("ModChat", ModChat.bad(problem));
            return false;
        }
        if (body.isBlank()) return false;
        JsonObject o = new JsonObject();
        o.addProperty("type", "chat");
        o.addProperty("text", body);
        if (body.equals(OutgoingChat.autoReplyLine)) {
            o.addProperty("auto", true);
            OutgoingChat.autoReplyLine = null;
        }
        socket.sendText(o.toString(), true).exceptionally(e -> null);
        return true;
    }

    /** {@code /kc msg <name> <text>}. Client thread. Prints a red line when nothing could be sent. */
    static void send(String to, String text) {
        String body = ModChatFeature.clean(text == null ? "" : text.trim(), MAX_TEXT + 1);
        String problem = to == null || !NAME.matcher(to).matches() ? "That is not a player name."
                : body.isBlank() ? "Nothing to send."
                : body.length() > MAX_TEXT ? "Too long - " + MAX_TEXT + " characters at most."
                : !ModChatConfig.getInstance().isEnabled() ? "Mod Chat is off - turn it on in its settings tab."
                : socket == null ? "Not connected to the relay yet - nothing was sent." : null;
        if (problem != null) {
            ModChat.send("ModChat", ModChat.bad(problem));
            return;
        }
        JsonObject o = new JsonObject();
        o.addProperty("type", "dm");
        o.addProperty("to", to);
        o.addProperty("text", body);
        socket.sendText(o.toString(), true).exceptionally(e -> null);
    }

    /** {@code /kc r <text>}. */
    static void reply(String text) {
        String to = replyTo;
        if (to == null) {
            ModChat.send("ModChat", ModChat.bad("Nobody to reply to yet - use /kc msg <name> <message>."));
            return;
        }
        send(to, text);
    }

    private static final class Listener implements WebSocket.Listener {
        private final int gen;
        private final StringBuilder text = new StringBuilder();

        Listener(int gen) { this.gen = gen; }

        @Override
        public void onOpen(WebSocket ws) {
            if (gen != generation) {
                ws.abort();
                return;
            }
            socket = ws; // stored before any message can arrive
            backoffMs = MIN_BACKOFF_MS;
            lastPingMs = System.currentTimeMillis();
            LOGGER.info("[ModChat] direct messages connected");
            ws.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            if (text.length() + data.length() <= 4096) text.append(data);
            if (last) {
                String s = text.toString();
                text.setLength(0);
                if (gen == generation) onMessage(s);
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
            if (gen == generation) failed("closed " + code + " " + reason);
            return null;
        }

        @Override
        public void onError(WebSocket ws, Throwable error) {
            if (gen == generation) failed("error " + error);
        }
    }

    /** Relay network thread. Hostile input: names checked, text cleaned and capped before anything is shown. */
    static void onMessage(String s) {
        JsonObject o;
        try {
            o = JsonParser.parseString(s).getAsJsonObject();
        } catch (RuntimeException | StackOverflowError e) {
            return;
        }
        String type = str(o, "type");
        String name = str(o, "dm".equals(type) || "chat".equals(type) ? "from" : "to");
        String body = ModChatFeature.clean(str(o, "text"), MAX_TEXT);
        String reason = str(o, "reason");
        boolean auto = o.has("auto");
        Minecraft.getInstance().execute(() -> {
            if (!ModChatConfig.getInstance().isEnabled()) return;
            boolean named = NAME.matcher(name).matches();
            switch (type) {
                case "chat" -> {
                    // The sender was stamped by the relay from a Mojang-verified login, never taken from the text.
                    if (!named || body.isBlank() || ModChatIgnore.has(name)) return;
                    if (ModChatFeature.hiddenLine.test(body)) {
                        if (ModChatFeature.isSelf(name)) ModChat.send("ModChat", ModChat.bad("That line has a word Mod Chat hides: other players do not see it."));
                        return;
                    }
                    if (ModChatConfig.getInstance().isLogToChat()) {
                        // Your own line comes back: in chat that echo is the record of what you said.
                        ModChat.send("ModChat", ModChat.value(name), ModChat.text(": " + body));
                    } else if (!ModChatFeature.isSelf(name)) {
                        ModOverlayMessage.show("[ModChat] " + name + ": " + body, 4000);
                    }
                    // Party Commands (its "kc" channel) and Auto Meow read the line, never an automatic one.
                    if (!auto) ModChatFeature.lineListeners.accept(name, body);
                }
                case "chat-fail" -> {
                    // At most one line per 10 s: lyrics set to Mod Chat would otherwise fill the screen with it.
                    long now = System.currentTimeMillis();
                    if (now - slowSaidMs < 10_000) return;
                    slowSaidMs = now;
                    ModChat.send("ModChat", ModChat.bad("muted".equals(reason)
                            ? "Staff muted you in Mod Chat. That line was not sent; private messages still work."
                            : "Slow down - Mod Chat is rate limited. That line was not sent."));
                }
                case "dm" -> {
                    if (!named || body.isBlank() || ModChatIgnore.has(name)) return;
                    replyTo = name;
                    ModChat.send("ModChat", ModChat.dim("From "), ModChat.value(name), ModChat.text(": " + body));
                    ModOverlayMessage.show("[ModChat] From " + name + ": " + body, 4000);
                }
                case "dm-sent" -> {
                    if (!named) return;
                    if (replyTo == null) replyTo = name;
                    ModChat.send("ModChat", ModChat.dim("To "), ModChat.value(name), ModChat.text(": " + body));
                }
                case "dm-fail" -> ModChat.send("ModChat", ModChat.bad(switch (reason) {
                    case "offline" -> (named ? name : "That player") + " is not online with Mod Chat on - nothing was sent.";
                    case "slow" -> "Slow down - at most 5 messages in 10 seconds and 20 a minute. Nothing was sent.";
                    case "self" -> "You cannot message yourself.";
                    case "empty" -> "Nothing to send.";
                    default -> "That is not a player name.";
                }));
                default -> {
                }
            }
        });
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    /** Test hooks. */
    public static boolean connectedForTest() { return socket != null; }
}
