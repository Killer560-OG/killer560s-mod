package com.killer560.hub.phonelink.mixin;

import com.killer560.hub.phonelink.PhoneView;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The frame is finished, GUI included: the phone's picture is taken. {@code render} has other parameters on 26.2, so none are named. */
@Mixin(GameRenderer.class)
public abstract class PhoneViewGameRendererMixin {

    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/render/GuiRenderer;endFrame()V", shift = At.Shift.AFTER))
    private void killer560smod$phoneView(CallbackInfo ci) {
        PhoneView.afterGui();
    }
}
