package com.killer560.hub.qolvisuals.mixin;

import com.killer560.hub.qolvisuals.QolVisuals;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.particles.ParticleOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The particle hiders: every server and client particle is made here by type, and vanilla already allows a null result. */
@Mixin(ParticleEngine.class)
public abstract class QolParticleMixin {

    // Not an @Inject: a cancellable one builds a callback object for every particle. A null here is never added.
    @ModifyExpressionValue(method = "createParticle", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/particle/ParticleEngine;makeParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)Lnet/minecraft/client/particle/Particle;"),
            require = 0)
    private Particle killer560smod$qolvisuals$particle(Particle original,
                                                       @Local(argsOnly = true) ParticleOptions options) {
        return QolVisuals.hidesParticle(options) ? null : original;
    }
}
