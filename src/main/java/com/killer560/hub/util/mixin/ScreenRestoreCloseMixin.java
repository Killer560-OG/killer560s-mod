package com.killer560.hub.util.mixin;

import com.killer560.hub.util.ScreenRestore;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** {@link ScreenRestore}: a container closing never closes his mod screen, and brings back the one it replaced. */
@Mixin(LocalPlayer.class)
public abstract class ScreenRestoreCloseMixin {

    @WrapOperation(method = "clientSideCloseContainer",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Gui;setScreen(Lnet/minecraft/client/gui/screens/Screen;)V"),
            require = 0)
    private void killer560smod$keepModScreen(Gui gui, Screen screen, Operation<Void> original) {
        if (!ScreenRestore.closeContainerScreen(Minecraft.getInstance())) original.call(gui, screen);
    }
}
