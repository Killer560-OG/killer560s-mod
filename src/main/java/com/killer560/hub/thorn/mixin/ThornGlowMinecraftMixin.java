package com.killer560.hub.thorn.mixin;

import com.killer560.hub.thorn.ThornEspFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Thorn ESP Glow style: forces the vanilla glow outline on the targets {@link ThornEspFeature} picks. */
@Mixin(Minecraft.class)
public abstract class ThornGlowMinecraftMixin {

    @Inject(method = "shouldEntityAppearGlowing", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$thornGlow(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (!com.killer560.hub.util.HighlightSuppression.hides() && ThornEspFeature.shouldGlow(entity)) {
            cir.setReturnValue(true);
        }
    }
}
