package com.killer560.hub.util.mixin;

import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** {@code AbstractArrow.isInGround()} is protected, so Object Hider and Auto Blaze read it through an invoker. */
@Mixin(AbstractArrow.class)
public interface AbstractArrowInGroundAccessor {

    @Invoker("isInGround")
    boolean killer560smod$isInGround();
}
