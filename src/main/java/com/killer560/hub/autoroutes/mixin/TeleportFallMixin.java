package com.killer560.hub.autoroutes.mixin;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.util.RightClick;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A teleport a few hundredths up (a Wither Impact straight down) that he falls back from in one tick: vanilla measures
 * against the position sent before it, so no position goes, and its next turn claims the ground where the server still
 * has him in the air. The position is sent then.
 */
@Mixin(LocalPlayer.class)
public abstract class TeleportFallMixin {

    @Shadow
    private double xLast;
    @Shadow
    private double yLast;
    @Shadow
    private double zLast;
    @Shadow
    private int positionReminder;

    @Inject(method = "sendPosition", at = @At("HEAD"), require = 0)
    private void killer560smod$sendTheFall(CallbackInfo ci) {
        Vec3 told = RightClick.takeAnswered();
        if (!BuildVariant.CHEAT_FEATURES_ENABLED || told == null) {
            return;
        }
        Vec3 at = ((LocalPlayer) (Object) this).position();
        // 4.0E-8 is vanilla's own "has he moved".
        if (at.distanceToSqr(xLast, yLast, zLast) <= 4.0E-8 && at.distanceToSqr(told) > 4.0E-8) {
            positionReminder = 20;
        }
    }
}
