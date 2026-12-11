package com.killer560.hub.hud.mixin;

import com.killer560.hub.bosshealth.BossHealthFeature;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.world.BossEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Boss Health's "Hide Vanilla Boss Bar": skips the bar and the name of a boss bar the feature replaces. */
@Mixin(BossHealthOverlay.class)
public abstract class BossHealthOverlayHideMixin {

    @Unique
    private boolean killer560smod$hide;

    @WrapOperation(method = "extractRenderState",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/BossHealthOverlay;extractBar(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IILnet/minecraft/world/BossEvent;)V"))
    private void killer560smod$hideBar(BossHealthOverlay self, GuiGraphicsExtractor g, int x, int y, BossEvent event, Operation<Void> original) {
        killer560smod$hide = com.killer560.hub.modules.Modules.installed("bosshealth")
                && BossHealthFeature.hidesBar(event.getName().getString());
        if (!killer560smod$hide) {
            original.call(self, g, x, y, event);
        }
    }

    @WrapOperation(method = "extractRenderState",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V"))
    private void killer560smod$hideName(GuiGraphicsExtractor g, Font font, Component text, int x, int y, int color, Operation<Void> original) {
        if (!killer560smod$hide) {
            original.call(g, font, text, x, y, color);
        }
    }
}
