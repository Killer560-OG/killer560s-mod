package com.killer560.hub.util.mixin;

import com.killer560.hub.util.TitleWrap;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Draws the mod's long titles and subtitles on several lines ({@link TitleWrap}). */
@Mixin(Hud.class)
public abstract class TitleWrapMixin {

    @WrapOperation(method = "extractTitle", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;textWithBackdrop(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIII)V"))
    private void killer560smod$wrapTitle(GuiGraphicsExtractor g, Font font, Component text, int x, int y, int width,
            int color, Operation<Void> original) {
        if (!TitleWrap.draw(g, font, text, color)) {
            original.call(g, font, text, x, y, width, color);
        }
    }
}
