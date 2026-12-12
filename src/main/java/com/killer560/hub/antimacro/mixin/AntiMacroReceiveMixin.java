package com.killer560.hub.antimacro.mixin;

import com.killer560.hub.antimacro.AntiMacroCheck;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.world.entity.PositionMoveRotation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Read-only taps on the server's position and held-slot packets for {@link AntiMacroCheck}; a throw is swallowed. */
@Mixin(ClientPacketListener.class)
public abstract class AntiMacroReceiveMixin {

    private static final String SAME_THREAD =
            "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V";

    @Inject(method = "handleMovePlayer", at = @At(value = "INVOKE", target = SAME_THREAD, shift = At.Shift.AFTER), require = 0)
    private void killer560smod$antiMacroMove(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        try {
            LocalPlayer player = Minecraft.getInstance().player;
            if (player == null || packet == null || packet.change() == null) return;
            PositionMoveRotation to = PositionMoveRotation.calculateAbsolute(
                    PositionMoveRotation.of(player), packet.change(), packet.relatives());
            AntiMacroCheck.onServerPosition(to.position().x - player.getX(), to.position().y - player.getY(),
                    to.position().z - player.getZ(), net.minecraft.util.Mth.wrapDegrees(to.yRot() - player.getYRot()),
                    to.xRot() - player.getXRot());
        } catch (RuntimeException ignored) {
            // an alert fault never touches the game
        }
    }

    @Inject(method = "handleSetHeldSlot", at = @At(value = "INVOKE", target = SAME_THREAD, shift = At.Shift.AFTER), require = 0)
    private void killer560smod$antiMacroSlot(ClientboundSetHeldSlotPacket packet, CallbackInfo ci) {
        try {
            LocalPlayer player = Minecraft.getInstance().player;
            if (player != null) AntiMacroCheck.onServerHeldSlot(packet.slot() == player.getInventory().getSelectedSlot());
        } catch (RuntimeException ignored) {
            // an alert fault never touches the game
        }
    }
}
