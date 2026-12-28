package com.killer560.hub.phonelink.mixin;

import com.killer560.hub.phonelink.PhoneInput;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A game played from the phone does not pause because its window is behind another one, and a shift-click is one everywhere. */
@Mixin(Minecraft.class)
public abstract class PhoneFocusMixin {

    @WrapOperation(method = "pauseIfInactive", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;isFocused()Z"))
    private boolean killer560smod$phoneKeepsGoing(Window window, Operation<Boolean> original) {
        return original.call(window) || PhoneInput.watched();
    }

    @ModifyReturnValue(method = "hasShiftDown", at = @At("RETURN"))
    private boolean killer560smod$phoneShift(boolean down) {
        return down || PhoneInput.shiftHeld();
    }
}
