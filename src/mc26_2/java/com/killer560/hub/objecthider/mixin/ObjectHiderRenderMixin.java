package com.killer560.hub.objecthider.mixin;

import com.killer560.hub.objecthider.ObjectHiderFeature;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The Object Hider pack's single entity cancel point. Returning false from {@code shouldRender} skips extract and submit
 * for that entity this frame and nothing else: it keeps ticking, keeps its hitbox and stays visible to raycasts, this
 * mod's own scans and Hypixel's hit registration, which {@code level.removeEntity} would not. An entity carrying the
 * local player is still rendered by vanilla ({@code hasIndirectPassenger}).
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class ObjectHiderRenderMixin {

    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$objectHider$shouldRender(Entity entity, Frustum frustum, double camX, double camY,
                                                        double camZ, CallbackInfoReturnable<Boolean> cir) {
        if (ObjectHiderFeature.shouldHideEntity(entity) || com.killer560.hub.modules.Modules.installed("boss") && com.killer560.hub.boss.LividSolverFeature.shouldHideEntity(entity)
                || com.killer560.hub.modules.Modules.installed("mobesp") && com.killer560.hub.mobesp.GhostMobs.hidden(entity)
                || com.killer560.hub.modules.Modules.installed("puzzlesolvers") && com.killer560.hub.puzzlesolvers.IcePathSolverFeature.shouldHideEntity(entity)) {
            cir.setReturnValue(false);
        }
    }
}
