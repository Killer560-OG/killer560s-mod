package com.killer560.hub.mainmenu.mixin;

import com.killer560.hub.mainmenu.MainMenuTheme;
import com.killer560.hub.mainmenu.MenuChrome;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Swaps the rotating panorama for the themed background; the hook sits on Screen because TitleScreen calls Screen's
 *  {@code extractPanorama}. TitleScreen: full {@link MainMenuTheme#drawBackground} when the theme is active. Other
 *  screens: only while {@link MainMenuTheme#activeOnMenuBackground()}, the toned-down {@link MenuChrome#drawMenuBackground};
 *  the level check keeps in-world uses vanilla. */
@Mixin(Screen.class)
public abstract class MainMenuPanoramaMixin {

    @Inject(method = "extractPanorama(Lnet/minecraft/client/gui/GuiGraphicsExtractor;F)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$themedTitleBackground(GuiGraphicsExtractor graphics, float partialTick, CallbackInfo ci) {
        Object self = this;
        if (self instanceof TitleScreen screen) {
            if (!MainMenuTheme.active()) return;
            try {
                MainMenuTheme.drawBackground(graphics, screen.width, screen.height);
                // The panel behind the buttons and the footer band, under the logo and every widget.
                com.killer560.hub.mainmenu.MainMenuChrome.drawUnderlay(graphics, screen);
                ci.cancel();
            } catch (Throwable t) {
                MainMenuTheme.fail("background", t);
            }
            return;
        }
        // activeOnMenus(), not activeOnMenuBackground(): the panorama is drawn only where no world view shows, so loading
        // and message screens that call it after the level exists stay themed instead of flipping to vanilla mid-load.
        if (!MainMenuTheme.activeOnMenus()) return;
        try {
            Screen screen = (Screen) self;
            MenuChrome.drawMenuBackground(graphics, screen.width, screen.height);
            ci.cancel();
        } catch (Throwable t) {
            MainMenuTheme.fail("menu background", t);
        }
    }
}
