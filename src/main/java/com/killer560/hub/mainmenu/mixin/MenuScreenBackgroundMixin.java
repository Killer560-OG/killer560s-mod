package com.killer560.hub.mainmenu.mixin;

import com.killer560.hub.mainmenu.MainMenuTheme;
import com.killer560.hub.mainmenu.MenuChrome;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The two layers vanilla stacks on the panorama for out-of-world non-title menus, changed only while
 * {@link MainMenuTheme#activeOnMenuBackground()}: {@code extractBlurredBackground} is skipped (the themed background is
 * flat quads, never blurred) and {@code extractMenuBackground(G,IIII)} becomes a translucent warm-dark fill. WinScreen
 * and TabButton override the 5-arg method without super, so they are untouched.
 */
@Mixin(Screen.class)
public abstract class MenuScreenBackgroundMixin {

    @Inject(method = "extractBlurredBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$skipBlurWhenThemed(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        if (MainMenuTheme.activeOnMenuBackground()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractMenuBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIII)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$themedMenuTint(GuiGraphicsExtractor graphics, int x, int y, int width, int height, CallbackInfo ci) {
        if (!MainMenuTheme.activeOnMenuBackground()) return;
        try {
            MenuChrome.drawMenuTint(graphics, x, y, width, height);
            ci.cancel();
        } catch (Throwable t) {
            MainMenuTheme.fail("menu tint", t);
        }
    }
}
