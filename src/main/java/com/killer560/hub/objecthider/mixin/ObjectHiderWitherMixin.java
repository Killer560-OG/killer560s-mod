package com.killer560.hub.objecthider.mixin;

import com.killer560.hub.objecthider.ObjectHiderFeature;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Object Hider's Witherborn Wither: wraps the three {@code Level.addParticle} calls in {@code WitherBoss.aiStep},
 * which no packet hook sees, and skips them for a hidden wither.
 */
@Mixin(WitherBoss.class)
public abstract class ObjectHiderWitherMixin {

    @WrapWithCondition(method = "aiStep", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"),
            require = 0)
    private boolean killer560smod$objectHider$witherParticle(Level level, ParticleOptions particle, double x, double y, double z,
                                                            double dx, double dy, double dz) {
        return !(level.isClientSide() && ObjectHiderFeature.hidesWitherParticles((WitherBoss) (Object) this));
    }
}
