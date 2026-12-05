package com.killer560.hub.lagdisplay.mixin;

import com.killer560.hub.lagdisplay.FrameStats;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * World vs GUI/HUD time in both halves of a 26.x frame, for {@link FrameStats}: {@code extract} calls the level
 * extraction then the GUI's, {@code render} calls {@code renderLevel} and {@code GuiRenderer.render}. Each pair lists
 * every version's target (names and signatures differ on 26.1.2, 26.2 and 26.3); one matches.
 */
@Mixin(GameRenderer.class)
public abstract class FrameStatsGameRendererMixin {

    @Inject(method = "extract(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At("HEAD"), require = 0)
    private void killer560smod$extractBegin(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.begin(FrameStats.EXTRACT);
        }
    }

    @Inject(method = "extract(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At("RETURN"), require = 0)
    private void killer560smod$extractEnd(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.end(FrameStats.EXTRACT);
        }
    }

    @Inject(method = "extract(Lnet/minecraft/client/DeltaTracker;Z)V", at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;extractLevel(Lnet/minecraft/client/DeltaTracker;Lnet/minecraft/client/Camera;F)V"),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/extract/LevelExtractor;extract(Lnet/minecraft/client/DeltaTracker;Lnet/minecraft/client/Camera;F)V")},
            require = 0)
    private void killer560smod$extractLevelBegin(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.begin(FrameStats.EXTRACT_LEVEL);
        }
    }

    @Inject(method = "extract(Lnet/minecraft/client/DeltaTracker;Z)V", at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;extractLevel(Lnet/minecraft/client/DeltaTracker;Lnet/minecraft/client/Camera;F)V",
                    shift = At.Shift.AFTER),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/extract/LevelExtractor;extract(Lnet/minecraft/client/DeltaTracker;Lnet/minecraft/client/Camera;F)V",
                    shift = At.Shift.AFTER)},
            require = 0)
    private void killer560smod$extractLevelEnd(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.end(FrameStats.EXTRACT_LEVEL);
        }
    }

    @Inject(method = "extract(Lnet/minecraft/client/DeltaTracker;Z)V", at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;extractGui(Lnet/minecraft/client/DeltaTracker;ZZ)V"),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Gui;extractRenderState(Lnet/minecraft/client/DeltaTracker;ZZ)V")},
            require = 0)
    private void killer560smod$extractGuiBegin(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.begin(FrameStats.EXTRACT_GUI);
        }
    }

    @Inject(method = "extract(Lnet/minecraft/client/DeltaTracker;Z)V", at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;extractGui(Lnet/minecraft/client/DeltaTracker;ZZ)V",
                    shift = At.Shift.AFTER),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Gui;extractRenderState(Lnet/minecraft/client/DeltaTracker;ZZ)V",
                    shift = At.Shift.AFTER)},
            require = 0)
    private void killer560smod$extractGuiEnd(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.end(FrameStats.EXTRACT_GUI);
        }
    }

    @Inject(method = {"render(Lnet/minecraft/client/DeltaTracker;Z)V", "render()V"}, at = @At("HEAD"), require = 0)
    private void killer560smod$renderBegin(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.begin(FrameStats.RENDER);
        }
    }

    @Inject(method = {"render(Lnet/minecraft/client/DeltaTracker;Z)V", "render()V"}, at = @At("RETURN"), require = 0)
    private void killer560smod$renderEnd(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.end(FrameStats.RENDER);
        }
    }

    @Inject(method = {"render(Lnet/minecraft/client/DeltaTracker;Z)V", "render()V"}, at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;renderLevel(Lnet/minecraft/client/DeltaTracker;)V"),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;renderLevel()V")},
            require = 0)
    private void killer560smod$renderLevelBegin(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.begin(FrameStats.RENDER_LEVEL);
        }
    }

    @Inject(method = {"render(Lnet/minecraft/client/DeltaTracker;Z)V", "render()V"}, at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;renderLevel(Lnet/minecraft/client/DeltaTracker;)V",
                    shift = At.Shift.AFTER),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;renderLevel()V", shift = At.Shift.AFTER)},
            require = 0)
    private void killer560smod$renderLevelEnd(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.end(FrameStats.RENDER_LEVEL);
        }
    }

    @Inject(method = {"render(Lnet/minecraft/client/DeltaTracker;Z)V", "render()V"}, at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V"),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render()V")},
            require = 0)
    private void killer560smod$renderGuiBegin(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.begin(FrameStats.RENDER_GUI);
        }
    }

    @Inject(method = {"render(Lnet/minecraft/client/DeltaTracker;Z)V", "render()V"}, at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V",
                    shift = At.Shift.AFTER),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render()V", shift = At.Shift.AFTER)},
            require = 0)
    private void killer560smod$renderGuiEnd(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.end(FrameStats.RENDER_GUI);
        }
    }
}
