package com.killer560.hub.etherwarp;

import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Etherwarp waypoints and the /ew command, registered at its old place in the boot (ModBoot). */
public final class EtherwarpModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        com.killer560.hub.etherwarp.EtherwarpFeature.register();
        // "/ew waypoint add|remove|undo|redo|clear": remove deletes the closest, undo undoes the last.
        net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("ew")
                        .executes(context -> com.killer560.hub.util.ModChat.usage("Etherwarp", "Usage: /ew waypoint add [name], /ew delete [number], /ew clear, /ew undo, /ew redo"))
                        .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("waypoint")
                                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("add")
                                        .executes(context -> ewAdd(null))
                                        .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument("name", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                                                .executes(context -> ewAdd(
                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(context, "name")))))
                                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("remove").executes(context -> {
                                    com.killer560.hub.notify.ModOverlayMessage.show(com.killer560.hub.etherwarp.EtherwarpFeature.removeClosest(), 3000);
                                    return 1;
                                }))
                                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("undo")
                                        .executes(context -> com.killer560.hub.etherwarp.EtherwarpFeature.undo() ? 1 : 0))
                                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("redo")
                                        .executes(context -> com.killer560.hub.etherwarp.EtherwarpFeature.redo() ? 1 : 0))
                                // clearCurrentRoom() clears only the room the player is in and says how many.
                                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("clear")
                                        .executes(context -> com.killer560.hub.etherwarp.EtherwarpFeature.clearCurrentRoom() ? 1 : 0)))
                        // /ew delete and /ew remove work as in AP3 (no number = the one you clearly stand on). One history
                        // covers every add, delete and clear, so all are undoable (EtherwarpWaypointsStore).
                        .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("clear")
                                .executes(context -> com.killer560.hub.etherwarp.EtherwarpFeature.clearCurrentRoom() ? 1 : 0))
                        .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("undo")
                                .executes(context -> com.killer560.hub.etherwarp.EtherwarpFeature.undo() ? 1 : 0))
                        .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("redo")
                                .executes(context -> com.killer560.hub.etherwarp.EtherwarpFeature.redo() ? 1 : 0))
                        .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("import")
                                .executes(context -> {
                                    com.killer560.hub.etherwarp.EtherwarpFeature.importOdin(
                                            net.minecraft.client.Minecraft.getInstance().keyboardHandler.getClipboard());
                                    return 1;
                                })
                                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument("file", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                                        .executes(context -> {
                                            com.killer560.hub.etherwarp.EtherwarpFeature.importOdin(
                                                    com.mojang.brigadier.arguments.StringArgumentType.getString(context, "file"));
                                            return 1;
                                        })))
                        .then(ewDeleteBranch("delete"))
                        .then(ewDeleteBranch("remove"))));
    }

    /** {@code /ew waypoint add [name]}. A waypoint that was added shows itself; one that was not says why. */
    private static int ewAdd(String name) {
        if (com.killer560.hub.util.SkyblockGate.blocksCommand()) return 0;
        String said = com.killer560.hub.etherwarp.EtherwarpFeature.addAtFeet(name);
        if (!said.startsWith("\u00a7c")) return 1;
        com.killer560.hub.notify.ModOverlayMessage.show(said, 3000);
        return 0;
    }

    /** {@code /ew delete|remove [n]}, the shape of {@code Ap3Commands.deleteBranch}: no number deletes the waypoint
     *  you clearly stand nearest, {@code n} deletes waypoint #n of the room you stand in. */
    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource> ewDeleteBranch(String word) {
        return net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal(word)
                .executes(context -> com.killer560.hub.etherwarp.EtherwarpFeature.deleteNearest() ? 1 : 0)
                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument("n", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1))
                        .executes(context -> com.killer560.hub.etherwarp.EtherwarpFeature.deleteNumber(
                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "n")) ? 1 : 0));
    }

}
