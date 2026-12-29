package com.killer560.hub.mobesp;

import com.killer560.hub.autoroutes.RouteCoords;
import com.killer560.hub.bloodrush.BloodRushData;
import com.killer560.hub.livemap.DungeonLayout;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Include Next Rooms. Hypixel sends the bodies of a room's mobs as soon as a player is one door away, but their name tags
 * only from about 24 blocks, so from the doorway nothing in the next room reads as starred. A mob there on one of the
 * room's starred spawn spots (the Blood Rush table) is taken for starred until its own tag says it is plain: 998 in 1000
 * starred mobs stand within {@link #REACH} of a spot, and 1 in 100 plain ones does without bringing its tag along. What the
 * map shows for the room is no guide, it often reads opened while he still stands in the Entrance.
 */
final class NextRooms {

    /** How far from its spawn spot a starred mob stands at most, in blocks. */
    private static final double REACH = 2.5;
    /** The starred spawn spots, grown by {@link #REACH}, of the rooms a door from his that he has not been in. */
    private static final List<AABB> SPOTS = new ArrayList<>();
    /** Map cells of the rooms he has been in: their mobs have shown him their tags. */
    private static final IntOpenHashSet BEEN = new IntOpenHashSet();
    /** Mob ids taken for starred: kept, so a mob stays highlighted as it walks and as its room opens. */
    private static final IntOpenHashSet TAKEN = new IntOpenHashSet();
    /** Mob ids a plain tag was seen on: ruled out for good, also once the tag is out of range again. */
    private static final IntOpenHashSet PLAIN = new IntOpenHashSet();
    private static DungeonLayout builtFor;
    private static int rebuilds;

    private NextRooms() {
    }

    /** Entity ids restart with the level. */
    static void reset() {
        SPOTS.clear();
        BEEN.clear();
        TAKEN.clear();
        PLAIN.clear();
        builtFor = null;
    }

    /** Once a tick, before {@link #starred}: the spots are rebuilt only when his room or the layout has changed. */
    static void update() {
        DungeonLayout layout = DungeonLayout.current();
        if (layout == builtFor) {
            return;
        }
        builtFor = layout;
        rebuilds++;
        SPOTS.clear();
        int here = layout.currentRoom();
        if (here < 0) {
            return;
        }
        for (int cell : layout.tiles(here)) {
            BEEN.add(cell);
        }
        for (int door = 0; door < DungeonLayout.GRID * DungeonLayout.GRID; door++) {
            if (!layout.isDoor(door)) {
                continue;
            }
            int[] sides = DungeonLayout.sideCells(door);
            int a = layout.roomOfCell(sides[0]);
            int b = layout.roomOfCell(sides[1]);
            int next = a == here ? b : b == here ? a : -1;
            int[] frame = layout.clayRotation(next);
            if (frame == null || Arrays.stream(layout.tiles(next)).anyMatch(BEEN::contains)) {
                continue;
            }
            String name = layout.name(next);
            if (BloodRushData.isMini(name)) {
                continue; // its one starred mob is the miniboss, known by its name from any distance
            }
            for (AABB spot : BloodRushData.worldBoxes(name, new RouteCoords.Frame(name, frame[0], frame[1], frame[2]))) {
                SPOTS.add(spot.inflate(REACH));
            }
        }
    }

    /** Whether {@code mob}, a living one that shows no star, is taken for starred. */
    static boolean starred(Minecraft client, Entity mob) {
        int id = mob.getId();
        if (PLAIN.contains(id) || !TAKEN.contains(id) && !onSpot(mob)) {
            return false;
        }
        if (MobEspFeature.hasPlainTag(client, mob)) {
            PLAIN.add(id);
            return false;
        }
        TAKEN.add(id);
        return true;
    }

    private static boolean onSpot(Entity mob) {
        AABB body = mob.getBoundingBox();
        for (int i = 0; i < SPOTS.size(); i++) {
            if (SPOTS.get(i).intersects(body)) {
                return true;
            }
        }
        return false;
    }

    static int rebuilds() {
        return rebuilds;
    }
}
