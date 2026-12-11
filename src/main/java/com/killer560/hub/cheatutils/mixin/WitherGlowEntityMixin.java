package com.killer560.hub.cheatutils.mixin;

import com.killer560.hub.mobesp.MobEspFeature;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Dungeon Mob Highlight Glow style: per-target outline color via {@code Entity#getTeamColor()} (name kept from the old Wither ESP). */
@Mixin(Entity.class)
public abstract class WitherGlowEntityMixin {

    @Inject(method = "getTeamColor", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$cheatutilsWitherColor(CallbackInfoReturnable<Integer> cir) {
        Integer color = com.killer560.hub.modules.Modules.installed("mobesp")
                ? MobEspFeature.glowColor((Entity) (Object) this) : null;
        if (color == null) {
            color = com.killer560.hub.util.MiningHooks.glowColor.apply((Entity) (Object) this);
        }
        if (color != null) {
            cir.setReturnValue(color & 0xFFFFFF);
        }
    }
}
