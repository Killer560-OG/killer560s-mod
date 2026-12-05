package com.killer560.hub.lagdisplay.mixin;

import com.killer560.hub.lagdisplay.FrameStats;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Frame boundaries and the tick, packet/task and FPS-limiter phases for {@link FrameStats}: {@code runTick} calls
 * {@code processQueuedPackets}, {@code runAllTasks} and {@code tick}; {@code renderFrame} calls
 * {@code FramerateLimiter.limitDisplayFPS}. {@code require = 0}: a clash with another mod must never stop the game starting.
 */
@Mixin(Minecraft.class)
public abstract class FrameStatsMinecraftMixin {

    @Inject(method = "runTick", at = @At("HEAD"), require = 0)
    private void killer560smod$frameStart(CallbackInfo ci) {
        FrameStats.frameStart();
    }

    @Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;tick()V"), require = 0)
    private void killer560smod$tickBegin(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.begin(FrameStats.TICK);
        }
    }

    @Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;tick()V",
            shift = At.Shift.AFTER), require = 0)
    private void killer560smod$tickEnd(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.end(FrameStats.TICK);
        }
    }

    @Inject(method = "runTick", at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/network/PacketProcessor;processQueuedPackets()V"),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;runAllTasks()V")}, require = 0)
    private void killer560smod$tasksBegin(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.begin(FrameStats.TASKS);
        }
    }

    @Inject(method = "runTick", at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/network/PacketProcessor;processQueuedPackets()V",
                    shift = At.Shift.AFTER),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;runAllTasks()V", shift = At.Shift.AFTER)},
            require = 0)
    private void killer560smod$tasksEnd(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.end(FrameStats.TASKS);
        }
    }

    /** The buffer swap / present, where the GPU driver and vsync wait (26.1.2 {@code RenderSystem.flipFrame}, 26.2 and 26.3
     *  {@code GpuSurface.present()}). Mixin strings are not remapped, so both owners are listed. */
    @Inject(method = "renderFrame", at = {
            @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;flipFrame(Lcom/mojang/blaze3d/TracyFrameCapture;)V"),
            @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/GpuSurface;present()V"),
            @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuSurface;present()V")}, require = 0)
    private void killer560smod$swapBegin(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.begin(FrameStats.SWAP);
        }
    }

    @Inject(method = "renderFrame", at = {
            @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;flipFrame(Lcom/mojang/blaze3d/TracyFrameCapture;)V",
                    shift = At.Shift.AFTER),
            @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/GpuSurface;present()V", shift = At.Shift.AFTER),
            @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuSurface;present()V", shift = At.Shift.AFTER)},
            require = 0)
    private void killer560smod$swapEnd(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.end(FrameStats.SWAP);
        }
    }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/FramerateLimiter;limitDisplayFPS(I)V"), require = 0)
    private void killer560smod$limiterBegin(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.begin(FrameStats.LIMITER);
        }
    }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/FramerateLimiter;limitDisplayFPS(I)V", shift = At.Shift.AFTER), require = 0)
    private void killer560smod$limiterEnd(CallbackInfo ci) {
        if (FrameStats.active) {
            FrameStats.end(FrameStats.LIMITER);
        }
    }
}
