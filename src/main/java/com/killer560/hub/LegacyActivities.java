package com.killer560.hub;

import com.killer560.hub.modules.Activities;

import java.util.function.BooleanSupplier;

/**
 * The features' running states under the ids other code asks {@link Activities} for. Every answer is a lambda, so no
 * feature class loads here. A feature that becomes a module takes its line with it (as {@code ctx.activity}).
 */
final class LegacyActivities {

    private LegacyActivities() {
    }

    static void install() {
        Activities.register("ap3", () -> com.killer560.hub.ap3.Ap3Executor.isRunning(),
                () -> com.killer560.hub.ap3.Ap3Executor.isDriving(), () -> "AP3",
                why -> com.killer560.hub.ap3.Ap3Executor.stop(why));
        Activities.register("autoroutes", () -> com.killer560.hub.autoroutes.RouteExecutor.isRunning(),
                () -> com.killer560.hub.autoroutes.RouteExecutor.isDriving(), () -> "Auto Routes",
                why -> com.killer560.hub.autoroutes.RouteExecutor.stop(why));
        quiet("autoroutes.rotation", () -> com.killer560.hub.autoroutes.RouteRotation.isActive());
        quiet("autoroutes.mimic", () -> com.killer560.hub.autoroutes.MimicKiller.isBusy());
        Activities.register("autoclear", () -> com.killer560.hub.autoclear.ClearHooks.clearBusy.getAsBoolean(),
                why -> com.killer560.hub.autoclear.ClearHooks.clearCancel.run());
        Activities.register("autosecret", () -> com.killer560.hub.autoclear.ClearHooks.secretRunning.getAsBoolean(),
                why -> com.killer560.hub.autoclear.ClearHooks.secretStop.accept(why));
        Activities.register("mapwarps", () -> com.killer560.hub.livemap.autoclear.ClearExecutor.isBusy(),
                why -> com.killer560.hub.livemap.autoclear.ClearExecutor.cancel());
        quiet("blinkcharge", () -> com.killer560.hub.blink.BlinkCharge.isActive());
        Activities.register("shortwalk", () -> com.killer560.hub.pathfinding.ShortWalk.isActive(),
                () -> com.killer560.hub.pathfinding.ShortWalk.isDriving(), () -> "Short Walk",
                why -> com.killer560.hub.pathfinding.ShortWalk.stop(why));
        quiet("bazaarflip", () -> com.killer560.hub.bazaarflip.BazaarFlipFeature.isRunning());
        quiet("autosell", () -> com.killer560.hub.autosell.AutoSellFeature.isRunning());
        Activities.register("storagescan", () -> com.killer560.hub.storagesearch.StorageScanAll.isRunning(),
                why -> com.killer560.hub.storagesearch.StorageScanAll.stop(why));
        Activities.register("loadoutswap", () -> com.killer560.hub.loadoutkeybinds.LoadoutSwapper.isBusy(),
                why -> com.killer560.hub.loadoutkeybinds.LoadoutSwapper.cancel(net.minecraft.client.Minecraft.getInstance()));
        quiet("maskswap", () -> com.killer560.hub.maskinvincibility.MaskSwapper.isBusy());
        quiet("leap", () -> com.killer560.hub.fastleap.LeapManager.isBusy());

        // Any auto puzzle, then each one by itself.
        BooleanSupplier puzzles = () -> com.killer560.hub.autopuzzles.PuzzleHooks.working.getAsBoolean();
        Activities.register("autopuzzles", puzzles, puzzles,
                () -> com.killer560.hub.autopuzzles.PuzzleHooks.what.get(), why -> { });
        for (String puzzle : new String[] {"Beams", "Blaze", "Boulder", "IceFill", "IcePath", "Quiz", "TeleportMaze",
                "TicTacToe", "Water", "Weirdos"}) {
            quiet("autopuzzles." + puzzle.toLowerCase(java.util.Locale.ROOT),
                    () -> com.killer560.hub.autopuzzles.PuzzleHooks.workingOn.test(puzzle));
        }
    }

    /** One whose stop is its own business (a macro's stop keys, or nothing to stop). */
    private static void quiet(String id, BooleanSupplier busy) {
        Activities.register(id, busy, why -> { });
    }
}
