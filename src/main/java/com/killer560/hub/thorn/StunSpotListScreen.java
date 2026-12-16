package com.killer560.hub.thorn;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/** Every saved stun spot with its own Remove button; opened from the Thorn tab. */
public final class StunSpotListScreen extends Screen implements MenuThemedScreen {

    private static final int ROW_H = 24;
    private static final int PAD = 8;
    private static final int REMOVE_W = 54;
    private static final int LIST_TOP = 24;
    private static final int FOOTER_H = 16;

    private final Screen parent;
    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int rows;
    private int scroll;

    public StunSpotListScreen(Screen parent) {
        super(Component.literal("Stun Spots"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        panelW = Math.min(320, this.width - 8);
        panelH = Math.min(240, this.height - 8);
        panelX = (this.width - panelW) / 2;
        panelY = Math.max(2, (this.height - panelH) / 2);
        rows = Math.max(1, (panelH - LIST_TOP - FOOTER_H) / ROW_H);
        ThornConfig cfg = ThornConfig.getInstance();
        int count = cfg.getStunSpots().size();
        scroll = Math.max(0, Math.min(scroll, count - rows));
        for (int row = 0; row < rows && scroll + row < count; row++) {
            int index = scroll + row;
            addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal("Remove"), b -> {
                        cfg.removeStunSpot(index);
                        cfg.save();
                        rebuildWidgets();
                    }).bounds(panelX + panelW - PAD - REMOVE_W, panelY + LIST_TOP + row * ROW_H + 3, REMOVE_W, 18).build(),
                    "Deletes this stun spot. Saved at once."));
        }
        addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal("Back"), b -> onClose())
                .bounds(panelX + panelW - 52, panelY + 3, 44, 14).build(), "Goes back to the Thorn settings."));
    }

    /** The classes Class Adaptive Spots gives the spot at this place in the list. */
    private static String classes(int index) {
        StringBuilder out = new StringBuilder();
        for (DungeonClass cls : DungeonClass.values()) {
            for (int pick : StunSpotWaypoints.picks(cls)) {
                if (pick == index) out.append(out.isEmpty() ? "" : ", ").append(cls.displayName());
            }
        }
        return out.isEmpty() ? "no class" : out.toString();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        ScreenChrome.backdrop(graphics, this.width, this.height);
        ScreenChrome.frame(graphics, panelX, panelY, panelW, panelH);
        ScreenChrome.headerBar(graphics, panelX + 3, panelY + 2, panelW - 6, 16, "Stun Spots");
        List<ThornConfig.StunSpot> spots = ThornConfig.getInstance().getStunSpots();
        int textW = panelW - PAD * 2 - REMOVE_W - 8;
        for (int row = 0; row < rows && scroll + row < spots.size(); row++) {
            int index = scroll + row;
            ThornConfig.StunSpot s = spots.get(index);
            int ry = panelY + LIST_TOP + row * ROW_H;
            ScreenChrome.row(graphics, panelX + PAD, ry, panelW - PAD * 2, ROW_H, false, false, row % 2 == 1);
            String top = (index + 1) + ". " + s.label() + "  " + (int) Math.floor(s.x()) + ", " + (int) Math.floor(s.y())
                    + ", " + (int) Math.floor(s.z()) + "  (" + s.floor() + ")";
            MenuStyle.text(graphics, ScreenChrome.readable(this.font.plainSubstrByWidth(top, textW)), panelX + PAD + 4, ry + 3, MenuStyle.TXT);
            MenuStyle.text(graphics, this.font.plainSubstrByWidth("Adaptive: " + classes(index), textW), panelX + PAD + 4, ry + 13, MenuStyle.DIM);
        }
        if (spots.isEmpty()) {
            MenuStyle.text(graphics, "No stun spots saved.", panelX + PAD, panelY + LIST_TOP + 4, MenuStyle.DIM);
        }
        MenuStyle.text(graphics, spots.size() + " saved" + (spots.size() > rows ? " (scroll for more)" : ""),
                panelX + PAD, panelY + panelH - 12, MenuStyle.DIM);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        scroll -= (int) Math.signum(scrollY);
        rebuildWidgets();
        return true;
    }

    @Override
    public void onClose() {
        McCompat.setScreen(this.minecraft, parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public int[] themedPanelBounds() {
        return new int[]{panelX, panelY, panelW, panelH};
    }
}
