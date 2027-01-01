package com.killer560.hub.mainmenu.mixin;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.mainmenu.MainMenuTheme;
import com.killer560.hub.mainmenu.MenuWidgets;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Bordered text fields on themed menus: the gray {@code widget/text_field(_highlighted)} 9-slice becomes a dark field
 * with a dim orange border, full orange while focused; text, hint and cursor stay vanilla. The border blit is reached
 * only when {@code isBordered()}, so unbordered boxes (chat input) never hit it.
 */
@Mixin(EditBox.class)
public abstract class MenuEditBoxMixin {

    @Shadow private int textColor;
    /** Vanilla's near-white was swapped for the theme's text color, to give back on a dark theme. */
    @Unique private boolean killer560smod$darkened;

    /** The hint is drawn by the one call that always casts a shadow; on a light field it must not. */
    @WrapOperation(method = "extractWidgetRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V"),
            require = 0)
    private void killer560smod$hintShadow(GuiGraphicsExtractor graphics, Font font, Component hint, int x, int y, int color,
            Operation<Void> original) {
        if (MenuStyle.LIGHT && MenuWidgets.active()) {
            graphics.text(font, hint, x, y, color, false);
        } else {
            original.call(graphics, font, hint, x, y, color);
        }
    }

    /** Vanilla reads shadow and color after the field is drawn: on a light field, no shadow and dark text. */
    @Unique
    private void killer560smod$readable(EditBox self) {
        self.setTextShadow(MenuStyle.TEXT_SHADOW);
        if (MenuStyle.LIGHT && textColor == EditBox.DEFAULT_TEXT_COLOR) {
            killer560smod$darkened = true;
        }
        if (killer560smod$darkened) {
            textColor = MenuStyle.LIGHT ? MenuStyle.TXT : EditBox.DEFAULT_TEXT_COLOR;
            killer560smod$darkened = MenuStyle.LIGHT;
        }
    }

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
                killer560smod$readable(self);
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
