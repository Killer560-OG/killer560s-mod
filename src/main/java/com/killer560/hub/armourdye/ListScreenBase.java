package com.killer560.hub.armourdye;

import com.killer560.hub.gui.DragScrollbar;
import com.killer560.hub.gui.MenuThemedScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Shared scrolling, close and theme plumbing of the armor dye pickers (Custom Items theme). */
abstract class ListScreenBase extends Screen implements MenuThemedScreen {

    protected int scroll;
    protected int panelX;
    protected int panelY;
    protected int panelW;
    protected int panelH;
    protected int rows;
    protected int listY;
    protected int rowH;
    private final DragScrollbar bar = new DragScrollbar(5);
    private final Screen back;

    protected ListScreenBase(Component title, Screen back) {
        super(title);
        this.back = back;
    }

    /** Number of entries the list scrolls through. */
    protected abstract int listSize();

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        scroll = Math.max(0, Math.min(scroll - (int) Math.signum(scrollY), Math.max(0, listSize() - rows)));
        return true;
    }

    /** Right edge of the scroll bar, just past the rows. */
    protected int barRight() {
        return panelX + panelW - 2;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(g, mouseX, mouseY, partialTick);
        bar.frame(mouseX, mouseY);
        bar.draw(g, 0, barRight(), listY, rows * rowH, scroll, listSize(), rows);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (bar.press(event.x(), event.y())) {
            scroll = bar.value();
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (bar.drag(event.y())) {
            scroll = bar.value();
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return bar.release() || super.mouseReleased(event);
    }

    @Override
    public void onClose() {
        this.minecraft.setScreenAndShow(back);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public int[] themedPanelBounds() {
        return new int[]{panelX, panelY, panelW, panelH};
    }

    @Override
    public String themeId() {
        return "custom_items";
    }
}
