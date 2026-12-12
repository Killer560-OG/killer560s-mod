package com.killer560.hub.qolvisuals.mixin;

import com.killer560.hub.qolvisuals.QolVisuals;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.particles.ParticleOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The particle hiders: every server and client particle is made here by type, and vanilla already allows a null result. */
@Mixin(ParticleEngine.class)
public abstract class QolParticleMixin {

    @Inject(method = "createParticle", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$qolvisuals$particle(ParticleOptions options, double x, double y, double z, double vx,
                                                   double vy, double vz, CallbackInfoReturnable<Particle> cir) {
        if (QolVisuals.hidesParticle(options)) {
            cir.setReturnValue(null);
        }
    }
}
