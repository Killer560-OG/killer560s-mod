package com.killer560.hub.util.mixin;

import com.killer560.hub.util.ScreenRestore;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@link ScreenRestore}: remember the mod screen an automation container is about to replace. Gui owns setScreen on 26.2 and 26.3. */
@Mixin(Gui.class)
public abstract class ScreenRestoreOpenMixin {

    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$stash(Screen next, CallbackInfo ci) {
        if (ScreenRestore.onSetScreen(Minecraft.getInstance(), next)) {
            ci.cancel();
        }
    }
}
