package com.killer560.hub.roomsim;

import com.killer560.hub.util.ModChat;

import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Relative;

import java.util.Set;

/**
 * {@code /center}: a server teleport to the middle of the block the player stands on, camera unchanged.
 */
public final class SimCenterCommand {

    private SimCenterCommand() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
                dispatcher.register(ClientCommands.literal("center").executes(ctx -> {
                    Minecraft client = Minecraft.getInstance();
                    if (!SimState.canAct(client) || client.player == null || client.getSingleplayerServer() == null) {
                        ModChat.send("Sim", ModChat.text("/center only works in the sim."));
                        return 1;
                    }
                    ServerPlayer sp = client.getSingleplayerServer().getPlayerList().getPlayer(client.player.getUUID());
                    if (sp == null) {
                        ModChat.send("Sim", ModChat.text("No server player to move."));
                        return 1;
                    }
                    double feetY = sp.getY();
                    BlockPos under = BlockPos.containing(sp.getX(), feetY - 0.01, sp.getZ());
                    double x = under.getX() + 0.5;
                    double z = under.getZ() + 0.5;
                    // Relative rotation of zero keeps the player's camera.
                    sp.teleportTo((ServerLevel) sp.level(), x, feetY, z, Set.of(Relative.Y_ROT, Relative.X_ROT), 0f, 0f, false);
                    ModChat.send("Sim", ModChat.text("Centered on "), ModChat.value(under.toShortString()));
                    return 1;
                })));
    }
}
