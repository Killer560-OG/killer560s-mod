package com.killer560.hub.fastleap.mixin;

import com.killer560.hub.fastleap.LeapManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Fast/Auto Leap: never show the Spirit Leap menu the leap itself opened (see
 *  {@link LeapManager#interceptLeapScreen}). Canceled at HEAD, before {@code Screen.init}, so there is no cursor
 *  flicker and the HUD stays up. {@code Minecraft.setScreenAndShow} is not the equivalent hook (it forces a frame render).
 *  <p>One copy per Minecraft version (a {@code @Mixin} target cannot come from the compat facade); a change to one
 *  belongs in the other, since {@code defaultRequire: 0} makes a stale copy fail silently.
 */
@Mixin(Gui.class)
public abstract class FastLeapHideMenuMixin {

    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$hideFastLeapMenu(Screen screen, CallbackInfo ci) {
        if (screen == null) {
            return;
        }
        try {
            if (LeapManager.interceptLeapScreen(Minecraft.getInstance(), screen)) {
                ci.cancel();
            }
        } catch (RuntimeException ignored) {
            // On any error the menu is simply shown.
        }
    }
}
