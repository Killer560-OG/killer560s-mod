package com.killer560.hub.qolvisuals.mixin;

import com.killer560.hub.qolvisuals.QolVisuals;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Name Tag Range: after vanilla fills the name tag of a render state, drops it for an entity beyond the range. */
@Mixin(EntityRenderer.class)
public abstract class QolNameTagMixin {

    @Inject(method = "extractNameTags(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/entity/state/EntityRenderState;FDD)V",
            at = @At("RETURN"), require = 0)
    private void killer560smod$qolvisuals$nameRange(Entity entity, EntityRenderState state, float partial, double a, double b,
                                                    CallbackInfo ci) {
        if (state.nameTag != null && QolVisuals.nameTagTooFar(entity)) {
            state.nameTag = null;
            state.scoreText = null;
        }
    }
}
