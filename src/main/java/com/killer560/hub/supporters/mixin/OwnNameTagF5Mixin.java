package com.killer560.hub.supporters.mixin;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.supporters.SupportersConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.world.entity.Avatar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * "My Name in F5": vanilla never shows the camera entity's nametag ({@code shouldShowName}). With the setting on, the
 * local player's tag shows in both third-person views, never in first person or with F1. The text takes the normal
 * path. {@code require = 0}.
 */
@Mixin(AvatarRenderer.class)
public abstract class OwnNameTagF5Mixin {

    @Inject(method = "shouldShowName(Lnet/minecraft/world/entity/Avatar;D)Z", at = @At("RETURN"), cancellable = true,
            require = 0)
    private void killer560smod$ownNameInF5(Avatar entity, double distanceSq, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ()) return;
        Minecraft mc = Minecraft.getInstance();
        if (entity == null || entity != mc.player || mc.options.getCameraType().isFirstPerson()
                || McCompat.hudHidden(mc)) {
            return;
        }
        // Your own song or lyric line hangs over the name, so it shows while one is up even with the setting off.
        if (!SupportersConfig.getInstance().isOwnNameInF5() && !(com.killer560.hub.modules.Modules.installed("legacy")
                && com.killer560.hub.spotify.SongTagDraw.hasOwnLine())) return;
        cir.setReturnValue(true);
    }
}
