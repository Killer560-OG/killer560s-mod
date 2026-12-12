package com.killer560.hub.antimacro.mixin;

import com.killer560.hub.antimacro.AntiMacroCheck;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Notes each item use leaving the client: the teleport that answers it is expected, not a macro check. */
@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class AntiMacroSendMixin {

    @Inject(method = "send", at = @At("HEAD"), require = 0)
    private void killer560smod$antiMacroUse(Packet<?> packet, CallbackInfo ci) {
        if (packet instanceof ServerboundUseItemPacket) AntiMacroCheck.onOwnUse();
    }
}
