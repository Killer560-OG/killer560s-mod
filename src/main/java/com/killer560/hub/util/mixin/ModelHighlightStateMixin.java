package com.killer560.hub.util.mixin;

import com.killer560.hub.util.ModelHighlightTag;
import com.killer560.hub.util.ModelHighlights;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tags each extracted entity render state with its {@link ModelHighlights} look (same descriptor on 26.3 and 26.2, javap). */
@Mixin(EntityRenderer.class)
abstract class ModelHighlightStateMixin {

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/entity/state/EntityRenderState;F)V",
            at = @At("TAIL"))
    private void killer560smod$tagModelHighlight(Entity entity, EntityRenderState state, float partialTick, CallbackInfo ci) {
        ((ModelHighlightTag) state).killer560smod$setModelHighlight(ModelHighlights.tagFor(entity));
    }
}
