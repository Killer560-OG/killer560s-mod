package com.killer560.hub.gui;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.tab.FlipperTab;
import com.killer560.hub.gui.tab.KeyCaptureTab;
import com.killer560.hub.util.KeyUtil;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;

/** The Flipper menu: every Bazaar and Auction House advisor and flipper setting in one scrolling panel
 *  ({@link FlipperTab.Sections}), opened from the Flipper card. */
public class FlipperScreen extends Screen implements MenuThemedScreen {

    private static final int PAD = 10;
    private static final int TOP = 26;
    private static final int FOOT = 30;

    private final Screen parent;
    private final FlipperTab.Sections sections = new FlipperTab.Sections();
    private List<AbstractWidget> rows = List.of();
    private int[] baseY = new int[0];
    private int panelX, panelY, panelW, panelH;
    private int contentH;
    private int scroll;

    public FlipperScreen(Screen parent) {
        super(Component.literal("Flipper"));
        this.parent = parent;
    }

    @Override
    public int[] themedPanelBounds() {
        return new int[]{panelX, panelY, panelW, panelH};
    }

    /** The setting rows as built (the testkit reads and presses them). */
    public List<AbstractWidget> rows() {
        return rows;
    }

    private int viewH() {
        return panelH - TOP - FOOT;
    }

    @Override
    protected void init() {
        panelW = Math.min(340, this.width - 20);
        panelH = this.height - 30;
        panelX = (this.width - panelW) / 2;
        panelY = 15;
        rows = sections.build(panelX + PAD, 0, panelW - PAD * 2 - 6, this::rebuildWidgets);
        baseY = new int[rows.size()];
        contentH = 0;
        for (int i = 0; i < baseY.length; i++) {
            AbstractWidget w = rows.get(i);
            baseY[i] = w.getY();
            contentH = Math.max(contentH, w.getY() + w.getHeight());
            String tip = SettingTooltips.describe(sections.owner(w), w, w.getMessage().getString());
            this.addRenderableWidget(tip == null ? w : ScreenTip.tip(w, tip));
        }
        place();
        this.addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal("Done"), btn -> onClose())
                .bounds(panelX + PAD, panelY + panelH - FOOT + 5, panelW - PAD * 2, 20).build(), "Closes this menu and goes back."));
    }

    /** Puts each row at its scrolled place; one that does not fit whole in the view is hidden. */
    private void place() {
        scroll = Math.max(0, Math.min(Math.max(0, contentH - viewH()), scroll));
        int top = panelY + TOP;
        for (int i = 0; i < baseY.length; i++) {
            AbstractWidget w = rows.get(i);
            int y = top + baseY[i] - scroll;
            w.setY(y);
            w.visible = y >= top && y + w.getHeight() <= top + viewH();
        }
    }

    private KeyCaptureTab listening() {
        KeyCaptureTab own = sections.listening();
        return own != null ? own : ModuleKeybinds.listening("AhAdvisorTab");
    }

    @Override
    public boolean keyPressed(KeyEvent keyEvent) {
        KeyCaptureTab listening = listening();
        if (listening != null) {
            listening.onKeyCaptured(KeyUtil.captured(McInput.key(keyEvent)));
            rebuildWidgets();
            return true;
        }
        return super.keyPressed(keyEvent);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        KeyCaptureTab listening = listening();
        if (listening != null && listening.supportsMouseCapture()) {
            listening.onMouseCaptured(McInput.button(event));
            rebuildWidgets();
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (contentH > viewH()) {
            scroll -= (int) Math.round(scrollY * 22);
            place();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        ScreenChrome.backdrop(graphics, this.width, this.height);
        ScreenChrome.frame(graphics, panelX, panelY, panelW, panelH);
        ScreenChrome.headerBar(graphics, panelX, panelY, panelW);
        ScreenChrome.titleCentred(graphics, this.title.getString(), panelX + panelW / 2, panelY + 6, false);
        if (contentH > viewH()) {
            ScreenChrome.scrollbar(graphics, panelX + panelW - PAD - 2, panelY + TOP, viewH(), scroll, contentH - viewH(), viewH());
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        sections.cancelKeyCapture();
        ModuleKeybinds.cancelCapture();
        McCompat.setScreen(this.minecraft, parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
