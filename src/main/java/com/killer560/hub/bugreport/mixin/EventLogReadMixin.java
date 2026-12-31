package com.killer560.hub.bugreport.mixin;

import com.killer560.hub.bugreport.EventLog;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Who asks an outgoing attack or interact for its entity: whatever cancels one by its target is the last to ask. */
@Mixin({ServerboundInteractPacket.class, ServerboundAttackPacket.class})
public abstract class EventLogReadMixin {

    @Inject(method = "entityId", at = @At("HEAD"), require = 0)
    private void killer560smod$eventLogRead(CallbackInfoReturnable<Integer> cir) {
        EventLog.onRead(this);
    }
}
