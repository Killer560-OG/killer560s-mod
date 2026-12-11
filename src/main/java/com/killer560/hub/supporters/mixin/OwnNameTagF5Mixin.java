package com.killer560.hub.supporters.mixin;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.supporters.SupportersConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.world.entity.Avatar;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * "My Name in F5": vanilla never shows the camera entity's nametag ({@code shouldShowName}). With the setting on, the
 * local player's tag shows in both third-person views, never in first person or with F1. The text takes the normal
 * path. {@code require = 0}.
 */
@Mixin(AvatarRenderer.class)
public abstract class OwnNameTagF5Mixin {

    @ModifyReturnValue(method = "shouldShowName(Lnet/minecraft/world/entity/Avatar;D)Z", at = @At("RETURN"),
            require = 0)
    private boolean killer560smod$ownNameInF5(boolean original, Avatar entity, double distanceSq) {
        if (original) return true;
        Minecraft mc = Minecraft.getInstance();
        if (entity == null || entity != mc.player || mc.options.getCameraType().isFirstPerson()
                || McCompat.hudHidden(mc)) {
            return false;
        }
        // Your own song or lyric line hangs over the name, so it shows while one is up even with the setting off.
        return SupportersConfig.getInstance().isOwnNameInF5() || (com.killer560.hub.modules.Modules.installed("spotify")
                && com.killer560.hub.spotify.SongTagDraw.hasOwnLine());
    }
}
