package com.killer560.hub.cheatutils.mixin;

import com.killer560.hub.mobesp.MobEspFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Dungeon Mob Highlight Glow style: forces the vanilla glow outline on the current targets (name kept from the old Wither
 *  ESP). Which entities qualify is decided in {@link MobEspFeature}; Commission Mobs' Glow style uses the same hook. */
@Mixin(Minecraft.class)
public abstract class WitherGlowMinecraftMixin {

    @Inject(method = "shouldEntityAppearGlowing", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$cheatutilsWitherGlow(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (!com.killer560.hub.util.HighlightSuppression.hides()
                && (com.killer560.hub.modules.Modules.installed("mobesp") && MobEspFeature.shouldGlow(entity)
                ||  com.killer560.hub.util.MiningHooks.shouldGlow.test(entity))) {
            cir.setReturnValue(true);
        } else if (com.killer560.hub.objecthider.ObjectHiderConfig.getInstance().isNoGlow()) {
            cir.setReturnValue(false);
        }
    }
}
