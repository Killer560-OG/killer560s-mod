package com.killer560.hub.mainmenu.mixin;

import com.killer560.hub.mainmenu.MainMenuTheme;
import com.killer560.hub.mainmenu.MenuChrome;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSelectionList;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Scrolling lists (AbstractSelectionList: server/world/options/pack lists, ModMenu's list widgets). Entry is protected,
 * so entries are handled as {@link LayoutElement}s / Objects via public API. {@code extractListBackground} becomes a
 * translucent warm-dark panel; {@code extractListItems} HEAD remembers the mouse and draws a hover wash under a hovered,
 * non-selected row; {@code extractSelection} gets its two color args swapped (orange border, warm-dark fill) for a 1px
 * outline. ModMenu's list is in MenuModMenuListMixin.
 */
@Mixin(AbstractSelectionList.class)
public abstract class MenuListMixin {

    @Shadow
    @Final
    protected Minecraft minecraft;

    @Shadow
    protected abstract boolean entriesCanBeSelected();

    @Unique
    private int killer560smod$mouseX = Integer.MIN_VALUE;
    @Unique
    private int killer560smod$mouseY = Integer.MIN_VALUE;

    @Inject(method = "extractListBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$themedListBackground(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        if (!MainMenuTheme.activeOnMenus()) return;
        try {
            AbstractSelectionList<?> self = (AbstractSelectionList<?>) (Object) this;
            MenuChrome.drawListBackground(graphics, self.getX(), self.getY(), self.getRight(), self.getBottom(),
                    minecraft != null && minecraft.level != null);
            ci.cancel();
        } catch (Throwable t) {
            MainMenuTheme.fail("list background", t);
        }
    }

    @Inject(method = "extractListItems(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V", at = @At("HEAD"), require = 0)
    private void killer560smod$themedRowHover(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        killer560smod$mouseX = mouseX;
        killer560smod$mouseY = mouseY;
        if (!MainMenuTheme.activeOnMenus()) return;
        try {
            AbstractSelectionList<?> self = (AbstractSelectionList<?>) (Object) this;
            if (!self.isMouseOver(mouseX, mouseY) || !entriesCanBeSelected()) return;
            Object selected = self.getSelected();
            for (Object child : self.children()) {
                if (!(child instanceof LayoutElement row)) continue;
                int x = row.getX();
                int y = row.getY();
                int w = row.getWidth();
                int h = row.getHeight();
                if (mouseX < x || mouseX >= x + w || mouseY < y || mouseY >= y + h) continue;
                if (child != selected
                        && !(child instanceof ServerSelectionList.LANHeader)
                        && !(child instanceof WorldSelectionList.LoadingHeader)
                        && !(child instanceof WorldSelectionList.NoWorldsEntry)) {
                    MenuChrome.drawRowHover(graphics, x, y, w, h);
                }
                return;
            }
        } catch (Throwable t) {
            MainMenuTheme.fail("list hover", t);
        }
    }

    @ModifyArg(method = "extractSelection(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/components/AbstractSelectionList$Entry;I)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;fill(IIIII)V", ordinal = 0),
            index = 4, require = 0)
    private int killer560smod$themedSelectionBorder(int x0, int y0, int x1, int y1, int color) {
        if (!MainMenuTheme.activeOnMenus()) return color;
        try {
            AbstractSelectionList<?> self = (AbstractSelectionList<?>) (Object) this;
            com.killer560.hub.mainmenu.MenuChrome.sync();
            boolean bright = self.isFocused() || killer560smod$hovering(self, x0, y0, x1, y1);
            return bright ? MenuChrome.ACCENT_LIGHT : MenuChrome.ACCENT;
        } catch (Throwable t) {
            MainMenuTheme.fail("list selection border", t);
            return color;
        }
    }

    @ModifyArg(method = "extractSelection(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/components/AbstractSelectionList$Entry;I)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;fill(IIIII)V", ordinal = 1),
            index = 4, require = 0)
    private int killer560smod$themedSelectionFill(int x0, int y0, int x1, int y1, int color) {
        if (!MainMenuTheme.activeOnMenus()) return color;
        try {
            AbstractSelectionList<?> self = (AbstractSelectionList<?>) (Object) this;
            com.killer560.hub.mainmenu.MenuChrome.sync();
            // Must stay opaque: it is drawn over the full-rect border fill.
            return killer560smod$hovering(self, x0, y0, x1, y1) ? MenuChrome.SELECTION_FILL_HOVER : MenuChrome.SELECTION_FILL;
        } catch (Throwable t) {
            MainMenuTheme.fail("list selection fill", t);
            return color;
        }
    }

    @Unique
    private boolean killer560smod$hovering(AbstractSelectionList<?> self, int x0, int y0, int x1, int y1) {
        int mx = killer560smod$mouseX;
        int my = killer560smod$mouseY;
        return mx >= x0 - 1 && mx < x1 + 1 && my >= y0 - 1 && my < y1 + 1 && self.isMouseOver(mx, my);
    }
}
