package com.killer560.hub.relay;

import com.killer560.hub.scoreboard.ScoreboardData;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hypixel's per-instance id read off the sidebar's date line ("11/15/26 m312M"), so every Mod Chat client on the same
 * instance derives the same {@code lobby:<hash>} room without coordinating. The mod sends nothing to learn it.
 * {@link #expand} turns the short id into the long form older jars used. Not on p3sim: {@link #lobbyRoom()} stays null.
 */
public final class HypixelLocation {

    private static final Pattern DATE_ID = Pattern.compile("^\\d{1,2}/\\d{1,2}/\\d{2,4} ([A-Za-z]+[0-9][0-9A-Za-z]*)$");
    private static final Pattern CODES = Pattern.compile("§.");
    private static final long READ_INTERVAL_MS = 1_000L;

    private static volatile String serverId;
    private static long lastReadAtMs;
    /** A new ClientLevel (compared by reference) drops the old id. */
    private static Object lastLevel;

    /** A guest in another player's sim (set by the sim): no lobby read there. */
    public static volatile java.util.function.Predicate<Minecraft> simGuest = client -> false;

    private HypixelLocation() {
    }

    public static void register() {
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> reset());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset());
    }

    private static void reset() {
        serverId = null;
        lastLevel = null;
        lastReadAtMs = 0L;
    }

    /** Called from ModChatFeature's tick; reads the sidebar when a lobby room could use it. */
    public static void tick(Minecraft client, boolean lobbyModeNeeded) {
        if (!lobbyModeNeeded || client.player == null || client.getConnection() == null || isP3Sim(client)
                || simGuest.test(client) || client.getSingleplayerServer() != null) return;
        if (client.level != lastLevel) {
            lastLevel = client.level;
            serverId = null;
            lastReadAtMs = 0L;
        }
        long now = System.currentTimeMillis();
        if (now - lastReadAtMs < READ_INTERVAL_MS) return;
        lastReadAtMs = now;
        if (!com.killer560.hub.modules.Modules.installed("lib-dungeon")) return;
        for (String line : ScoreboardData.sidebarNow(client)) {
            Matcher m = DATE_ID.matcher(CODES.matcher(line).replaceAll("").trim());
            if (m.matches()) {
                serverId = expand(m.group(1));
                return;
            }
        }
    }

    /** m312M -> mini312m, M12A -> mega12a, L12 -> lobby12. */
    static String expand(String id) {
        String rest = id.substring(1);
        String head = switch (id.charAt(0)) {
            case 'm' -> "mini";
            case 'M' -> "mega";
            case 'L' -> "lobby";
            default -> id.substring(0, 1);
        };
        return (head + rest).toLowerCase(Locale.ROOT);
    }

    static String lobbyRoom() {
        String id = serverId;
        if (id == null) return null;
        String hash = RelayRoom.sha256Hex(id);
        return hash == null ? null : "lobby:" + hash.substring(0, RelayRoom.HEX_LENGTH);
    }

    /** An opaque key for the current lobby (the {@link #lobbyRoom} value), or null while unknown. */
    public static String lobbyKey() {
        return lobbyRoom();
    }

    public static boolean isKnown() { return serverId != null; }

    /** p3sim has no real instance id, so Lobby mode cannot work there. */
    public static boolean isP3Sim(Minecraft client) {
        ServerData server = client.getCurrentServer();
        return server != null && server.ip != null && server.ip.toLowerCase(Locale.ROOT).contains("p3sim");
    }
}
