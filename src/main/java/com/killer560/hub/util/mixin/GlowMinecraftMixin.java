package com.killer560.hub.util.mixin;

import com.killer560.hub.util.GlowHooks;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Forces or hides the vanilla glow outline ({@link GlowHooks}). */
@Mixin(Minecraft.class)
public abstract class GlowMinecraftMixin {

    @ModifyReturnValue(method = "shouldEntityAppearGlowing", at = @At("RETURN"), require = 0)
    private boolean killer560smod$glow(boolean original, Entity entity) {
        return GlowHooks.glows(entity, original);
    }
}
