package com.killer560.hub.bridge;

import com.killer560.hub.util.ModNet;
import com.google.gson.JsonObject;
import com.killer560.hub.interop.DetectedMods;
import com.killer560.hub.partydata.PartyDataFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;

import java.net.URI;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Devonian's party socket. Groups by the sum of the party members' UUID hashes, so it connects only when every
 * member resolves to a real UUID (in a dungeon run); unknown means do not connect, never guess. Sign-in is Mojang
 * joinServer then Authenticate; with no acknowledgment, the connection counts as signed in after {@link #VERIFY_MS} open.
 */
final class DevonianAdapter extends SocketAdapter {

    static final long VERIFY_MS = 3_000L;
    /** Minimum gap between answers to the server's "3002" re-announce request. */
    private static final long REANNOUNCE_MIN_MS = 30_000L;
    static final String TARGET_PREFIX = "party:";

    // client thread -> worker
    private volatile String selfName;
    private volatile UUID selfUuid;

    // worker only
    private volatile String pendingR;
    private boolean partyAnnounced;
    private long lastReannounceMs;

    // client thread only: SelfFact id -> found count last queued
    private final Map<String, Integer> sentRoomSecrets = new HashMap<>();
    private int seenRunEpoch = -1;

    DevonianAdapter() {
        super("Devonian", DetectedMods.DEVONIAN);
    }

    @Override
    protected Desire decide(BridgeContext ctx) {
        BridgeConfig cfg = BridgeConfig.getInstance();
        Desire gate = commonGate(ctx, cfg.isEnabled() && cfg.isDevonian());
        if (gate != null) {
            return gate;
        }
        if (!ctx.identityKnown()) {
            return Desire.off(BridgeStatus.WAITING, "account and player name differ");
        }
        selfName = ctx.selfName();
        selfUuid = ctx.selfUuid();
        if (ctx.devonianPartyHash() == null) {
            return ctx.inDungeon()
                    ? Desire.off(BridgeStatus.WAITING, ctx.teammates().isEmpty() ? "solo run" : "party UUIDs not all known yet")
                    : Desire.runFinished("not in a dungeon party");
        }
        return Desire.connect(TARGET_PREFIX + ctx.devonianPartyHash());
    }

    @Override
    protected CompletableFuture<WebSocket> openSocket(String target, WebSocket.Listener listener) {
        String name = selfName;
        UUID uuid = selfUuid;
        if (name == null || uuid == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("no identity yet"));
        }
        if (!com.killer560.hub.util.MojangBudget.mayCallSessionServer()) {
            return CompletableFuture.failedFuture(new IllegalStateException("Mojang busy"));
        }
        markAuthenticating();
        String r = UUID.randomUUID().toString();
        String serverId = DevonianCodec.serverIdHash(r);
        return CompletableFuture.supplyAsync(() -> {
            Minecraft mc = Minecraft.getInstance();
            User user = mc.getUser();
            if (user == null || !uuid.equals(user.getProfileId()) || !name.equals(user.getName())) {
                throw new BridgeAuthException("signed-in account changed", false);
            }
            com.killer560.hub.util.ModNet.noteSessionJoin("bridge");
            try {
                mc.services().sessionService().joinServer(user.getProfileId(), user.getAccessToken(), serverId);
            } catch (Exception e) {
                com.killer560.hub.util.MojangBudget.noteIf429(e);
                // Never log the exception detail: authlib messages can include request context.
                throw new BridgeAuthException("Mojang session check failed (offline account or expired login)", false);
            }
            return r;
        }, AUTH_POOL).thenCompose(ok -> ModNet.webSocket(HTTP.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(15)), URI.create(DevonianCodec.URL), listener)
                .thenApply(ws -> {
                    pendingR = ok;
                    return ws;
                }));
    }

    @Override
    protected long onOpened(String target) {
        partyAnnounced = false;
        sendNow(DevonianCodec.authenticate(selfName, pendingR));
        pendingR = null;
        return VERIFY_MS;
    }

    @Override
    protected void onReady(String target) {
        announce(target, false);
    }

    @Override
    protected boolean onTargetChanged(String oldTarget, String newTarget) {
        announce(newTarget, true);
        return true;
    }

    private void announce(String target, boolean leaveFirst) {
        Integer hash = hashOf(target);
        if (hash == null) {
            return;
        }
        if (leaveFirst && partyAnnounced) {
            sendNow(DevonianCodec.PARTY_LEAVE);
        }
        sendNow(DevonianCodec.party(hash));
        partyAnnounced = true;
    }

    @Override
    protected void onMessage(String text) {
        DevonianCodec.Message msg = DevonianCodec.decode(text);
        if (msg == null) {
            return;
        }
        if (msg instanceof DevonianCodec.Reannounce) {
            long now = System.currentTimeMillis();
            if (partyAnnounced && now - lastReannounceMs >= REANNOUNCE_MIN_MS) {
                lastReannounceMs = now;
                sendNow(DevonianCodec.PARTY_LEAVE);
                String target = currentTarget();
                Integer hash = hashOf(target);
                if (hash != null) {
                    sendNow(DevonianCodec.party(hash));
                }
            }
            return;
        }
        String target = currentTarget();
        BridgeFeature.applyOnClientThread(() -> BridgeFeature.applyDevonian(msg, target));
    }

    @Override
    protected List<String> goodbye(Desire why) {
        return partyAnnounced ? List.of(DevonianCodec.PARTY_LEAVE, DevonianCodec.DISCONNECT)
                : List.of(DevonianCodec.DISCONNECT);
    }

    @Override
    protected void resetOutbound() {
        sentRoomSecrets.clear();
    }

    @Override
    protected void produceOutbound(BridgeContext ctx) {
        if (ctx.runEpoch() != seenRunEpoch) {
            seenRunEpoch = ctx.runEpoch();
            sentRoomSecrets.clear();
        }
        for (PartyDataFeature.SelfFact fact : ctx.selfFacts()) {
            if (!PartyDataFeature.KEY_ROOM_SECRETS.equals(fact.key())) {
                continue;
            }
            JsonObject p = fact.payload();
            String room = BridgeFeature.str(p, "room");
            Integer found = BridgeFeature.integer(p, "found");
            Integer total = BridgeFeature.integer(p, "total");
            BridgeTables.Room known = BridgeTables.room(room);
            // Devonian ignores a count whose total differs from its own table.
            if (known == null || known.devonianId() < 0 || found == null || total == null
                    || total != known.secrets() || found < 0 || found > total) {
                continue;
            }
            Integer already = sentRoomSecrets.get(fact.id());
            if (already != null && already.intValue() == found) {
                continue;
            }
            if (offer(DevonianCodec.roomSecrets(found, total, known.devonianId()))) {
                sentRoomSecrets.put(fact.id(), found);
            }
        }
    }

    private static Integer hashOf(String target) {
        if (target == null || !target.startsWith(TARGET_PREFIX)) {
            return null;
        }
        try {
            return Integer.parseInt(target.substring(TARGET_PREFIX.length()));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
