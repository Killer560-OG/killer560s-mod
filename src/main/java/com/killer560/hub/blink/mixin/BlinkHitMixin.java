package com.killer560.hub.blink.mixin;

import com.killer560.hub.blink.BlinkCharge;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No hit on a mob whose move, shown while Auto Charge held its answers, has not reached the anticheat's copy yet. */
@Mixin(MultiPlayerGameMode.class)
public class BlinkHitMixin {
    @Inject(method = "attack", at = @At("HEAD"), cancellable = true)
    private void killer560smod$waitForMob(Player player, Entity target, CallbackInfo ci) {
        if (BlinkCharge.refusesHit(target.getId())) {
            ci.cancel();
        }
    }
}
