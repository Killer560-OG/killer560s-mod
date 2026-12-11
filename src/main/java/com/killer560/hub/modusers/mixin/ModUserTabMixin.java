package com.killer560.hub.modusers.mixin;

import com.killer560.hub.modusers.ModUserTabTag;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Mod User Tag in the tab list: hooks {@code PlayerTabOverlay.getNameForDisplay(PlayerInfo)}, called once per row from
 * {@code extractRenderState}, whose result the row draws. The matching (Hypixel's fake {@code !A-a} rows carry the real
 * name only as text) is in {@link ModUserTabTag}. Priority 1100: the K goes in front after class colors and supporter
 * names have changed the row.
 */
@Mixin(value = PlayerTabOverlay.class, priority = 1100)
public abstract class ModUserTabMixin {

    @ModifyReturnValue(method = "getNameForDisplay(Lnet/minecraft/client/multiplayer/PlayerInfo;)Lnet/minecraft/network/chat/Component;",
            at = @At("RETURN"), require = 0)
    private Component killer560smod$modUserTab(Component shown, PlayerInfo info) {
        Component tagged = ModUserTabTag.apply(info, shown);
        return tagged != null ? tagged : shown;
    }
}
