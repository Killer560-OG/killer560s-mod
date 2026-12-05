package com.killer560.hub.objecthider.mixin;

import com.killer560.hub.objecthider.ObjectHiderFeature;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The particle cancel point: {@code ParticleEngine.add} is the single funnel for server-sent and client-made particles. */
@Mixin(ParticleEngine.class)
public abstract class ObjectHiderParticleMixin {

    @Inject(method = "add", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$objectHider$add(Particle particle, CallbackInfo ci) {
        if (ObjectHiderFeature.shouldHideParticle(particle)) {
            ci.cancel();
        }
    }
}
