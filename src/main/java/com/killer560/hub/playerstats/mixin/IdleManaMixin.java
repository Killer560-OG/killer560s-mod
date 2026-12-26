package com.killer560.hub.playerstats.mixin;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.playerstats.ManaHand;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** While {@link ManaHand#idle} has the server hold the sword, vanilla's per-tick slot send must not take it back. */
@Mixin(MultiPlayerGameMode.class)
public abstract class IdleManaMixin {

    @WrapWithCondition(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;ensureHasSentCarriedItem()V"), require = 0)
    private boolean killer560smod$keepServerSlot(MultiPlayerGameMode mode) {
        return !(BuildVariant.CHEAT_FEATURES_ENABLED && ManaHand.idle(mode));
    }
}
