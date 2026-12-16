package com.killer560.hub.posmsg;

import com.killer560.hub.gui.tab.PosmsgTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.notify.ModOverlayMessage;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;

/** Posmsg chat-relayed waypoints and /posmsg. */
public final class PosmsgModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", PosmsgTab::new);
        ctx.config(PosmsgConfig::load);
        PosmsgFeature.register();
        command();
    }

    private static void command() {
        // Posmsg, a chat-relayed waypoint system: "/posmsg add" then the message, the center coordinate and the
        // radius creates a reusable custom waypoint and sends it at once; "send <name>" re-sends an existing
        // preset/custom entry by name (case-insensitive), honoring its own once-per-run toggle.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("posmsg")
                        .executes(context -> com.killer560.hub.util.ModChat.usage("Posmsg", "Usage: /posmsg add <message> <x> <y> <z> <radius>, /posmsg send <name>"))
                        .then(ClientCommands.literal("add")
                                .then(ClientCommands.argument("rest", StringArgumentType.greedyString())
                                        .executes(PosmsgModule::posmsgAdd)))
                        .then(ClientCommands.literal("send")
                                .then(ClientCommands.argument("name", StringArgumentType.greedyString())
                                        .executes(context -> {
                                            if (com.killer560.hub.util.SkyblockGate.blocksCommand()) return 0;
                                            String name = StringArgumentType.getString(context, "name");
                                            PosmsgEntry entry = PosmsgConfig.getInstance().byName(name);
                                            if (entry == null) {
                                                ModOverlayMessage.show("§c[Posmsg] No waypoint named \"" + name + "\".", 3000);
                                                return 0;
                                            }
                                            PosmsgFeature.send(entry);
                                            return 1;
                                        })))));
    }

    /** Parses {@code /posmsg add <message...> <x> <y> <z> <radius>}: the message can contain spaces, so the trailing
     *  4 tokens are the numbers and the rest is the message (Brigadier cannot express "greedy but not the last 4"). */
    private static int posmsgAdd(CommandContext<FabricClientCommandSource> context) {
        if (com.killer560.hub.util.SkyblockGate.blocksCommand()) return 0;
        String rest = StringArgumentType.getString(context, "rest").trim();
        String[] tokens = rest.split("\\s+");
        if (tokens.length < 5) {
            return com.killer560.hub.util.ModChat.usage("Posmsg", "Usage: /posmsg add <message> <x> <y> <z> <radius>");
        }
        try {
            double radius = Double.parseDouble(tokens[tokens.length - 1]);
            double z = Double.parseDouble(tokens[tokens.length - 2]);
            double y = Double.parseDouble(tokens[tokens.length - 3]);
            double x = Double.parseDouble(tokens[tokens.length - 4]);
            String message = String.join(" ", java.util.Arrays.copyOfRange(tokens, 0, tokens.length - 4));
            if (message.isBlank()) {
                return com.killer560.hub.util.ModChat.usage("Posmsg", "Usage: /posmsg add <message> <x> <y> <z> <radius>");
            }
            PosmsgFeature.addAndSend(message, x, y, z, radius);
            ModOverlayMessage.show("[Posmsg] Added and sent \"" + message + "\"", 3000);
            return 1;
        } catch (NumberFormatException e) {
            ModOverlayMessage.show("§c[Posmsg] The last 4 words must be numbers: x y z radius", 4000);
            return 0;
        }
    }
}
