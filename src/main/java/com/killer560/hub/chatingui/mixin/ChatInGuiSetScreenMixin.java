package com.killer560.hub.chatingui.mixin;

import com.killer560.hub.chatingui.ChatInGuiFeature;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Chat In Menus: the hosted chat closing itself, or being returned to after a link prompt, never replaces the menu. */
@Mixin(Gui.class)
public abstract class ChatInGuiSetScreenMixin {

    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true)
    private void killer560smod$keepMenu(Screen screen, CallbackInfo ci) {
        if (ChatInGuiFeature.onSetScreen(screen)) {
            ci.cancel();
        }
    }
}
