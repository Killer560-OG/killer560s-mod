package com.killer560.hub.mainmenu.mixin;

import com.killer560.hub.mainmenu.MainMenuTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Themes every button on the title screen and, while "Themed Menus" is on, every other non-container menu, without
 * replacing any widget. Every vanilla button draws its 9-slice through the one final {@code AbstractButton.extractDefaultSprite};
 * canceling it and drawing the dark box keeps icons visible, and labels from {@code extractDefaultLabel} are recolored
 * (explicit colors win, see {@link MainMenuTheme#recolorLabel}). Widgets that bypass it are covered by MenuCheckboxMixin,
 * MenuLockIconButtonMixin and MenuTextAndIconButtonMixin; ImageButton subclasses stay vanilla. Scope: {@link MainMenuTheme#activeOnMenus()}.
 */
@Mixin(AbstractButton.class)
public abstract class MainMenuButtonMixin {

    @Inject(method = "extractDefaultSprite(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$themedButtonBox(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        if (!MainMenuTheme.activeOnMenus()) return;
        try {
            AbstractButton self = (AbstractButton) (Object) this;
            MainMenuTheme.drawButtonBox(graphics, self.getX(), self.getY(), self.getWidth(), self.getHeight(),
                    self.isActive(), self.isHoveredOrFocused(), self.getAlpha(), MainMenuTheme.iconWell(self));
            ci.cancel();
        } catch (Throwable t) {
            MainMenuTheme.fail("button box", t);
        }
    }

    @ModifyArg(method = "extractDefaultLabel(Lnet/minecraft/client/gui/ActiveTextCollector;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/AbstractButton;extractScrollingStringOverContents(Lnet/minecraft/client/gui/ActiveTextCollector;Lnet/minecraft/network/chat/Component;I)V"),
            index = 1, require = 0)
    private Component killer560smod$themedButtonLabel(Component message) {
        if (!MainMenuTheme.activeOnMenus()) return message;
        try {
            AbstractButton self = (AbstractButton) (Object) this;
            Component recolored = MainMenuTheme.recolorLabel(message, self.isActive(), self.isHoveredOrFocused());
            return recolored != null ? recolored : message;
        } catch (Throwable t) {
            MainMenuTheme.fail("button label", t);
            return message;
        }
    }
}
