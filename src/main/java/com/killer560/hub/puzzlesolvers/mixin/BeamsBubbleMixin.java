package com.killer560.hub.puzzlesolvers.mixin;

import com.killer560.hub.puzzlesolvers.BeamsSolverFeature;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Guardian;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Creeper Beams "Hide Completed Beams": the client also strews bubbles along a guardian's beam; drop them for a hidden one. */
@Mixin(Guardian.class)
public abstract class BeamsBubbleMixin {

    // Ordinal 1 is the beam's bubbles; ordinal 0 is the swimming guardian's own wake.
    @WrapWithCondition(method = "aiStep", at = @At(value = "INVOKE", ordinal = 1,
            target = "Lnet/minecraft/world/level/Level;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"))
    private boolean killer560smod$hideSolvedBubbles(Level level, ParticleOptions particle, double x, double y, double z,
                                                    double dx, double dy, double dz) {
        Guardian self = (Guardian) (Object) this;
        LivingEntity target = self.getActiveAttackTarget();
        return target == null || !BeamsSolverFeature.hidesBeam(self, target.position());
    }
}
