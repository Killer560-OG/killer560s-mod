package com.killer560.hub.util.mixin;

import com.killer560.hub.util.ModelHighlights;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Vanilla's glow outline for the mob highlights that ask {@link ModelHighlights} for it. Applied before the default
 * priority, so it answers ahead of the Object Hider's No Glow.
 */
@Mixin(value = Minecraft.class, priority = 900)
abstract class ModelHighlightGlowMinecraftMixin {

    @Inject(method = "shouldEntityAppearGlowing", at = @At("HEAD"), cancellable = true)
    private void killer560smod$modelHighlightGlow(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (entity != null && ModelHighlights.glowArgb(entity) != 0) {
            cir.setReturnValue(true);
        }
    }
}
