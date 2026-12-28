package com.killer560.hub.modchat;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.relay.HypixelLocation;
import com.killer560.hub.relay.RelayClient;
import com.killer560.hub.relay.RelayRoom;
import com.killer560.hub.relay.RelayTap;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;


/**
 * "Mod Chat": one chat channel for every mod user, wherever they are, plus private messages. It goes over the mod's own
 * relay (one socket, {@link ModChatDm}) and never touches Hypixel. {@code /kc} lives in {@link ModChatChannel}.
 * <p>
 * <b>There is deliberately no fallback to Hypixel chat.</b> If the relay is unreachable, sending fails and says so.
 * <p>
 * This class also keeps the relay's party / lobby ROOM socket up for the data features (party dungeon data, Team Melody,
 * Song Tag, Mod Tag, Crystal Hollows sharing). No chat travels through the rooms.
 */
public final class ModChatFeature {

    /** Two seconds. The room name only changes when the party does, and reconnecting is not free. */
    private static final int TICKS_BETWEEN_CHECKS = 40;

    private static int tickCounter;

    /** Set by legacy: other party data that needs the party room (Team Melody, the Autopilot's party loop),
     *  Song Tag wanting the relay, and the features that read a Mod Chat line (Party Commands,
     *  Auto Meow). Each answers false or does nothing without them. */
    public static volatile java.util.function.BooleanSupplier partyRoomData = () -> false;
    public static volatile java.util.function.BooleanSupplier songs = () -> false;
    /** Mod Tag is on (see others or show yourself): it needs the LOBBY room, whatever Mod Chat's mode. */
    public static volatile java.util.function.BooleanSupplier modTag = () -> false;
    public static volatile java.util.function.BiConsumer<String, String> lineListeners = (from, message) -> { };
    /** A line with a slur in it is not shown. */
    public static volatile java.util.function.Predicate<String> hiddenLine = line -> false;
    /** Hypixel's chat channel is all chat or not known, set by Chat Channel (chatchannel/). */
    public static volatile java.util.function.BooleanSupplier inAllChannel = () -> true;

    private ModChatFeature() {
    }

    public static void register() {
        HypixelLocation.register();
        ModChatChannel.register();
        ModChatDm.register();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("ModChatFeature.onTick", ModChatFeature::onTick));
    }

    private static void onTick(Minecraft client) {
        if (++tickCounter < TICKS_BETWEEN_CHECKS) return;
        tickCounter = 0;
        ModChatConfig cfg = ModChatConfig.getInstance();
        // The relay also carries party dungeon data (hub/partydata, Team Melody), ON by default and independent of Mod
        // Chat: without Mod Chat, data uses the party room, never a lobby room.
        boolean chatOn = cfg.isEnabled();
        // Team Melody needs the party room whatever the other data switches say.
        boolean dataOn = (com.killer560.hub.interop.InteropConfig.getInstance().isEnabled()
                && com.killer560.hub.interop.InteropConfig.getInstance().isRelayData()
                && com.killer560.hub.partydata.PartyDataConfig.getInstance().isShareEnabled())
                || partyRoomData.getAsBoolean();
        // Crystal Hollows structure sharing ("ch.v1.find", the Crystal Hollows Map's sharing) needs a LOBBY room: a find
        // only means anything to someone on the same server, since Hypixel lays that world out differently on each.
        boolean chNeedsLobby = com.killer560.hub.util.MiningHooks.wantsLobbyRoom.getAsBoolean();
        // Song Tag packets ride the relay and its line is drawn over players within 16 blocks (the LOBBY): so Share My Song
        // or Show Others' Songs keeps the relay up, in the lobby room when Mod Chat does not choose one.
        boolean songsOn = songTagWantsRelay();
        // Mod Tag tags players you can SEE, so it needs the lobby room (in a dungeon: the instance, the whole party);
        // a party room only matches when every member's PartyTracker lists the same names.
        boolean tagOn = modTag.getAsBoolean();
        boolean on = (chatOn || dataOn || songsOn || chNeedsLobby || tagOn)
                && client.getConnection() != null && client.player != null;
        boolean inDungeon = com.killer560.hub.secrets.DungeonState.isInDungeon();
        // The main socket sits in the party room while partied (party data), else in the lobby room. Crystal Hollows
        // sharing needs the lobby (Hypixel lays the Hollows out per server); in a dungeon the party is the lobby.
        RelayRoom.Mode mode = (dataOn || chatOn) && (!chNeedsLobby || inDungeon)
                && RelayRoom.current(RelayRoom.Mode.PARTY) != null ? RelayRoom.Mode.PARTY
                : songsOn || chNeedsLobby || tagOn ? RelayRoom.Mode.LOBBY : RelayRoom.Mode.PARTY;
        boolean lobbyWanted = on && (tagOn || songsOn && !inDungeon);
        // Only reads the sidebar id when a lobby room could use it. Nothing is ever sent for it.
        HypixelLocation.tick(client, on && (mode == RelayRoom.Mode.LOBBY || lobbyWanted));
        // null (never a wider fallback room) when the room can't be computed yet: RelayClient goes NO_ROOM.
        String room = on ? RelayRoom.current(mode) : null;
        RelayClient.update(on, cfg.getRelayUrl(), room);
        // While the main socket is in the party room, a second one (RelayTap) carries Song Tag and Mod Tag in the lobby.
        String lobby = lobbyWanted ? RelayRoom.current(RelayRoom.Mode.LOBBY) : null;
        RelayTap.update(cfg.getRelayUrl(), lobby != null && !lobby.equals(room) ? lobby : null);
        ModChatDm.wanted = chatOn && client.getConnection() != null;
    }

    /** Song Tag needs the relay: you share your song, or you want to see other players'. */
    static boolean songTagWantsRelay() {
        return songs.getAsBoolean();
    }

    /** Longest line sent or shown; the relay cuts at the same length. */
    static final int MAX_TEXT = 256;

    /** Received text made safe to print: capped, without section signs, control characters (fake line breaks) or format
     *  characters (bidi overrides and zero-width ones that reverse or hide text). */
    static String clean(String s, int max) {
        if (s == null) return "";
        int n = Math.min(s.length(), max);
        StringBuilder out = new StringBuilder(n);
        for (int i = 0; i < n; ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            int type = Character.getType(cp);
            if (cp != '§' && type != Character.CONTROL && type != Character.FORMAT) {
                out.appendCodePoint(cp);
            }
        }
        return out.toString();
    }

    static boolean isSelf(String name) {
        Minecraft client = Minecraft.getInstance();
        String self = client.player == null ? null : client.player.getGameProfile().name();
        return self != null && self.equalsIgnoreCase(name);
    }
}
