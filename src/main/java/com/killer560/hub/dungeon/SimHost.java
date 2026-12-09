package com.killer560.hub.dungeon;

import com.killer560.hub.runsummary.RunRecord;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.function.Consumer;

/**
 * What the Dungeon Sim asks of the mod's other features (the reverse of {@link SimHooks}). The features install their
 * answers at boot; each default is the answer of a jar that has the sim without them.
 */
public final class SimHost {

    /** An etherwarp ray's result: whether it found a target, the block, and the state it stopped at (for logs). */
    public record Ray(boolean succeeded, BlockPos pos, BlockState state) {
        public static final Ray MISS = new Ray(false, null, null);
    }

    /** One room name the map designer draws, in screen units, with its secret count and its own color. */
    public record MapLabel(String name, String type, int secrets, boolean known, float x0, float y0, float x1, float y1,
                           int nameColor) {
    }

    /** The features' answers. */
    public interface Host {
        /** Diorite Glass's glass standing in for a pillar block. */
        default boolean isPillarGlass(BlockPos pos, BlockState state) { return false; }

        /** The boss sim restarted a device: the client's solvers drop their progress (Simon Says, or the i4 ones). */
        default void bossDeviceRestart(boolean simonSays) { }

        /** The sneaking eye height etherwarp casts from. */
        default double etherwarpEye() { return 1.62; }

        /** The etherwarp planner's ray. */
        default Ray etherwarpRay(Level level, double x0, double y0, double z0, double x1, double y1, double z1) {
            return Ray.MISS;
        }

        /** The feet height the Etherwarp Overlay stands you at on {@code target}. */
        default double etherwarpStandY(Level level, BlockPos target) { return target.getY() + 1.0; }

        /** The etherwarp pathfinder copies the sim's built floor; returns the sections it copied. */
        default int mirrorFloor(net.minecraft.server.level.ServerLevel level, int minX, int minZ, int maxX, int maxZ) {
            return 0;
        }

        default void dropFloorMirror() { }

        /** Secret Waypoints: a wither essence was taken at {@code pos}. */
        default void essenceCollected(BlockPos pos) { }

        /** Auto Puzzles: a sim puzzle failed. */
        default void puzzleFailed(String roomName) { }

        default void quizNewQuestion() { }

        default void weirdosNewRound() { }

        /** The Water Board solver's Optimized Path setting. */
        default boolean waterOptimizedPath() { return false; }

        /** The bundled set the live solver follows now (a failed board flips it once). */
        default boolean waterActiveSet() { return false; }

        default void waterForgetBoard() { }

        /** The spot the Interactive Map puts you at in a room, or null. */
        default int[] roomOverride(String roomName) { return null; }

        /** Architect's First Draft: {auto get, auto restart, click message}. */
        default boolean[] architectDraft() { return new boolean[3]; }

        /** Autopilot's key pickup range. */
        default double keyPickupRange() { return DungeonKeysRange.DEFAULT; }

        /** Auto Routes nodes saved for the room. */
        default int routeNodes(String roomName) { return 0; }

        /** Names of friends, best friends and mod users, for the co-op invite list. */
        default void knownPlayers(Consumer<String> add) { }

        /** Run Summary: the run page's lines. */
        default List<String> runDetailLines(RunRecord run) { return List.of(); }

        /** Run Summary: a party member's current name. */
        default String currentIgn(RunRecord.PartyMember member) { return member.name(); }

        /** The dungeon map's room labels over the designer; returns what was drawn, for the testkit. */
        default String drawMapLabels(GuiGraphicsExtractor g, Font font, float cell, List<MapLabel> labels) { return ""; }

        /** The dungeon map's {wither, blood, entrance} door colors. */
        default int[] mapDoorColors() { return new int[]{0xFF000000, 0xFFB23030, 0xFF00AA00}; }

        /** The dungeon map's door color priority for a room type (lower wins). */
        default int mapTypePriority(String type) { return 0; }
    }

    private static final Host NONE = new Host() {
    };
    private static Host host = NONE;

    private SimHost() {
    }

    public static void install(Host answers) {
        host = answers == null ? NONE : answers;
    }

    public static Host get() { return host; }

    /** Without Autopilot: its default base range plus Hypixel's bonus. */
    private static final class DungeonKeysRange {
        static final double DEFAULT = com.killer560.hub.doorkeys.DungeonKeys.pickupRange(
                com.killer560.hub.doorkeys.DungeonKeys.DEFAULT_BASE_RANGE);
    }
}
