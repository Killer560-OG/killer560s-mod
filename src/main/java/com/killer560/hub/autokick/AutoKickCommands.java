package com.killer560.hub.autokick;

import com.killer560.hub.profileviewer.api.ProfileViewerApi;
import com.killer560.hub.util.ModChat;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;

/**
 * {@code /autokick populate [player]}: fills the per-floor times from his own (bare) or another player's public dungeon
 * times, see {@link AutoKickApi}. It never touches the master toggle.
 */
public final class AutoKickCommands {

    private AutoKickCommands() {
    }

    /** Call once from {@code Killer560ModClient#onInitializeClient}, alongside {@code AutoKickFeature.register()}. */
    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("autokick")
                        .then(ClientCommands.literal("populate")
                                .executes(context -> populate(""))
                                .then(ClientCommands.argument("player", StringArgumentType.greedyString())
                                        .executes(context -> populate(StringArgumentType.getString(context, "player")))))));
    }

    private static int populate(String player) {
        String trimmed = player == null ? "" : player.trim();
        ModChat.send("Auto Kick", ModChat.text("Looking up "),
                ModChat.value(trimmed.isEmpty() ? "your" : trimmed + "'s"),
                ModChat.text(" dungeon clear times..."));
        AutoKickApi.populate(trimmed).whenComplete((result, error) ->
                Minecraft.getInstance().execute(() -> {
                    if (error != null) {
                        ModChat.send("Auto Kick", ModChat.bad(ProfileViewerApi.messageFor(error)));
                        return;
                    }
                    ModChat.send("Auto Kick",
                            ModChat.value(result.playerName()), ModChat.text(": set "),
                            ModChat.value(String.valueOf(result.floorsSet())),
                            ModChat.text(" floor time(s) from their S+ personal bests. "),
                            ModChat.dim(result.floorsNoData() + " floor(s) had no S+ time and were left as they were."));
                }));
        return 1;
    }
}
