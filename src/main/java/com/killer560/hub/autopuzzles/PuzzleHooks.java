package com.killer560.hub.autopuzzles;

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
    public static volatile Supplier<String> what = () -> "";
    public static volatile Consumer<String> note = tag -> { };
    public static volatile Consumer<String> simFailed = room -> { };
    public static volatile Runnable boulderPosition = () -> { };
    public static volatile Consumer<ClientboundSoundPacket> beamsSound = p -> { };

    private PuzzleHooks() {
    }
}
