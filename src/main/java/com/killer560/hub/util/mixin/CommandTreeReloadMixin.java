package com.killer560.hub.util.mixin;

import com.killer560.hub.util.CommandTreeReload;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps the server's command list so {@code CommandTreeRefresh} can replay it after a switch flips. */
@Mixin(ClientPacketListener.class)
public abstract class CommandTreeReloadMixin implements CommandTreeReload {

    @Unique
    private ClientboundCommandsPacket killer560smod$commands;

    @Shadow
    public abstract void handleCommands(ClientboundCommandsPacket packet);

    @Inject(method = "handleCommands", at = @At("HEAD"))
    private void killer560smod$keepCommands(ClientboundCommandsPacket packet, CallbackInfo ci) {
        killer560smod$commands = packet;
    }

    @Override
    public void killer560smod$reloadCommands() {
        if (killer560smod$commands != null) {
            handleCommands(killer560smod$commands);
        }
    }
}
