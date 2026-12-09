package com.killer560.hub.autoclear;

import com.killer560.hub.autosecret.PartyLoopPlan;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.HitResult;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

/**
 * What other features ask the Dungeons Autopilot module (Auto Clear, Auto Secret, the Autopilot), set by
 * {@link AutoClearModule}. Owned by legacy, so a jar without the module reads the defaults: not running, nothing held.
 */
public final class ClearHooks {

    /** Auto Clear's fixed etherwarp ticks and walk margin; AutoClearFeature's constants are these. */
    public static final int ETHER_FIXED_TICKS = 5;
    public static final int WALK_MARGIN_TICKS = 1;

    public static volatile BooleanSupplier clearBusy = () -> false;
    public static volatile Runnable clearCancel = () -> { };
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
    /** Registers what must keep its place after the auto puzzles' tick (Defend Melee). */
    public static volatile Runnable lateRegister = () -> { };

    public static volatile BooleanSupplier partyLoopOn = () -> false;
    public static volatile Runnable partyLoopReset = () -> { };
    public static volatile Supplier<PartyLoopPlan.Member> partyLoopSelf = () -> null;
    public static volatile Consumer<PartyLoopPlan.Member> partyLoopOffer = m -> { };

    private ClearHooks() {
    }
}
