package com.killer560.hub.mainmenu.mixin;

import com.killer560.hub.mainmenu.MainMenuTheme;
import com.killer560.hub.mainmenu.MenuWidgets;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.tabs.MenuTabBar;
import net.minecraft.resources.Identifier;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The two header-separator strips TabNavigationBar draws left of the first tab and right of the last tab become a
 * single border-colored line that lines up with the themed unselected tabs' bottom edge (MenuTabButtonMixin), so the
 * tab row reads as one continuous themed strip with the selected tab "open" into the content.
 *
 * <p>{@code MenuTabBar.extractWidgetRenderState} has exactly two {@code blit} calls, both of Screen.HEADER_SEPARATOR
 * (height 2); the tab buttons are drawn after them.
 *
 * <p>One copy per Minecraft version (a {@code @Mixin} target cannot come from the compat facade); a change to one
 * belongs in the other, since {@code defaultRequire: 0} makes a stale copy fail silently.
 */
@Mixin(MenuTabBar.class)
public abstract class MenuTabNavigationBarMixin {

    @WrapOperation(method = "extractWidgetRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blit(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIFFIIII)V"),
            require = 0)
    private void killer560smod$themedTabSeparator(GuiGraphicsExtractor graphics, RenderPipeline pipeline, Identifier texture,
                                                  int x, int y, float u, float v, int width, int height,
                                                  int textureWidth, int textureHeight,
            Operation<Void> original) {
        if (MenuWidgets.active()) {
            try {
                MenuWidgets.drawTabSeparator(graphics, x, y, width, height);
                return;
            } catch (Throwable t) {
                MainMenuTheme.fail("tab separator", t);
            }
        }
        original.call(graphics, pipeline, texture, x, y, u, v, width, height, textureWidth, textureHeight);
    }
}
