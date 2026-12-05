package com.killer560.hub.mobskin.mixin;

import com.killer560.hub.mobskin.MobSkinRender;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Play as Mob's one swap point: {@code EntityRenderDispatcher.extractEntity} is {@code getRenderer(entity)
 * .createRenderState(...)}, and the later {@code submit} picks the renderer from the STATE (by {@code state.entityType}),
 * so returning a mob's state here draws the mob with the mob's renderer. At RETURN, so every player-state mixin (sizes,
 * AP3's F5 yaw, names) has already run. {@code require = 0}: a wrong target only leaves everyone drawn as a player.
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class MobSkinDispatcherMixin {

    @Inject(method = "extractEntity(Lnet/minecraft/world/entity/Entity;F)"
            + "Lnet/minecraft/client/renderer/entity/state/EntityRenderState;",
            at = @At("RETURN"), cancellable = true, require = 0)
    private void killer560smod$playAsMob(Entity entity, float partialTick, CallbackInfoReturnable<EntityRenderState> cir) {
        EntityRenderState original = cir.getReturnValue();
        EntityRenderState swapped = MobSkinRender.swap((EntityRenderDispatcher) (Object) this, entity, original, partialTick);
        if (swapped != original) {
            cir.setReturnValue(swapped);
        }
    }
}
