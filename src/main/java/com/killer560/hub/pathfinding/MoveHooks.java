package com.killer560.hub.pathfinding;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

/** What the movement library asks features it cannot name; set by LegacyMovementHooks (docs/MODULES.md, "Movement library"). */
public final class MoveHooks {

    private MoveHooks() {
    }

    /** A mover owns the player's movement: Auto Sprint keeps off the sprint key. */
    public static BooleanSupplier ownsMovement = ShortWalk::isActive;
    /** A mover is driving the keys this tick. */
    public static BooleanSupplier driving = ShortWalk::isDriving;
    /** The Interactive Map's client tick count (LevelEtherGrid's block-change gate). */
    public static LongSupplier clientTick = () -> 0L;
    /** The landing blocks refused from a spot, or null (the trip cache). Any thread. */
    public static Function<Vec3, Set<Long>> refusedLandings = at -> null;
    /** A trip-cache job waits for the planner thread. */
    public static BooleanSupplier tripJobWaiting = () -> false;
    /** The planner thread ran {@code what} from {@code from} (nanos) to now. */
    public static PlannerRan plannerRan = (what, from, detail) -> {
    };
    /** Blocks changed in a box: precomputed trips through it are dropped. */
    public static BoxChanged blocksChanged = (x0, y0, z0, x1, y1, z1) -> {
    };
    /** A Blink hold is running. */
    public static BooleanSupplier blinkHolding = () -> false;
    /** Millis of the last leap. */
    public static LongSupplier lastLeapMs = () -> 0L;
    /** Vanilla's right click (Minecraft.startUseItem). */
    public static Consumer<Minecraft> startUseItem = client -> {
    };

    /** Mana an Aspect of the Void costs (its lore in roomsim/SimItemLore). */
    public static final long AOTV_MANA = 50;
    /** The mana the action bar shows, for Zero Ping Etherwarp's Mana Gate (no figure: -1, never short). */
    public static Mana mana = new Mana() {
        @Override public long now() { return -1; }
        @Override public boolean barSaysShort() { return false; }
        @Override public long cost(net.minecraft.world.item.ItemStack held) { return 0; }
    };

    public interface Mana {
        long now();

        boolean barSaysShort();

        long cost(net.minecraft.world.item.ItemStack held);
    }

    @FunctionalInterface
    public interface PlannerRan {
        void ran(String what, long from, String detail);
    }

    @FunctionalInterface
    public interface BoxChanged {
        void changed(int x0, int y0, int z0, int x1, int y1, int z1);
    }
}
