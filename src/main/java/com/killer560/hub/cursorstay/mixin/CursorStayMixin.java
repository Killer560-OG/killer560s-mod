package com.killer560.hub.cursorstay.mixin;

import com.killer560.hub.cursorstay.CursorStay;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** {@link CursorStay}: the spot the game frees the mouse at, so its own one call places the pointer and nothing jumps. */
@Mixin(MouseHandler.class)
public abstract class CursorStayMixin {

    @ModifyExpressionValue(method = "releaseMouse",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;getScreenWidth()I"))
    private int killer560smod$keepX(int width) {
        return CursorStay.width(width);
    }

    @ModifyExpressionValue(method = "releaseMouse",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;getScreenHeight()I"))
    private int killer560smod$keepY(int height) {
        return CursorStay.height(height);
    }
}
