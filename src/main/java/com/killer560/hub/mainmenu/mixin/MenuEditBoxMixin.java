package com.killer560.hub.mainmenu.mixin;

import com.killer560.hub.mainmenu.MainMenuTheme;
import com.killer560.hub.mainmenu.MenuWidgets;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.resources.Identifier;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Bordered text fields on themed menus: the gray {@code widget/text_field(_highlighted)} 9-slice becomes a dark field
 * with a dim orange border, full orange while focused; text, hint and cursor stay vanilla. The border blit is reached
 * only when {@code isBordered()}, so unbordered boxes (chat input) never hit it.
 */
@Mixin(EditBox.class)
public abstract class MenuEditBoxMixin {

    @WrapOperation(method = "extractWidgetRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V"),
            require = 0)
    private void killer560smod$themedTextField(GuiGraphicsExtractor graphics, RenderPipeline pipeline, Identifier sprite,
                                               int x, int y, int width, int height,
            Operation<Void> original) {
        if (MenuWidgets.active()) {
            try {
                EditBox self = (EditBox) (Object) this;
                MenuWidgets.drawTextField(graphics, x, y, width, height, self.isActive(), self.isFocused());
                return;
            } catch (Throwable t) {
                MainMenuTheme.fail("text field", t);
            }
        }
        original.call(graphics, pipeline, sprite, x, y, width, height);
    }

    /** 26.3: the same call with RenderPipeline at its 26.3 path (Redirect takes one @At). */
    @WrapOperation(method = "extractWidgetRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V"),
            require = 0)
    private void killer560smod$themedTextField263(GuiGraphicsExtractor graphics, RenderPipeline pipeline, Identifier sprite,
                                               int x, int y, int width, int height,
            Operation<Void> original) {
        killer560smod$themedTextField(graphics, pipeline, sprite, x, y, width, height, original);
    }
}
