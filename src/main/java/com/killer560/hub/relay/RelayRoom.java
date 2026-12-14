package com.killer560.hub.relay;

import com.killer560.hub.leapmenu.PartyTracker;
import net.minecraft.client.Minecraft;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * The relay room for Mod Chat's {@link Mode#PARTY} or {@link Mode#LOBBY} choice, derived from client state so every
 * member computes the same hash and the relay only sees the hash. There is no global room and no fallback:
 * {@link #current} returns null when the room cannot be computed, and callers stay disconnected
 * ({@link RelayClient.State#NO_ROOM}). Hashes are cut to 32 hex characters to fit the relay's 64-character room limit.
 */
public final class RelayRoom {

    static final int HEX_LENGTH = 32;

    private RelayRoom() {
    }

    public enum Mode {
        LOBBY("Lobby"),
        PARTY("Party");

        public final String label;

        Mode(String label) {
            this.label = label;
        }

        public Mode next() { return values()[(ordinal() + 1) % values().length]; }

        public Mode previous() { return values()[(values().length + ordinal() - 1) % values().length]; }
    }

    /** The room for {@code mode}, or null if it cannot be computed now. Client thread. */
    public static String current(Mode mode) { return mode == Mode.PARTY ? partyRoom() : HypixelLocation.lobbyRoom(); }

    /** {@code party:<hash>}, or null when alone or unknown. */
    private static String partyRoom() {
        Minecraft client = Minecraft.getInstance();
        String self = client == null || client.player == null ? null : client.player.getGameProfile().name();
        List<String> teammates = com.killer560.hub.modules.Modules.installed("lib-dungeon") ? PartyTracker.teammates() : List.of();
        if (self == null || teammates.isEmpty()) return null;
        // Sorted, lower-cased and de-duplicated so every member hashes identical input.
        TreeSet<String> names = new TreeSet<>();
        names.add(self.toLowerCase(Locale.ROOT));
        for (String teammate : teammates) {
            if (teammate != null && !teammate.isBlank()) {
                names.add(teammate.toLowerCase(Locale.ROOT));
            }
        }
        if (names.size() < 2) return null;
        String hash = sha256Hex(String.join(",", names));
        return hash == null ? null : "party:" + hash.substring(0, HEX_LENGTH);
    }

    static String sha256Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                out.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return out.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** "Party (4)" / "Lobby", for the settings tab; the tab explains a null room itself. */
    public static String describe(String room) {
        if (room == null || room.isEmpty()) return "-";
        if (room.startsWith("party:")) return "Party (" + (com.killer560.hub.modules.Modules.installed("lib-dungeon") ? PartyTracker.teammates().size() + 1 : 1) + ")";
        return room.startsWith("lobby:") ? "Lobby" : room;
    }
}
