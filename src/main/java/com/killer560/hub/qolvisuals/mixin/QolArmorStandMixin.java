package com.killer560.hub.qolvisuals.mixin;

import com.killer560.hub.qolvisuals.QolVisuals;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Armor Stand Range: the dispatcher's visibility test says no for an armor stand beyond the range. Two handlers because
 * 26.3 added a float to the target; the one that does not match its version is skipped.
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class QolArmorStandMixin {

    @ModifyReturnValue(method = "shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDDF)Z",
            at = @At("RETURN"), require = 0)
    private boolean killer560smod$qolvisuals$stand(boolean original, Entity e, Frustum f, double x, double y, double z,
                                                   float p) {
        return original && !QolVisuals.standTooFar(e, x, y, z);
    }

    @ModifyReturnValue(method = "shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDD)Z",
            at = @At("RETURN"), require = 0)
    private boolean killer560smod$qolvisuals$stand262(boolean original, Entity e, Frustum f, double x, double y,
                                                      double z) {
        return original && !QolVisuals.standTooFar(e, x, y, z);
    }
}
