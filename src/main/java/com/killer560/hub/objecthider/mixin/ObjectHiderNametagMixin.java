package com.killer560.hub.objecthider.mixin;

import com.killer560.hub.objecthider.ObjectHiderConfig;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * "Custom nametag": removes every living entity's floating nametag. The descriptor pins the real
 * {@code shouldShowName} overload (not the bridge); runs per entity per frame, so it is one gated boolean read.
 */
@Mixin(LivingEntityRenderer.class)
public abstract class ObjectHiderNametagMixin {

    @Inject(method = "shouldShowName(Lnet/minecraft/world/entity/LivingEntity;D)Z", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void killer560smod$objectHider$shouldShowName(LivingEntity entity, double distance,
                                                           CallbackInfoReturnable<Boolean> cir) {
        if (ObjectHiderConfig.getInstance().isCancelVanillaNametags()) {
            cir.setReturnValue(false);
        }
    }
}
