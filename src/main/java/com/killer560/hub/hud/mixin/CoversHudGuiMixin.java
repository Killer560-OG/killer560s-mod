package com.killer560.hub.hud.mixin;

import com.killer560.hub.hud.CoversHud;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.client.gui.Gui;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

/** {@link CoversHud}: the whole HUD (vanilla and every Fabric layer), the saving icon, toasts and F3 are not drawn. */
@Mixin(Gui.class)
public abstract class CoversHudGuiMixin {

    @WrapWithCondition(method = "extractRenderState", at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Hud;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Hud;extractSavingIndicator(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V")})
    private boolean killer560smod$hud(@Coerce Object hud, @Coerce Object graphics, @Coerce Object delta) {
        return !CoversHud.active();
    }

    @WrapWithCondition(method = "extractRenderState", at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/toasts/ToastManager;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Hud;extractDebugOverlay(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V")})
    private boolean killer560smod$toasts(@Coerce Object owner, @Coerce Object graphics) {
        return !CoversHud.active();
    }
}
