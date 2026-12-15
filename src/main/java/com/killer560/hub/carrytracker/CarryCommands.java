package com.killer560.hub.carrytracker;

import com.killer560.hub.compat.McCompat;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;

/** {@code /carry}: opens the Carry Tracker menu. */
public final class CarryCommands {

    private CarryCommands() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("carry").executes(c -> {
                    Minecraft client = Minecraft.getInstance();
                    // Deferred: the chat screen closing after the command would replace this screen on the same tick.
                    client.execute(() -> McCompat.setScreen(client, new CarryScreen(null)));
                    return 1;
                })));
    }
}
