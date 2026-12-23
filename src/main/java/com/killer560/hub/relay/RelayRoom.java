package com.killer560.hub.relay;

import com.killer560.hub.leapmenu.PartyTracker;
import net.minecraft.client.Minecraft;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * The relay room for a party ({@link Mode#PARTY}) or a lobby ({@link Mode#LOBBY}), derived from client state so every
 * member computes the same hash. A party's names are public, so its hash is no key: the relay is also shown the names
 * ({@link #shownNames}) and lets only the players on them in. There is no global room and no fallback: {@link #current}
 * returns null when the room cannot be computed, and callers stay disconnected ({@link RelayClient.State#NO_ROOM}).
 * Hashes are cut to 32 hex characters to fit the relay's 64-character room limit.
 */
public final class RelayRoom {

    static final int HEX_LENGTH = 32;
    /** The relay takes no longer list. */
    private static final int MAX_NAMES = 100;

    /** The last party room, and the names its id is the hash of. */
    private static volatile Party party = new Party("", "");

    private record Party(String room, String names) {
    }

    private RelayRoom() {
    }

    public enum Mode { LOBBY, PARTY }

    /** The room for {@code mode}, or null if it cannot be computed now. Client thread. */
    public static String current(Mode mode) { return mode == Mode.PARTY ? partyRoom() : HypixelLocation.lobbyRoom(); }

    /** {@code party:<hash>}, or null when alone or unknown. */
    private static String partyRoom() {
        Minecraft client = Minecraft.getInstance();
        String self = client == null || client.player == null ? null : client.player.getGameProfile().name();
        List<String> teammates = com.killer560.hub.modules.Modules.installed("lib-dungeon") ? PartyTracker.teammates() : List.of();
        if (self == null || teammates.isEmpty() || PartyTracker.partyGone()) return null;
        // Sorted, lower-cased and de-duplicated so every member hashes identical input.
        TreeSet<String> names = new TreeSet<>();
        names.add(self.toLowerCase(Locale.ROOT));
        for (String teammate : teammates) {
            if (teammate != null && !teammate.isBlank()) {
                names.add(teammate.toLowerCase(Locale.ROOT));
            }
        }
        if (names.size() < 2) return null;
        String list = String.join(",", names);
        if (!list.equals(party.names)) {
            String hash = sha256Hex(list);
            if (hash == null) return null;
            party = new Party("party:" + hash.substring(0, HEX_LENGTH), list);
        }
        return party.room;
    }

    /**
     * The names {@code room} is the hash of, for the relay's check that the signed-in account is one of them. Null when
     * they would not pass it: no party room, too many names, or the server knows this player by another name (a nick).
     */
    static String shownNames(String room) {
        Party shown = party;
        List<String> names = List.of(shown.names.split(","));
        String account = Minecraft.getInstance().getUser().getName().toLowerCase(Locale.ROOT);
        return room.equals(shown.room) && names.size() <= MAX_NAMES && names.contains(account) ? shown.names : null;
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
