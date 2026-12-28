package com.killer560.hub.autoroutes.mixin;

import com.killer560.hub.autoroutes.RouteExecutor;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A crypt node's held right click in obvious mode acts on the block along the BODY's look, not the held camera's
 * ({@link RouteExecutor#heldUsePick}). {@code Minecraft.pick(float)} runs in {@code tick()} before
 * {@code handleKeybinds}, where the held use key turns into {@code startUseItem} reading {@code hitResult}.
 * <p>
 * Under one of the mod's own screens (util/ModScreens) {@code tick()} skips {@code handleKeybinds}, so the held use
 * is stepped right after the tick's pick by vanilla's rule (key down, {@code rightClickDelay == 0}, not using an
 * item, then {@code startUseItem()}), plus the use key's queued presses and releasing an item in use once the key is up.
 */
@Mixin(Minecraft.class)
public abstract class HeldUsePickMixin {

    @Shadow
    private int rightClickDelay;

    @Shadow
    private void startUseItem() {
    }

    @Inject(method = "pick", at = @At("TAIL"), require = 0)
    private void killer560smod$heldUseBodyPick(float partialTick, CallbackInfo ci) {
        Minecraft self = (Minecraft) (Object) this;
        HitResult hit = com.killer560.hub.modules.Modules.installed("autoroutes")
                ? RouteExecutor.heldUsePick(self) : null;
        if (hit == null) {
            // Auto Clear holds the use key with the body turned and the camera held, by the same rule.
            hit = com.killer560.hub.autoclear.ClearHooks.heldUsePick.apply(self);
        }
        com.killer560.hub.util.HandDigAim.bodyPick = hit;
        if (hit != null) {
            self.hitResult = hit;
            self.crosshairPickEntity = null;
        }
    }

    /** The tick's own pick (renderFrame picks too, between ticks, and must not use anything). */
    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;pick(F)V",
            shift = At.Shift.AFTER), require = 0)
    private void killer560smod$heldUseUnderScreen(CallbackInfo ci) {
        Minecraft self = (Minecraft) (Object) this;
        // Only under a mod screen, where the use key is automation's alone (vanilla released every key).
        if (self.player == null || self.gameMode == null
                || !com.killer560.hub.util.ModScreens.isModScreen(com.killer560.hub.compat.McCompat.screen(self))) {
            return;
        }
        var use = self.options.keyUse;
        if (self.player.isUsingItem()) {
            if (!use.isDown()) {
                self.gameMode.releaseUsingItem(self.player);
            }
            while (use.consumeClick()) {
                // vanilla drops presses made while an item is in use
            }
        } else {
            while (use.consumeClick()) {
                startUseItem();
            }
        }
        if (rightClickDelay == 0 && !self.player.isUsingItem() && use.isDown()) {
            com.killer560.hub.util.ModLog.get("killer560smod-autoroutes").debug(
                    "[AutoRoutes] held use stepped under a mod screen (vanilla's held right click rule), tick {}",
                    com.killer560.hub.util.SessionRecorderSink.tick());
            startUseItem();
        }
    }
}
