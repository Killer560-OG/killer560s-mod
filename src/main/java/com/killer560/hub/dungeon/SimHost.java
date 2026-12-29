package com.killer560.hub.dungeon;

import com.killer560.hub.runsummary.RunRecord;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

/**
 * What the Dungeon Sim asks of the mod's other features (the reverse of {@link SimHooks}). One slot per answering
 * feature, so each feature module sets only its own from its {@code register} (docs/MODULES.md, "Sim hooks"); every
 * default is the answer of a jar that has the sim without that feature.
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

    /** Etherwarp math (lib-movement's TeleportUtils and LevelEtherGrid). */
    public interface Ether {
        /** The sneaking eye height etherwarp casts from. */
        default double eye() { return 1.62; }

        default Ray ray(Level level, double x0, double y0, double z0, double x1, double y1, double z1) { return Ray.MISS; }

        /** The feet height etherwarp stands you at on {@code target}. */
        default double standY(Level level, BlockPos target) { return target.getY() + 1.0; }

        /** The etherwarp grid copies the sim's built floor; returns the sections it copied. */
        default int mirrorFloor(ServerLevel level, int minX, int minZ, int maxX, int maxZ) { return 0; }

        default void dropMirror() { }
    }

    /** The puzzle solvers: the Quiz and Weirdos resets and the Water Board solver. */
    public interface Solvers {
        default void quizNewQuestion() { }

        default void weirdosNewRound() { }

        /** Ticks a timed click may be off in the Water Board solutions shown (Timing Precision). */
        default int waterTolerance() { return 8; }

        default void waterForgetBoard() { }

        /** Creeper Beams "Hide Completed Beams" for this joined pair. */
        default boolean beamHidden(net.minecraft.core.BlockPos a, net.minecraft.core.BlockPos b) { return false; }
    }

    /** Run Summary. */
    public interface Runs {
        /** The run page's lines. */
        default List<String> detailLines(RunRecord run) { return List.of(); }

        /** A party member's current name. */
        default String currentIgn(RunRecord.PartyMember member) { return member.name(); }
    }

    /** The dungeon map's look. */
    public interface MapLook {
        /** Room labels over the designer; returns what was drawn, for the testkit. */
        default String drawLabels(GuiGraphicsExtractor g, Font font, float cell, List<MapLabel> labels) { return ""; }

        /** {wither, blood, entrance} door colors. */
        default int[] doorColors() { return new int[]{0xFF000000, 0xFFB23030, 0xFF00AA00}; }

        /** Door color priority for a room type (lower wins). */
        default int typePriority(String type) { return 0; }
    }

    public static Ether ether = new Ether() {
    };
    public static Solvers solvers = new Solvers() {
    };
    public static Runs runs = new Runs() {
    };
    public static MapLook map = new MapLook() {
    };
    /** Diorite Glass: its glass standing in for a pillar block. */
    public static BiPredicate<BlockPos, BlockState> pillarGlass = (pos, state) -> false;
    /** The boss sim restarted a device (true = Simon Says, false = the i4): each solver adds its reset with {@link #onDeviceRestart}. */
    public static Consumer<Boolean> deviceRestart = simonSays -> { };
    /** Secret Waypoints: a wither essence was taken at the position. */
    public static Consumer<BlockPos> essenceTaken = pos -> { };
    /** Auto Puzzles: a sim puzzle failed (room name). */
    public static Consumer<String> puzzleFailed = room -> { };
    /** The spot the Interactive Map puts you at in a room, or null. */
    public static Function<String, int[]> roomSpot = room -> null;
    /** Architect's First Draft: {auto get, auto restart, click message}. */
    public static Supplier<boolean[]> architectDraft = () -> new boolean[3];
    /** Autopilot's key pickup range; without it, its default base range plus Hypixel's bonus. */
    public static DoubleSupplier keyPickupRange =
            () -> com.killer560.hub.doorkeys.DungeonKeys.pickupRange(com.killer560.hub.doorkeys.DungeonKeys.DEFAULT_BASE_RANGE);
    /** Auto Routes nodes saved for the room. */
    public static ToIntFunction<String> routeNodes = room -> 0;
    /** Mod users' names for the co-op invite list (friends and best friends come from lib-social). */
    public static Consumer<Consumer<String>> modUsers = add -> { };

    /** Score Calculator: the sim put up another floor or room, maybe in the same world, so the run's state goes. */
    public static Runnable newMap = () -> { };

    private SimHost() {
    }

    public static void onDeviceRestart(Consumer<Boolean> reset) {
        deviceRestart = deviceRestart.andThen(reset);
    }
}
