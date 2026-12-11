package com.killer560.hub.supporters.mixin;

import com.killer560.hub.supporters.PlayerNameDisplay;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Tab-list half of supporter names: {@code getNameForDisplay(PlayerInfo)} builds one row's name, matched by the
 * profile UUID. A non-supporter row (on Skyblock, every row: Hypixel's fake entries) goes to
 * {@code SupportersTabText}, which finds the IGN in the row's text. {@code require = 0}.
 */
@Mixin(PlayerTabOverlay.class)
public abstract class SupportersTabListMixin {

    @ModifyReturnValue(method = "getNameForDisplay(Lnet/minecraft/client/multiplayer/PlayerInfo;)"
            + "Lnet/minecraft/network/chat/Component;", at = @At("RETURN"), require = 0)
    private Component killer560smod$supportersTabName(Component shown, PlayerInfo info) {
        if (info == null || info.getProfile() == null) return shown;
        Component replaced = PlayerNameDisplay.displayNameFor(info.getProfile().id());
        if (replaced == null) {
            replaced = com.killer560.hub.supporters.SupportersTabText.replace(info, shown);
        }
        return replaced != null ? replaced : shown;
    }
}
