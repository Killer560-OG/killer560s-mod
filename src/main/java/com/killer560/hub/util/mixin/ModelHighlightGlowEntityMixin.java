package com.killer560.hub.util.mixin;

import com.killer560.hub.util.ModelHighlights;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The color of the glow outline {@link ModelHighlights} asked for. */
@Mixin(Entity.class)
abstract class ModelHighlightGlowEntityMixin {

    @Inject(method = "getTeamColor", at = @At("HEAD"), cancellable = true)
    private void killer560smod$modelHighlightGlowColor(CallbackInfoReturnable<Integer> cir) {
        int argb = ModelHighlights.glowArgb((Entity) (Object) this);
        if (argb != 0) {
            cir.setReturnValue(argb & 0xFFFFFF);
        }
    }
}
