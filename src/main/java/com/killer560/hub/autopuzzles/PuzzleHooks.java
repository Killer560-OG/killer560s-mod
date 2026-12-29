package com.killer560.hub.autopuzzles;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** What other features ask the Auto Puzzles module, set by {@link AutoPuzzlesModule}; owned by legacy, defaults = not installed. */
public final class PuzzleHooks {

    /** The tag every click, use and map walk sent through AutoPuzzleUtil marks with. */
    public static final String GENERIC = "Puzzles";

    public static volatile BooleanSupplier working = () -> false;
    public static volatile Predicate<String> workingOn = p -> false;
    /** The auto that plays this puzzle room is switched on (the stored switches alone): its solver then works for it,
     *  whatever the solver's own card says. */
    public static volatile Predicate<String> autoPlays = room -> false;
    /** Auto Water Board warps between the levers (Etherwarp Reposition): the clicks made for its warps are then his to use. */
    public static volatile BooleanSupplier waterWarps = () -> false;
    /** Auto Water Board plays the board he is at and opens its chest itself: Secret Aura leaves that chest alone. */
    public static volatile BooleanSupplier waterChest = () -> false;
    /** Auto Boulder runs up to this chest for Secret Aura's click: no in-range wait before it. */
    public static volatile Predicate<BlockPos> awaitsChest = p -> false;
    public static volatile Supplier<String> what = () -> "";
    public static volatile Consumer<String> note = tag -> { };
    public static volatile Runnable boulderPosition = () -> { };
    public static volatile Consumer<ClientboundSoundPacket> beamsSound = p -> { };

    private PuzzleHooks() {
    }
}
