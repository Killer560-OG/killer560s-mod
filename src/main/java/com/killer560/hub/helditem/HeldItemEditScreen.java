package com.killer560.hub.helditem;

import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.gui.tab.HeldItemTab;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.entity.HumanoidArm;

import java.util.ArrayList;
import java.util.List;

/**
 * Held Item Transform's Edit menu: the same rows as the tab ({@link HeldItemTab#buildSettings}) in one column against the
 * screen edge away from the main hand (left edge for a right-handed player), so the first-person item stays in view.
 * The world is not blurred or dimmed and the game is not paused, so every change shows at once. The mouse wheel scrolls
 * the column when it is taller than the screen.
 */
public class HeldItemEditScreen extends WindowScreen {

    private final Column column = new Column();
    /** Which side the column went to on the last layout, for the testkit: true = left edge. */
    private boolean panelLeft;

    public HeldItemEditScreen(Screen parent) {
        super("Edit Held Item", parent, 0, Integer.MAX_VALUE);
    }

    /** True when the sliders sit on the left edge (the item is held in the right hand). */
    public boolean isPanelLeft() {
        return panelLeft;
    }

    /** The column goes against the side away from the main hand. */
    static boolean panelOnLeft(HumanoidArm mainArm) {
        return mainArm != HumanoidArm.LEFT;
    }

    @Override
    protected void fit() {
        maxW = Math.min(212, Math.max(92, this.width / 2 - 12));
    }

    @Override
    protected void place() {
        panelLeft = panelOnLeft(this.minecraft != null && this.minecraft.player != null
                ? this.minecraft.player.getMainArm() : HumanoidArm.RIGHT);
        panelX = panelLeft ? panelY : this.width - panelW - panelY;
    }

    @Override
    protected void build() {
        HeldItemConfig cfg = HeldItemConfig.getInstance();
        onOff("Held Item Transform", cfg.isEnabled(), null, left, top, inner, () -> {
            cfg.setEnabled(!cfg.isEnabled());
            cfg.save();
            rebuildWidgets();
        });
        if (cfg.isEnabled()) {
            int y = top + CONTROL_H + PAD;
            List<AbstractWidget> widgets = new ArrayList<>();
            int end = HeldItemTab.buildSettings(widgets, left, y, inner, this::rebuildWidgets);
            column.place(left, y, inner, bottom - y, widgets, end - y);
        }
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // Nothing: no blur, no dim, so the held item is seen exactly as in game.
    }

    @Override
    protected void backdrop(GuiGraphicsExtractor g) {
    }

    @Override
    public void onClose() {
        HeldItemConfig.getInstance().save();
        super.onClose();
    }
}
