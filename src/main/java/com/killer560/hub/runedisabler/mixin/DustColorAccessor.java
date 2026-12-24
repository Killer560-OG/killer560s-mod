package com.killer560.hub.runedisabler.mixin;

import net.minecraft.core.particles.DustParticleOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The color as it is stored: {@code getColor()} makes a new vector for every particle. */
@Mixin(DustParticleOptions.class)
public interface DustColorAccessor {

    @Accessor("color")
    int killer560smod$color();
}
