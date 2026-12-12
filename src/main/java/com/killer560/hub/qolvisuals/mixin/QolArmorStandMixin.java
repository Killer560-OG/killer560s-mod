package com.killer560.hub.qolvisuals.mixin;

import com.killer560.hub.qolvisuals.QolVisuals;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Armor Stand Range: the dispatcher's visibility test says no for an armor stand beyond the range. Two handlers because
 * 26.3 added a float to the target; the one that does not match its version is skipped.
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class QolArmorStandMixin {

    @Inject(method = "shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDDF)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$qolvisuals$stand(Entity e, Frustum f, double x, double y, double z, float p,
                                                CallbackInfoReturnable<Boolean> cir) {
        if (QolVisuals.standTooFar(e, x, y, z)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDD)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$qolvisuals$stand262(Entity e, Frustum f, double x, double y, double z,
                                                   CallbackInfoReturnable<Boolean> cir) {
        if (QolVisuals.standTooFar(e, x, y, z)) {
            cir.setReturnValue(false);
        }
    }
}
