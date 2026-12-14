package com.killer560.hub.missingenchants.mixin;

import com.killer560.hub.missingenchants.MissingEnchantsFeature;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Adds the Missing Enchants sections to a chat text hover: Hypixel's /show sends the item as show_text, which never reaches
 *  {@code Screen.getTooltipFromItem}. */
@Mixin(GuiGraphicsExtractor.class)
public abstract class MissingEnchantsChatHoverMixin {

    @ModifyExpressionValue(
            method = "componentHoverEffect(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Style;II)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/network/chat/HoverEvent$ShowText;value()Lnet/minecraft/network/chat/Component;"),
            require = 0
    )
    private Component killer560smod$missingHoverEnchants(Component text) {
        return MissingEnchantsFeature.appendHover(text);
    }
}
