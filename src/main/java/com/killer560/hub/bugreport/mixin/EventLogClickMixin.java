package com.killer560.hub.bugreport.mixin;

import com.killer560.hub.bugreport.EventLog;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The event recorder sees a click before anything can cancel it: the low priority puts it first at HEAD. */
@Mixin(value = Minecraft.class, priority = 1)
public abstract class EventLogClickMixin {

    @Inject(method = "startUseItem", at = @At("HEAD"), require = 0)
    private void killer560smod$eventLogUse(CallbackInfo ci) {
        EventLog.onClick((Minecraft) (Object) this);
    }

    @Inject(method = "startAttack", at = @At("HEAD"), require = 0)
    private void killer560smod$eventLogAttack(CallbackInfoReturnable<Boolean> cir) {
        EventLog.onClick((Minecraft) (Object) this);
    }
}
