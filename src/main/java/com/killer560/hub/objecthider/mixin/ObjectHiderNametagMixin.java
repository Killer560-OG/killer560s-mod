package com.killer560.hub.objecthider.mixin;

import com.killer560.hub.objecthider.ObjectHiderConfig;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;

/**
 * "Custom nametag": removes every living entity's floating nametag. The descriptor pins the real
 * {@code shouldShowName} overload (not the bridge); runs per entity per frame, so it is one gated boolean read.
 */
@Mixin(LivingEntityRenderer.class)
public abstract class ObjectHiderNametagMixin {

    @ModifyReturnValue(method = "shouldShowName(Lnet/minecraft/world/entity/LivingEntity;D)Z", at = @At("RETURN"),
            require = 0)
    private boolean killer560smod$objectHider$shouldShowName(boolean original, LivingEntity entity, double distance) {
        return original && !ObjectHiderConfig.getInstance().isCancelVanillaNametags();
    }
}
