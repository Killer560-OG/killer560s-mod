package com.killer560.hub.ap3.mixin;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The pitch half of {@link Ap3ViewYawMixin} where 26.3 put it: LocalPlayer no longer declares {@code getViewXRot(float)},
 * only Entity does (javap 26.3), and Mixin cannot inject into an inherited method. On 26.2 LocalPlayer still overrides it
 * and Ap3ViewYawMixin's own injection serves; this one is then never reached for the local player.
 */
@Mixin(Entity.class)
public abstract class Ap3ViewPitchMixin {

    @ModifyReturnValue(method = "getViewXRot", at = @At("RETURN"), require = 0)
    private float killer560smod$ap3FrozenPitchEntity(float original, float partialTick) {
        if (!((Object) this instanceof LocalPlayer player)) {
            return original;
        }
        float pitch = com.killer560.hub.ap3.Ap3FreezeState.viewPitchOverride(player);
        return Float.isNaN(pitch) ? original : pitch;
    }
}
