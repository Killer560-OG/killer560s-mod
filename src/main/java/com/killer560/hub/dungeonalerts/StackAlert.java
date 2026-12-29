package com.killer560.hub.dungeonalerts;

import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.livemap.RoomStatus;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.SkyblockGate;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Stacking Alert: a title and a sound once you and a teammate (with Teammates Too, or two others) have both stood in the same
 * room for the set seconds while the map still shows it open, so one of you can move on. Each player is told about once per
 * room. Blood, Fairy and the Entrance, where a party stands together anyway, never count, nor does a room of unknown type.
 */
final class StackAlert {

    static final String KEY = "stacking";
    private static final int POLL_TICKS = 10;
    private static final Set<String> SHARED_ROOMS = Set.of("BLOOD", "FAIRY", "ENTRANCE");

    /** The room (its main tile) a player is in, and since when. */
    private record Stay(int room, long since) {
    }

    private static Map<String, Stay> stays = Map.of();
    /** Room and name of everyone an alert has named (you too: walking into a stack already told about is news to you). */
    private static final Set<String> told = new HashSet<>();
    private static int poll = 0;

    private StackAlert() {
    }

    static void tick(Minecraft client) {
        if (!DungeonAlertsConfig.getInstance().stackAlert || client.player == null || !DungeonState.isInDungeon()
                || LiveMapFeature.isInBoss() || !LiveMapFeature.hasRoomStates() || !SkyblockGate.allows()) {
            stays = Map.of();
            return;
        }
        if (++poll < POLL_TICKS) {
            return;
        }
        poll = 0;
        look(client, System.currentTimeMillis());
    }

    private static void look(Minecraft client, long now) {
        DungeonAlertsConfig cfg = DungeonAlertsConfig.getInstance();
        String self = client.player.getGameProfile().name();
        boolean ghost = PartyTracker.selfDead(client);
        Map<String, Stay> here = new LinkedHashMap<>();
        Map<Integer, List<String>> settled = new LinkedHashMap<>();
        RoomStatus.forEachInRoom((name, room) -> {
            if (ghost && name.equals(self)) {
                return;
            }
            Stay was = stays.get(name);
            Stay stay = was != null && was.room == room ? was : new Stay(room, now);
            here.put(name, stay);
            if (now - stay.since >= cfg.stackSeconds * 1000L) {
                settled.computeIfAbsent(room, r -> new ArrayList<>()).add(name);
            }
        });
        stays = here;
        settled.forEach((room, names) -> {
            if (names.size() < 2 || !names.contains(self) && !cfg.stackOthers || !worthOne(room)) {
                return;
            }
            boolean news = false;
            for (String name : names) {
                news |= told.add(room + ":" + name);
            }
            if (news) {
                boolean mine = names.remove(self);
                RoomEntry entry = LiveMapFeature.roomEntryAt(room);
                DungeonAlertsFeature.alert(KEY, "§eStacked!", "§f" + joined(names) + " §7" + (names.size() > 1 ? "are" : "is") + " in §f"
                        + (entry != null ? entry.name : mine ? "this room" : "the same room") + (mine ? " §7too" : ""));
            }
        });
    }

    /** Whether the room over this tile is still to do and one player's work. */
    private static boolean worthOne(int room) {
        String type = LiveMapFeature.roomTypeOfIndex(room);
        return type != null && !SHARED_ROOMS.contains(type) && RoomStatus.isRoomOpen(room);
    }

    /** "A", "A and B", "A, B and C". */
    private static String joined(List<String> names) {
        int last = names.size() - 1;
        return last < 1 ? names.getFirst() : String.join(", ", names.subList(0, last)) + " and " + names.get(last);
    }

    static void onWorldChange() {
        stays = Map.of();
        told.clear();
    }
}
