package com.killer560.hub.pathfinding;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/** What the movement library asks features it cannot name; set by FeatureMovementHooks and the Blink module (docs/MODULES.md, "Movement library"). */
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
    /** Inventory Walk: clicks it holds back this tick, and whether a server position is its expected resync (from, to). */
    public static IntSupplier invWalkHeld = () -> 0;
    public static BiPredicate<Vec3, Vec3> invWalkResync = (from, to) -> false;
    /** Secret Aura's click has this tick: his own right click waits. */
    public static BooleanSupplier auraHoldsUse = () -> false;
    /** Left Click Secrets takes this left click / holds the attack while its key is down (leftDown). */
    public static Predicate<Minecraft> leftClickSecret = client -> false;
    public static BiPredicate<Minecraft, Boolean> leftClickSecretHeld = (client, leftDown) -> false;
    /** The Interactive Map's trip runner holds his sneak; it learns the menu stood him up. */
    public static BooleanSupplier sneakIsOurs = () -> false;
    public static Runnable menuStoodUp = () -> {
    };
    /** Vanilla's right click (Minecraft.startUseItem), through Left Click Etherwarp's invoker. */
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

    /** AP3's state as the other features read it; set by the AP3 module, all false or NaN without it. */
    public static Ap3Reads ap3 = new Ap3Reads() {
    };

    public interface Ap3Reads {
        /** Freeze State holds the character. */
        default boolean frozen() {
            return false;
        }

        /** Freeze State or a running AP3 session owns the movement. */
        default boolean owns() {
            return false;
        }

        /** AP3 drives the keys, or holds them overridden. */
        default boolean driving() {
            return false;
        }

        /** AP3 holds his hand for an armed act this tick. */
        default boolean holdsHand() {
            return false;
        }

        /** Freeze State's free camera. */
        default float freezeYaw() {
            return Float.NaN;
        }

        default float freezePitch() {
            return Float.NaN;
        }

        /** The view AP3 keeps while a walk or align turns the real body. */
        default float walkYaw() {
            return Float.NaN;
        }

        default float walkPitch() {
            return Float.NaN;
        }

        /** The running route leans on this standing block. */
        default boolean keeps(Level level, BlockPos pos) {
            return false;
        }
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
