package com.killer560.hub.mainmenu.mixin;

import com.killer560.hub.mainmenu.MainMenuTheme;
import com.killer560.hub.mainmenu.MenuWidgets;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Widget tooltips on themed menus: the purple-framed {@code tooltip/background} + {@code tooltip/frame} sprites become a
 * warm near-black box with a 1px orange border, hooked at {@code TooltipRenderUtil.extractTooltipBackground}. Not themed:
 * custom {@code style} tooltips, anything with no screen open or on a container screen, and the chat screen
 * ({@link MenuWidgets#tooltipsActive()}).
 */
@Mixin(TooltipRenderUtil.class)
public abstract class MenuTooltipMixin {

    @Inject(method = "extractTooltipBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIIILnet/minecraft/resources/Identifier;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void killer560smod$themedTooltip(GuiGraphicsExtractor graphics, int x, int y, int width, int height,
                                                    Identifier style, CallbackInfo ci) {
        if (style != null || !MenuWidgets.tooltipsActive()) return;
        try {
            MenuWidgets.drawTooltip(graphics, x, y, width, height);
            ci.cancel();
        } catch (Throwable t) {
            MainMenuTheme.fail("tooltip", t);
        }
    }
}
