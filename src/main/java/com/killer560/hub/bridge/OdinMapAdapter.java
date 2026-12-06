package com.killer560.hub.bridge;

import com.killer560.hub.interop.DetectedMods;
import com.killer560.hub.interop.InteropConfig;
import com.killer560.hub.interop.InteropSource;
import com.killer560.hub.interop.PartyInteropState;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.partydata.PartyDataConfig;

import java.net.http.WebSocket;
import java.util.concurrent.CompletableFuture;

/**
 * Odin's second socket, {@code DungeonMap.syncSocket}: the same {@code wss://ws.odtheking.com/<server code>} as the
 * Melody one, open from floor entry to the end of the run on every floor (Odin opens it on its FloorEnterEvent and
 * closes it on a world change). No sign-in, no header, and the server relays frames to everyone in the lobby, so every
 * frame is checked in {@link BridgeFeature#applyOdinMap}: the sender must be in our party, the room one we know.
 * <p>
 * <b>Outbound:</b> only what Odin itself sends, only for the room this client is standing in (its own map scan), the
 * found count only when this client's own action bar read it (a {@link InteropSource#SELF} fact, never a relayed one),
 * and only with Party Interop's relay data and Party Dungeon Data sharing on. One frame per change of room or count.
 */
final class OdinMapAdapter extends SocketAdapter {

    /** Client thread: the last frame's identity ({@code room|tiles|found}), so a steady room is not resent. */
    private String sentKey;

    OdinMapAdapter() {
        super("Odin Map", DetectedMods.ODIN);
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
        if (ctx.teammates().isEmpty()) {
            return Desire.runFinished("solo run");
        }
        return ctx.serverCode() == null ? Desire.off(BridgeStatus.WAITING, "no server code on the sidebar yet")
                : Desire.connect(ctx.serverCode());
    }

    @Override
    protected CompletableFuture<WebSocket> openSocket(String target, WebSocket.Listener listener) {
        return OdinAdapter.openLobby(target, listener);
    }

    @Override
    protected String closeReason() {
        return "Client shutdown";
    }

    @Override
    protected void onMessage(String text) {
        OdinMapCodec.Frame frame = OdinMapCodec.decode(text);
        if (frame != null) {
            BridgeFeature.applyOnClientThread(() -> BridgeFeature.applyOdinMap(frame));
        }
    }

    @Override
    protected void resetOutbound() {
        sentKey = null;
    }

    @Override
    protected void produceOutbound(BridgeContext ctx) {
        DungeonLayout layout = DungeonLayout.current();
        int room = layout.currentRoom();
        if (room >= 0) {
            send(ctx.selfName(), layout.name(room), layout.tiles(room));
        }
    }

    /** Client thread: one frame for the room {@code name} made of the 11x11 grid cells {@code cells}, unless it is
     *  what was last sent, a switch is off, or any part does not check out. @return whether a frame was queued. */
    boolean send(String self, String name, int[] cells) {
        if (self == null || BridgeTables.room(name) == null || cells.length == 0 || cells.length > OdinMapCodec.MAX_TILES
                || !InteropConfig.getInstance().isRelayData() || !PartyDataConfig.getInstance().isShareEnabled()) {
            return false;
        }
        int[] tiles = new int[cells.length];
        for (int i = 0; i < cells.length; i++) {
            int col = cells[i] % DungeonLayout.GRID;
            int row = cells[i] / DungeonLayout.GRID;
            if (col % 2 != 0 || row % 2 != 0) {
                return false; // not a room tile: say nothing rather than a wrong shape
            }
            tiles[i] = row / 2 * OdinMapCodec.GRID + col / 2;
        }
        java.util.Arrays.sort(tiles);
        PartyInteropState.Fact<PartyInteropState.RoomSecrets> fact = PartyInteropState.roomSecrets(name);
        Integer found = fact != null && fact.source() == InteropSource.SELF ? fact.value().found() : null;
        String key = name + '|' + java.util.Arrays.toString(tiles) + '|' + found;
        if (key.equals(sentKey) || !offer(OdinMapCodec.encode(self, name, tiles, found))) {
            return false;
        }
        sentKey = key;
        return true;
    }
}
