package com.killer560.hub.autopuzzles.mixin;

import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** {@code AbstractArrow.isInGround()} is protected, so the "Grounded Arrows" hider reads it through an invoker. */
@Mixin(AbstractArrow.class)
public interface AbstractArrowInGroundAccessor {

    @Invoker("isInGround")
    boolean killer560smod$isInGround();
}
