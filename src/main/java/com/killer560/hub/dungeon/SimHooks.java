package com.killer560.hub.dungeon;

import com.killer560.hub.roomdatabase.RoomEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;

import java.util.List;

/**
 * What the rest of the mod asks of the Dungeon Sim module (roomsim + bosssim). The sim installs its answers when it
 * registers; each default is the answer of a jar without the sim, which is also the sim's own answer outside a sim world.
 */
public final class SimHooks {

    /** Hydra Strike in the sim's Terror armor: always at its full stacks. */
    public static final int HYDRA_STACKS = 10;
    public static final double HYDRA_ARROW_SPEED_PER_STACK = 0.03;
    public static final int HYDRA_EXTRA_ARROWS = 2;

    /** The sim's answers. */
    public interface Sim {
        default boolean isActive() { return false; }

        default boolean canAct(Minecraft client) { return false; }

        default boolean isGuest(Minecraft client) { return false; }

        default boolean isGeneratedFloor() { return false; }

        default boolean arrivalHolding() { return false; }

        default boolean planBoss() { return false; }

        default boolean terrorArmor() { return false; }

        default int keysHeld() { return 0; }

        default boolean isLockedDoorBlock(BlockPos pos) { return false; }

        default Boolean keyRoomMade(String roomName) { return null; }

        default boolean keyRoomShown(String roomName) { return false; }

        default boolean keyRoomInstaReady(String roomName) { return false; }

        default boolean mapHeldForTest() { return false; }

        default int[] bossPortal() { return null; }

        default void recordMiniboss(String room, Object frame, Player boss, Iterable<? extends Player> players) { }

        default boolean dispatchCommand(String command) { return false; }

        default boolean breakRefuses(BlockGetter level, BlockPos pos) { return false; }

        default boolean runStarted() { return false; }

        default boolean runArmed() { return false; }

        default boolean witherDoorTheoretical(int idx) { return false; }

        default int roomState(String roomName) { return -1; }

        default String roomNameAtCell(int cell) { return null; }

        default List<int[]> identifiedRoomsWithRotation() { return List.of(); }

        default RoomEntry roomEntryAt(int id) { return null; }

        default boolean roomHasCell(int id, int cell) { return false; }

        default int puzzleDy(String roomName) { return 0; }

        /** The sim's menu over {@code parent}, or null without the sim. */
        default Screen openMenu(Screen parent) { return null; }
    }

    private static final Sim NONE = new Sim() {
    };
    private static Sim sim = NONE;

    private SimHooks() {
    }

    public static void install(Sim answers) {
        sim = answers == null ? NONE : answers;
    }

    /** Whether the sim module answers (false in a jar without it). */
    public static boolean installed() { return sim != NONE; }

    /** True only inside a sim world the mod itself opened. */
    public static boolean isActive() { return sim.isActive(); }

    /** Whether sim behavior may act right now (a local sim world, never a real server). */
    public static boolean canAct(Minecraft client) { return sim.canAct(client); }

    /** A read-only guest in another player's sim. */
    public static boolean isGuest(Minecraft client) { return sim.isGuest(client); }

    public static boolean isGeneratedFloor() { return sim.isGeneratedFloor(); }

    /** The sim holds his arrival (a teleport not yet answered). */
    public static boolean arrivalHolding() { return sim.arrivalHolding(); }

    /** The sim's boss was built from its plan, whose P3 gates have no arch. */
    public static boolean planBoss() { return sim.planBoss(); }

    /** The sim's armor is Terror (Hydra Strike at {@link #HYDRA_STACKS}). */
    public static boolean terrorArmor() { return sim.terrorArmor(); }

    public static int keysHeld() { return sim.keysHeld(); }

    public static boolean isLockedDoorBlock(BlockPos pos) { return sim.isLockedDoorBlock(pos); }

    /** Whether the sim made the room's key room, or null when it has no say. */
    public static Boolean keyRoomMade(String roomName) { return sim.keyRoomMade(roomName); }

    /** Whether the sim's map would show the armed key room as discovered by now. */
    public static boolean keyRoomShown(String roomName) { return sim.keyRoomShown(roomName); }

    public static boolean keyRoomInstaReady(String roomName) { return sim.keyRoomInstaReady(roomName); }

    public static boolean mapHeldForTest() { return sim.mapHeldForTest(); }

    /** The boss sim's portal cell, or null. */
    public static int[] bossPortal() { return sim.bossPortal(); }

    /** A miniboss seen on Hypixel, for the sim's mob looks ({@code frame} is the room's autoroutes RouteCoords.Frame). */
    public static void recordMiniboss(String room, Object frame, Player boss, Iterable<? extends Player> players) {
        sim.recordMiniboss(room, frame, boss, players);
    }

    /** Runs {@code command} as the sim's own command when it is one; false = send it to the server. */
    public static boolean dispatchCommand(String command) { return sim.dispatchCommand(command); }

    public static boolean breakRefuses(BlockGetter level, BlockPos pos) { return sim.breakRefuses(level, pos); }

    public static boolean runStarted() { return sim.runStarted(); }

    public static boolean runArmed() { return sim.runArmed(); }

    public static boolean witherDoorTheoretical(int idx) { return sim.witherDoorTheoretical(idx); }

    /** The map state the sim wants the room painted as, or -1. */
    public static int roomState(String roomName) { return sim.roomState(roomName); }

    public static String roomNameAtCell(int cell) { return sim.roomNameAtCell(cell); }

    public static List<int[]> identifiedRoomsWithRotation() { return sim.identifiedRoomsWithRotation(); }

    public static RoomEntry roomEntryAt(int id) { return sim.roomEntryAt(id); }

    public static boolean roomHasCell(int id, int cell) { return sim.roomHasCell(id, cell); }

    /** How far the sim moved the room's puzzle up or down. */
    public static int puzzleDy(String roomName) { return sim.puzzleDy(roomName); }

    public static Screen openMenu(Screen parent) { return sim.openMenu(parent); }
}
