package com.killer560.hub.accounts.gui;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

/** A window opened from Swap Accounts: over the title screen's moving picture ({@link AccountScreenBackground}), or the
 *  usual dim in a world, with that screen's Theme setting. */
public abstract class AccountWindowScreen extends WindowScreen {

    protected AccountWindowScreen(String title, Screen parent, int maxW, int maxH) {
        super(title, parent, maxW, maxH);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (!AccountScreenBackground.draw(graphics, this)) {
            super.extractBackground(graphics, mouseX, mouseY, partialTick);
        }
    }

    @Override
    protected void backdrop(GuiGraphicsExtractor g) {
        if (AccountScreenBackground.themed()) {
            MenuStyle.use();
        } else {
            super.backdrop(g);
        }
    }

    @Override
    public String themeId() {
        return AccountSwitcherScreen.THEME_ID;
    }
}
