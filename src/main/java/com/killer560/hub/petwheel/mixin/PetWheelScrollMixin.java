package com.killer560.hub.petwheel.mixin;

import com.killer560.hub.petwheel.PetSummoner;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Pet Wheel hide mode: the wheel does not move the hotbar while the hidden Pets menu is open (see {@link PetSummoner#holdsInput}). */
@Mixin(MouseHandler.class)
public abstract class PetWheelScrollMixin {

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$petWheelHiddenScroll(long window, double xOffset, double yOffset, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (window == mc.getWindow().handle() && PetSummoner.holdsInput(mc)) {
            ci.cancel();
        }
    }
}
