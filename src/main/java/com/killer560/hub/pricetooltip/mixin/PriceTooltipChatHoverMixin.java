package com.killer560.hub.pricetooltip.mixin;

import com.killer560.hub.pricetooltip.ChatHoverTooltip;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Price Tooltip lines on an item shown in chat (a show_text hover, which never reaches {@code Screen.getTooltipFromItem}). */
@Mixin(GuiGraphicsExtractor.class)
public abstract class PriceTooltipChatHoverMixin {

    @ModifyExpressionValue(
            method = "componentHoverEffect(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Style;II)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/network/chat/HoverEvent$ShowText;value()Lnet/minecraft/network/chat/Component;"),
            require = 0
    )
    private Component killer560smod$priceChatHover(Component text) {
        return ChatHoverTooltip.append(text);
    }
}
