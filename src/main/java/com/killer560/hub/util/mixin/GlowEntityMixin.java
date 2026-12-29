package com.killer560.hub.util.mixin;

import com.killer560.hub.util.GlowHooks;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The glow outline's color per highlighted entity ({@link GlowHooks}). */
@Mixin(Entity.class)
public abstract class GlowEntityMixin {

    @ModifyReturnValue(method = "getTeamColor", at = @At("RETURN"), require = 0)
    private int killer560smod$glowColor(int original) {
        return GlowHooks.color((Entity) (Object) this, original);
    }
}
