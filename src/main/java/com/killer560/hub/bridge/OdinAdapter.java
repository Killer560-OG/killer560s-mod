package com.killer560.hub.bridge;

import com.killer560.hub.util.ModNet;
import com.killer560.hub.interop.DetectedMods;
import com.killer560.hub.melody.MelodyTrackerFeature;

import java.net.URI;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

/**
 * Odin's Melody socket: connected from Goldor's P3 line to "The Core entrance is opening!" in an F7/M7 run with a
 * server code on the sidebar. Odin has no authentication, so only our own verified name is ever sent, and inbound
 * progress is accepted only for players in our party.
 */
final class OdinAdapter extends SocketAdapter {

    /** Client thread only: the last value of each field sent, so a steady board is not resent; -1 = nothing sent. */
    private int sentClayRow = -1;
    private int sentTarget = -1;
    private int sentCurrent = -1;

    OdinAdapter() {
        super("Odin", DetectedMods.ODIN);
    }

    @Override
    protected Desire decide(BridgeContext ctx) {
        BridgeConfig cfg = BridgeConfig.getInstance();
        Desire gate = commonGate(ctx, cfg.isEnabled() && cfg.isOdin());
        if (gate != null) {
            return gate;
        }
        if (!ctx.inDungeon()) {
            return Desire.runFinished("not in a dungeon");
        }
        if (!"F7".equals(ctx.floor()) && !"M7".equals(ctx.floor())) {
            return Desire.runFinished("Melody is F7/M7 only");
        }
        if (!ctx.p3Active()) {
            return Desire.runFinished("waiting for Goldor (P3)");
        }
        if (ctx.teammates().isEmpty()) {
            return Desire.runFinished("solo run");
        }
        if (ctx.serverCode() == null) {
            return Desire.off(BridgeStatus.WAITING, "no server code on the sidebar yet");
        }
        return Desire.connect(ctx.serverCode());
    }

    @Override
    protected CompletableFuture<WebSocket> openSocket(String target, WebSocket.Listener listener) {
        return openLobby(target, listener);
    }

    /** Both Odin sockets (Melody and map sync) are the same: {@code wss://ws.odtheking.com/<server code>}. */
    static CompletableFuture<WebSocket> openLobby(String target, WebSocket.Listener listener) {
        URI uri = OdinCodec.socketUri(target);
        if (uri == null) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("not a server code"));
        }
        return ModNet.webSocket(HTTP.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(15)), uri, listener);
    }

    @Override
    protected String closeReason() {
        return "Client shutdown";
    }

    @Override
    protected void onMessage(String text) {
        OdinCodec.Update update = OdinCodec.decode(text);
        if (update != null) {
            BridgeFeature.applyOnClientThread(() -> BridgeFeature.applyOdin(update));
        }
    }

    @Override
    protected void resetOutbound() {
        sentClayRow = -1;
        sentTarget = -1;
        sentCurrent = -1;
    }

    @Override
    protected void produceOutbound(BridgeContext ctx) {
        if (ctx.selfName() == null || !com.killer560.hub.modules.Modules.installed("melody")) {
            return;
        }
        MelodyTrackerFeature.SelfMelody self = MelodyTrackerFeature.selfSnapshot();
        if (self == null) {
            return;
        }
        if (self.clayRow() != sentClayRow && self.clayRow() >= BridgeTables.MELODY_MIN_CLAY_ROW
                && self.clayRow() <= BridgeTables.MELODY_MAX_CLAY_ROW) {
            if (offer(OdinCodec.update(ctx.selfName(), BridgeTables.MELODY_TYPE_CLAY, self.clayRow()))) {
                sentClayRow = self.clayRow();
            }
        }
        if (self.target() != sentTarget && self.target() >= BridgeTables.MELODY_MIN_COLUMN
                && self.target() <= BridgeTables.MELODY_MAX_COLUMN) {
            if (offer(OdinCodec.update(ctx.selfName(), BridgeTables.MELODY_TYPE_PURPLE, self.target()))) {
                sentTarget = self.target();
            }
        }
        if (self.current() != sentCurrent && self.current() >= BridgeTables.MELODY_MIN_COLUMN
                && self.current() <= BridgeTables.MELODY_MAX_COLUMN) {
            if (offer(OdinCodec.update(ctx.selfName(), BridgeTables.MELODY_TYPE_PANE, self.current()))) {
                sentCurrent = self.current();
            }
        }
    }
}
