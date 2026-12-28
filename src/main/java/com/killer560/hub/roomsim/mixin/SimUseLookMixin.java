package com.killer560.hub.roomsim.mixin;

import com.killer560.hub.roomsim.SimAbilities;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Takes the look a use packet arrives under (the last movement packet's) before vanilla snaps to the packet's own
 * rotation, because Hypixel traces the use's pairing ray along that heard look (util/RightClick), and counts his client's
 * ticks, by which a stored click ends. Each is entered on the network thread and again on the server thread; only the
 * second is read. Read-only.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class SimUseLookMixin {

    @Inject(method = "handleUseItem", at = @At("HEAD"))
    private void killer560smod$simHeardLook(ServerboundUseItemPacket packet, CallbackInfo ci) {
        ServerGamePacketListenerImpl self = (ServerGamePacketListenerImpl) (Object) this;
        if (self.player != null && self.player.level().getServer().isSameThread()) {
            SimAbilities.noteUseArrives(self.player);
        }
    }

    @Inject(method = "handleClientTickEnd", at = @At("HEAD"))
    private void killer560smod$simClientTickEnd(ServerboundClientTickEndPacket packet, CallbackInfo ci) {
        ServerGamePacketListenerImpl self = (ServerGamePacketListenerImpl) (Object) this;
        if (self.player != null && self.player.level().getServer().isSameThread()) {
            SimAbilities.noteTickEnd(self.player);
        }
    }
}
