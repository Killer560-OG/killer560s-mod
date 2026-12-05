package com.killer560.hub.scoreboard.mixin;

import com.killer560.hub.scoreboard.ScoreboardBlur;
import net.minecraft.client.gui.render.GuiRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Custom Scoreboard background blur: the head of {@code GuiRenderer#draw} is the last point where the main target only holds the world and no render pass is active,
 * so {@link ScoreboardBlur#copyIfNeeded} copies it there (only on frames that queued a blur). 26.2/26.3 have a no-argument {@code private void draw()} and 26.1.2 had
 * {@code draw(GpuBufferSlice)V}: both descriptors are listed. {@code require = 0}: if this stops applying, {@link ScoreboardBlur} notices the copy never ran and disables itself.
 */
@Mixin(GuiRenderer.class)
public abstract class CustomScoreboardBlurMixin {

    @Inject(method = {"draw(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V", "draw()V"}, at = @At("HEAD"), require = 0)
    private void killer560smod$copyForScoreboardBlur(CallbackInfo ci) {
        ScoreboardBlur.copyIfNeeded();
    }
}
