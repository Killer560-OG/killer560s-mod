package com.killer560.hub.invsort;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.entity.player.Player;

/**
 * The player's own inventory while the sorter works in it: every mouse press, release, drag and scroll is swallowed, and
 * every key but Escape and the inventory key (which close it and stop the sort). No setting.
 * <p>
 * The block is registered from {@link #init()} as this screen's FIRST Fabric allow-listener, so no other feature's click
 * handler sees the click either.
 */
public class SortingInventoryScreen extends InventoryScreen
        implements com.killer560.hub.containercover.ContainerCover.FullyCovered {

    public SortingInventoryScreen(Player player) {
        super(player);
    }

    @Override
    protected void init() {
        super.init();
        ScreenMouseEvents.allowMouseClick(this).register((s, event) -> false);
        ScreenMouseEvents.allowMouseRelease(this).register((s, event) -> false);
        ScreenMouseEvents.allowMouseScroll(this).register((s, mx, my, sx, sy) -> false);
        ScreenKeyboardEvents.allowKeyPress(this).register((s, event) -> closes(event));
    }

    private boolean closes(KeyEvent event) {
        return event.key() == InputConstants.KEY_ESCAPE
                || (this.minecraft != null && this.minecraft.options.keyInventory.matches(event));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        return closes(event) ? super.keyPressed(event) : true;
    }

}
