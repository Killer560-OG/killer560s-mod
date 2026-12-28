package com.killer560.hub.phonelink.mixin;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.phonelink.PhoneCursor;
import com.killer560.hub.phonelink.PhoneInput;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The phone's mouse. Its movement goes into the game's own collected movement, which the game then turns into a look or a drag. While the
 * window is behind another one the game is told it has the mouse without the PC's cursor being caught or moved; that is made up for as
 * soon as the window is in front again.
 */
@Mixin(value = MouseHandler.class, priority = 2000)
public abstract class PhoneMouseMixin implements PhoneCursor {

    @Shadow @Final private Minecraft minecraft;
    @Shadow private double xpos;
    @Shadow private double ypos;
    @Shadow private double accumulatedDX;
    @Shadow private double accumulatedDY;
    @Shadow private boolean mouseGrabbed;

    @Shadow public abstract void grabMouse();

    /** Grabbed for the game only: the PC's cursor is free. */
    @Unique private boolean killer560smod$loose;

    @Override
    public void killer560smod$cursorTo(double x, double y) {
        accumulatedDX += x - xpos;
        accumulatedDY += y - ypos;
        xpos = x;
        ypos = y;
    }

    @Inject(method = "onButton", at = @At("HEAD"), cancellable = true)
    private void killer560smod$phoneButton(long window, MouseButtonInfo info, int action, CallbackInfo ci) {
        if (PhoneInput.watched() && PhoneInput.onRaw(-1 - McInput.button(info), action)) ci.cancel();
    }

    @Inject(method = "handleAccumulatedMovement", at = @At("HEAD"))
    private void killer560smod$phoneLook(CallbackInfo ci) {
        if (killer560smod$loose && minecraft.isWindowActive()) {
            killer560smod$loose = false;
            mouseGrabbed = false;
            if (McCompat.screen(minecraft) == null) grabMouse();
        }
        if (!PhoneInput.playing()) return;
        double[] look = PhoneInput.takeLook();
        if (look != null && mouseGrabbed) {
            accumulatedDX += look[0];
            accumulatedDY += look[1];
        }
    }

    @WrapOperation(method = "handleAccumulatedMovement", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;isWindowActive()Z"))
    private boolean killer560smod$phoneActive(Minecraft mc, Operation<Boolean> original) {
        return original.call(mc) || PhoneInput.playing();
    }

    @Inject(method = "grabMouse", at = @At("HEAD"), cancellable = true)
    private void killer560smod$grabLoose(CallbackInfo ci) {
        if (mouseGrabbed || minecraft.isWindowActive() || !PhoneInput.playing()) return;
        ci.cancel();
        killer560smod$loose = true;
        mouseGrabbed = true;
        killer560smod$center();
        McCompat.setScreen(minecraft, null);
    }

    @Inject(method = "releaseMouse", at = @At("HEAD"), cancellable = true)
    private void killer560smod$releaseLoose(CallbackInfo ci) {
        if (!mouseGrabbed || !killer560smod$loose) return;
        ci.cancel();
        killer560smod$loose = false;
        mouseGrabbed = false;
        killer560smod$center();
    }

    @Unique
    private void killer560smod$center() {
        xpos = minecraft.getWindow().getScreenWidth() / 2.0;
        ypos = minecraft.getWindow().getScreenHeight() / 2.0;
    }
}
