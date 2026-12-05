package com.killer560.hub.supporters.mixin;

import com.killer560.hub.supporters.PlayerNameDisplay;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Tab-list half of supporter names: {@code getNameForDisplay(PlayerInfo)} builds one row's name, matched by the
 * profile UUID. A non-supporter row (on Skyblock, every row: Hypixel's fake entries) goes to
 * {@code SupportersTabText}, which finds the IGN in the row's text. {@code require = 0}.
 */
@Mixin(PlayerTabOverlay.class)
public abstract class SupportersTabListMixin {

    @Inject(method = "getNameForDisplay(Lnet/minecraft/client/multiplayer/PlayerInfo;)"
            + "Lnet/minecraft/network/chat/Component;", at = @At("RETURN"), cancellable = true, require = 0)
    private void killer560smod$supportersTabName(PlayerInfo info, CallbackInfoReturnable<Component> cir) {
        if (info == null || info.getProfile() == null) return;
        Component replaced = PlayerNameDisplay.displayNameFor(info.getProfile().id());
        if (replaced == null) {
            replaced = com.killer560.hub.supporters.SupportersTabText.replace(info, cir.getReturnValue());
        }
        if (replaced != null) {
            cir.setReturnValue(replaced);
        }
    }
}
