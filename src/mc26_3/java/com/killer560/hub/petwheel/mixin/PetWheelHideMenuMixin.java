package com.killer560.hub.petwheel.mixin;

import com.killer560.hub.petwheel.PetSummoner;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Pet Wheel's "Hide Pets Menu": never show the /pets screen a wheel summon opened (see
 *  {@link PetSummoner#interceptPetsScreen}). Canceled at HEAD, before the mouse is released or the key mappings
 *  are dropped, so nothing flickers. Target: {@code Gui.setScreen(Screen)}.
 *  <p>One copy per Minecraft version, like {@code fastleap.mixin.FastLeapHideMenuMixin}; a change to one belongs in
 *  the other.
 */
@Mixin(Gui.class)
public abstract class PetWheelHideMenuMixin {

    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$hidePetsMenu(Screen screen, CallbackInfo ci) {
        if (screen == null) {
            return;
        }
        try {
            if (PetSummoner.interceptPetsScreen(Minecraft.getInstance(), screen)) {
                ci.cancel();
            }
        } catch (RuntimeException ignored) {
            // On any error the menu is simply shown.
        }
    }
}
