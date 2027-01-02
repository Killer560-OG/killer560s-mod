package com.killer560.hub.autoclear;

import com.killer560.hub.autosecret.PartyLoopPlan;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.HitResult;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

/**
 * What other features ask the Dungeons Autopilot module (Auto Clear, Auto Secret, the Autopilot), set by
 * {@link AutoClearModule}. Owned by legacy, so a jar without the module reads the defaults: not running, nothing held.
 */
public final class ClearHooks {

    /** Ticks in hand on top of a trip's price where coming late costs a whole wait (and Auto Blaze's bound on a walk), and
     *  Auto Clear's walk margin; AutoClearFeature's constants are these. */
    public static final int ETHER_FIXED_TICKS = 5;
    public static final int WALK_MARGIN_TICKS = 1;

    public static volatile BooleanSupplier clearBusy = () -> false;
    public static volatile Runnable clearCancel = () -> { };
    /** A cast, hop or click that must not go crouched may be next: a kept sneak is let go. */
    public static volatile BooleanSupplier standDue = () -> false;
    /** Auto Clear's use now going is a Wither Impact sent with the sneak left down. */
    public static volatile BooleanSupplier castsCrouched = () -> false;
    public static volatile BooleanSupplier secretRunning = () -> false;
    public static volatile Consumer<String> secretStop = why -> { };
    public static volatile Supplier<String> status = () -> "not installed";
    public static volatile BooleanSupplier autopilotOn = () -> false;
    public static volatile IntSupplier takeOldBind = null;
    public static volatile BooleanSupplier holdsSecretClicks = () -> false;
    public static volatile ToIntFunction<Minecraft> hisUseClicksQueued = c -> 0;
    public static volatile Consumer<BlockPos> noteStand = p -> { };
    public static volatile Runnable onServerPosition = () -> { };
    public static volatile Function<Minecraft, HitResult> heldUsePick = c -> null;
    public static volatile BooleanSupplier gapAway = () -> false;
    /** Water Board has only its last wait and its chest left: true when he goes elsewhere meanwhile, once the given runnable let him go. */
    public static volatile Predicate<Runnable> leaveForChest = letGo -> false;
    /** Something else is done with a puzzle's waits (Leave Rooms Early): the puzzle moves the quickest way. */
    public static volatile BooleanSupplier waitsSpent = () -> false;
    /** Registers what must keep its place after the auto puzzles' tick (Defend Melee). */
    public static volatile Runnable lateRegister = () -> { };

    public static volatile BooleanSupplier partyLoopOn = () -> false;
    public static volatile Runnable partyLoopReset = () -> { };
    public static volatile Supplier<PartyLoopPlan.Member> partyLoopSelf = () -> null;
    public static volatile Consumer<PartyLoopPlan.Member> partyLoopOffer = m -> { };

    /** Whether the dungeon run has started: Wither Doors' answer, else the same signals minus Mort's line. */
    public static boolean runStarted() {
        if (com.killer560.hub.modules.Modules.installed("witherdoors")) {
            return com.killer560.hub.witherdoors.WitherDoorsFeature.runStarted();
        }
        if (com.killer560.hub.dungeon.SimHooks.isActive()) {
            return com.killer560.hub.dungeon.SimHooks.runStarted() || !com.killer560.hub.dungeon.SimHooks.isGeneratedFloor();
        }
        return com.killer560.hub.secrets.DungeonRun.resumed() || com.killer560.hub.livemap.LiveMapReads.mapItemCalibrated();
    }

    private ClearHooks() {
    }
}
