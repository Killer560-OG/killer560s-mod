package com.killer560.hub.tooltipscroll.mixin;

import com.killer560.hub.tooltipscroll.TooltipScrollFeature;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Tells Scrollable Tooltips that the chat hover being drawn is a shown item, so the wheel moves it even when it fits. */
@Mixin(GuiGraphicsExtractor.class)
public abstract class TooltipScrollChatHoverMixin {

    @ModifyExpressionValue(
            method = "componentHoverEffect(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Style;II)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/network/chat/HoverEvent$ShowText;value()Lnet/minecraft/network/chat/Component;"),
            require = 0
    )
    private Component killer560smod$markChatItem(Component text) {
        TooltipScrollFeature.onChatHover(text);
        return text;
    }
}
