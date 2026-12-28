package com.killer560.hub.phonelink;

import com.killer560.hub.relay.RelayCalls;
import com.killer560.hub.relay.RelayEndpoint;
import com.killer560.hub.util.ModNet;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** One connection to the relay's phone pipe. Everything it hears is handed to the link's thread; it never reconnects by itself. */
final class PhoneSocket implements WebSocket.Listener, PhoneApp.Wire {

    interface Owner {
        void opened();

        void heard(String text);

        /** Once, also when it never opened (code -1). */
        void closed(int code, String why);
    }

    /** The relay cuts a phone's frame at 2 KB: anything longer did not come through it. */
    private static final int MAX_FRAME = 4096;
    private static HttpClient http;

    private final Owner owner;
    private final StringBuilder text = new StringBuilder();
    private volatile WebSocket ws;
    private volatile boolean over;
    private CompletableFuture<?> sent = CompletableFuture.completedFuture(null);
    private long pingAt;

    PhoneSocket(String kind, String room, Owner owner) {
        this.owner = owner;
        String url = ModNet.url("relay", RelayEndpoint.normalise(RelayEndpoint.DEFAULT_BASE_URL).replaceFirst("^http", "ws")
                + "/phone/ws?role=pc&kind=" + kind + "&room=" + room + (kind.equals("link") ? "&game=" + PhoneApp.GAME : ""));
        RelayCalls.bearer().thenCompose(token -> ModNet.webSocket(client().newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + token), URI.create(url), this)).whenComplete((w, err) -> {
            if (err != null) end(-1, "no connection to the relay");
        });
    }

    private static synchronized HttpClient client() {
        if (http == null) http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        return http;
    }

    private void end(int code, String why) {
        synchronized (this) {
            if (over) return;
            over = true;
        }
        PhoneApp.run(() -> owner.closed(code, why));
    }

    @Override
    public synchronized void send(String frame) {
        WebSocket w = ws;
        if (w == null || over) return;
        sent = sent.exceptionally(e -> null).thenCompose(x -> w.sendText(frame, true));
    }

    /** Every 50 s: answered by the relay's runtime without waking anything. */
    @Override
    public void keepAlive(long now) {
        WebSocket w = ws;
        if (w != null && now - pingAt >= 50_000) {
            pingAt = now;
            w.sendPing(ByteBuffer.allocate(0)).exceptionally(e -> null);
        }
    }

    /** What was sent before goes out first. The owner is not told. */
    @Override
    public synchronized void close() {
        over = true;
        WebSocket w = ws;
        if (w != null) {
            sent.exceptionally(e -> null).thenCompose(x -> w.sendClose(WebSocket.NORMAL_CLOSURE, "")).exceptionally(e -> null);
        }
    }

    @Override
    public void onOpen(WebSocket w) {
        synchronized (this) {
            if (over) {
                w.abort();
                return;
            }
            ws = w; // before any message can arrive
            pingAt = System.currentTimeMillis();
        }
        PhoneApp.run(owner::opened);
        w.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
        if (text.length() + data.length() > MAX_FRAME) {
            w.abort();
            end(-1, "a frame was too long");
            return null;
        }
        text.append(data);
        if (last) {
            String s = text.toString();
            text.setLength(0);
            if (!over) PhoneApp.run(() -> {
                if (!over) owner.heard(s);
            });
        }
        w.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket w, int code, String reason) {
        end(code, reason);
        return null;
    }

    @Override
    public void onError(WebSocket w, Throwable error) { end(-1, "the connection was lost"); }
}
