package com.killer560.hub.instaclearwarning;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.autoclear.AutoClearTargets;
import com.killer560.hub.autoclear.KeyRooms;
import com.killer560.hub.dungeonalerts.DungeonAlertsFeature;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ServerLag;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ambient.Bat;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.Arrays;

/**
 * Block Insta Clear Doors (Insta Clear Warning's option, killer560 2026-11-29: "for block instaclear add it as an
 * option"). Hypixel makes a room's mobs 0-11 ticks after a player stands in the map tile in front of its door, so a
 * wither door opened before that finds the room empty, it counts as cleared at once and its key never drops. While the
 * option is on, HIS left or right click on a locked wither door is cancelled (title and sound, nothing sent) until a mob
 * (a mob entity or a starred name stand) is loaded in the room behind, or a party member (you included) has stood
 * {@link #STAND_TICKS} ticks in the tile in front of that door. Fairy, blood, puzzle and entrance rooms and a room the map
 * already shows cleared are let through, and so is any click outside a dungeon or in a boss fight.
 *
 * <p>Only the mixin on {@code Minecraft.startAttack / continueAttack / startUseItem} asks ({@link #holds}), and those run
 * for his own mouse only: Auto Clear, Auto Door Opener and Autopilot click through {@code gameMode.useItemOn}, which this
 * never sees (Auto Clear and Autopilot ask {@code KeyRooms.unmadeBehind}, which reads the same counts and mob scan). Per
 * tick it counts who stands in which room tile (a handful of players, 121 ints), only in a dungeon before the boss with
 * the option on or in the cheat build; the entity scan runs per door click, or per tick while an automation holds one.
 */
public final class BlockInstaClear {

    /** Ticks someone stood in the tile in front of the door before Hypixel has made the room behind it (0-11 measured). */
    public static final int STAND_TICKS = 15;
    private static final int GRID = DungeonLayout.GRID;
    /** Ticks someone has stood in each room tile without a break, and the tiles that got to {@link #STAND_TICKS} this run. */
    private static final int[] STOOD = new int[GRID * GRID];
    private static final boolean[] READY = new boolean[GRID * GRID];
    private static final boolean[] HERE = new boolean[GRID * GRID];
    /** {@link ServerLag#mark()} at the first of those ticks: a tick the server did not run is no tick of standing. */
    private static final long[] SINCE = new long[GRID * GRID];
    private static Object lastLevel;
    private static int lastGeneration = Integer.MIN_VALUE;
    private static long lastTitleMs;
    private static int held;
    private static int letThrough;

    private BlockInstaClear() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("BlockInstaClear", BlockInstaClear::tick));
    }

    private static boolean active() {
        return optionOn() && inClear();
    }

    private static boolean optionOn() {
        InstaClearWarningConfig cfg = InstaClearWarningConfig.getInstance();
        return cfg.isBlockDoors() && cfg.isEnabled();
    }

    private static boolean inClear() {
        return DungeonState.isInDungeon() && !DungeonModel.isInBoss();
    }

    private static void tick(Minecraft client) {
        if (client.level != lastLevel || DungeonModel.resetGeneration() != lastGeneration) {
            lastLevel = client.level;
            lastGeneration = DungeonModel.resetGeneration();
            Arrays.fill(STOOD, 0);
            Arrays.fill(READY, false);
        }
        if (client.player == null || client.level == null
                || !(BuildVariant.CHEAT_FEATURES_ENABLED || optionOn()) || !inClear()) {
            return;
        }
        Arrays.fill(HERE, false);
        mark(client.player.getX(), client.player.getZ());
        var conn = client.getConnection();
        for (AbstractClientPlayer p : client.level.players()) {
            // Dungeon mobs with a player model (Lost Adventurer...) DO get tab entries, with a version 2 UUID (acrun-1204-insta:
            // the Well's counted as someone standing in its tile, so its neighbor's mobs were taken as made); real players are version 4.
            if (p != client.player && p.getUUID().version() == 4 && conn != null && conn.getPlayerInfo(p.getUUID()) != null) {
                mark(p.getX(), p.getZ());
            }
        }
        for (int i = 0; i < HERE.length; i++) {
            STOOD[i] = HERE[i] ? STOOD[i] + 1 : 0;
            if (STOOD[i] == 1) {
                SINCE[i] = ServerLag.mark();
            }
            if (!READY[i] && stood(i, STAND_TICKS)) {
                READY[i] = true;
            }
        }
    }

    private static void mark(double x, double z) {
        int cell = roomCell(x, z);
        if (cell >= 0) {
            HERE[cell] = true;
        }
    }

    /** The room tile (an even-even grid cell) a world position is inside, or -1 (in a doorway or off the grid). */
    static int roomCell(double x, double z) {
        int gx = 2 * (int) Math.round((x - DungeonModel.START_X) / 32.0);
        int gz = 2 * (int) Math.round((z - DungeonModel.START_Z) / 32.0);
        if (gx < 0 || gz < 0 || gx >= GRID || gz >= GRID) {
            return -1;
        }
        BlockPos c = DungeonLayout.cellCenter(gx, gz);
        return Math.abs(x - c.getX() - 0.5) <= 15.5 && Math.abs(z - c.getZ() - 0.5) <= 15.5 ? gz * GRID + gx : -1;
    }

    /** The door cell whose lock blocks include {@code pos}, or -1. */
    static int doorAt(BlockPos pos) {
        int gx = (int) Math.round((pos.getX() - DungeonModel.START_X) / 16.0);
        int gz = (int) Math.round((pos.getZ() - DungeonModel.START_Z) / 16.0);
        if (gx < 0 || gz < 0 || gx >= GRID || gz >= GRID || (gx + gz) % 2 == 0) {
            return -1;
        }
        int door = gz * GRID + gx;
        BlockPos at = DungeonLayout.doorBlock(door);
        return Math.abs(pos.getX() - at.getX()) <= 1 && Math.abs(pos.getZ() - at.getZ()) <= 1
                && pos.getY() >= at.getY() && pos.getY() <= at.getY() + 3 ? door : -1;
    }

    /**
     * Called at the head of his click ({@code startAttack}, held {@code continueAttack}, {@code startUseItem}): true to
     * cancel it. Cheap when the option is off or he does not look at a wither door.
     */
    public static boolean holds(Minecraft client) {
        if (client.player == null || client.level == null || !(client.hitResult instanceof BlockHitResult hit)
                || hit.getType() != HitResult.Type.BLOCK || !active()) {
            return false;
        }
        int door = doorAt(hit.getBlockPos());
        if (door < 0) {
            return false;
        }
        DungeonLayout layout = DungeonLayout.current();
        if (layout.doorType(door) != DungeonLayout.DOOR_WITHER || !layout.isLocked(door)) {
            return false;
        }
        // The tile in front of the door is the one he stands on the side of; the room behind is the other.
        int[] sides = com.killer560.hub.livemap.DungeonLayout.sideCells(door);
        if (sides[0] < 0 || sides[1] < 0) {
            return false;
        }
        int side = frontSide(client, sides);
        int room = layout.roomOfCell(sides[1 - side]);
        if (room < 0 || !KeyRooms.mayHoldKey(layout, room) || AutoClearTargets.isClearedOnMap(layout, room)
                || stood(sides[side], STAND_TICKS) || mobBehind(client, layout, room)) {
            letThrough++;
            return false;
        }
        held++;
        long now = System.currentTimeMillis();
        if (now - lastTitleMs > 400) {
            lastTitleMs = now;
            DungeonAlertsFeature.showTitle("§cInsta Clear!", "§7Wait for the room's mobs to load", 0, 20, 5);
            if (InstaClearWarningConfig.getInstance().isSound()) {
                DungeonAlertsFeature.playSound(SoundEvents.NOTE_BLOCK_BASS.value(), 0.6f, 0.8f);
            }
        }
        return true;
    }

    /** Which of a door's two {@code sides} he is on: the index of the tile in front of it. */
    public static int frontSide(Minecraft client, int[] sides) {
        return distSq(client, sides[0]) <= distSq(client, sides[1]) ? 0 : 1;
    }

    /** Someone has stood {@code ticks} server ticks in {@code cell} now, or {@link #STAND_TICKS} earlier this run. */
    public static boolean stood(int cell, int ticks) {
        return READY[cell] || STOOD[cell] >= ticks && STOOD[cell] - ServerLag.ticksSince(SINCE[cell]) >= ticks;
    }

    private static double distSq(Minecraft client, int cell) {
        BlockPos c = DungeonLayout.cellCenter(cell);
        double dx = client.player.getX() - c.getX();
        double dz = client.player.getZ() - c.getZ();
        return dx * dx + dz * dz;
    }

    /** A mob entity (no bat: those are secrets) or a starred name stand is loaded inside {@code room}. */
    public static boolean mobBehind(Minecraft client, DungeonLayout layout, int room) {
        for (Entity e : client.level.entitiesForRendering()) {
            boolean mob = e instanceof Mob && !(e instanceof Bat)
                    || e instanceof ArmorStand s && s.hasCustomName() && s.getName().getString().contains("✯");
            if (mob) {
                int cell = roomCell(e.getX(), e.getZ());
                if (cell >= 0 && layout.roomOfCell(cell) == room) {
                    return true;
                }
            }
        }
        return false;
    }

    /** For the testkit: clicks held back, and let through, since the client started. */
    public static int testHeld() {
        return held;
    }

    public static int testLetThrough() {
        return letThrough;
    }

    /** For the testkit: ticks of unbroken standing in the room tile (grid cell), and whether it ever got to 15. */
    public static int testStood(int cell) {
        return STOOD[cell];
    }

    public static boolean testReady(int cell) {
        return READY[cell];
    }
}
