package com.killer560.hub.dungeonalerts.mixin;

import com.killer560.hub.dungeonalerts.ClassColors;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Class Colors tab-list recolor. javap (26.1.2 merged jar): {@code public Component
 *  getNameForDisplay(PlayerInfo)}, called from {@code PlayerTabOverlay#extractRenderState}. {@code require = 0}.
 *  Priority 900: it must find the real name, so it runs before the supporter names replace it. */
@Mixin(value = PlayerTabOverlay.class, priority = 900)
public abstract class DungeonAlertsTabOverlayMixin {

    @ModifyReturnValue(method = "getNameForDisplay", at = @At("RETURN"), require = 0)
    private Component killer560smod$dungeonAlerts$classColor(Component original, PlayerInfo info) {
        return com.killer560.hub.modules.Modules.installed("dungeonalerts")
                ? ClassColors.recolorTabName(info, original) : original;
    }
}
