package com.killer560.hub.termism;

import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.terminals.TerminalType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Random;
import com.killer560.hub.compat.McCompat;

/** Entry menu for Termism (practice mode), opened via {@code /termism} or a settings button: a Random button and one
 *  per terminal type. Melody has its own button (a timing puzzle, no solver) but is excluded from
 *  {@link #PRACTICE_TYPES} so Random/New Puzzle never picks it. */
public class TermismMenuScreen extends Screen implements com.killer560.hub.gui.MenuThemedScreen {

    /** The Theme setting this screen follows (ScreenThemes; "Theme Default" = the menu's theme). */
    public static final String THEME_ID = "termism";

    @Override
    public String themeId() { return THEME_ID; }

    /** {x, y, w, h} of the themed panel as last drawn (the testkit samples it). */
    private int[] themedBounds = new int[4];

    @Override
    public int[] themedPanelBounds() { return themedBounds.clone(); }

    // Package-visible so TermismPracticeScreen's New Puzzle reroll reuses the same never-Melody pool.
    static final List<TerminalType> PRACTICE_TYPES = List.of(
            TerminalType.PANES, TerminalType.RUBIX, TerminalType.NUMBERS,
            TerminalType.STARTS_WITH, TerminalType.SELECT
    );

    private final Screen parent;
    private final Random random = new Random();

    public TermismMenuScreen(Screen parent) {
        super(Component.literal("Termism"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int width = 220;
        int x = this.width / 2 - width / 2;
        int y = this.height / 2 - 124;

        this.addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal("§6Random"), btn ->
                        open(PRACTICE_TYPES.get(random.nextInt(PRACTICE_TYPES.size()))))
                .bounds(x, y, width, 20).build(), "Opens a practice terminal of a random type."));
        y += 34;

        for (TerminalType type : PRACTICE_TYPES) {
            this.addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal(type.displayName()), btn -> open(type))
                    .bounds(x, y, width, 20).build(), "Opens a practice " + type.displayName() + " terminal."));
            y += 24;
        }
        // Outside PRACTICE_TYPES on purpose: never reachable via Random or New Puzzle.
        this.addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal(TerminalType.MELODY.displayName()), btn -> open(TerminalType.MELODY))
                .bounds(x, y, width, 20).build(), "Opens a practice Melody terminal. Random never picks this one."));
        y += 38;

        this.addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal("Done"), btn -> onClose())
                .bounds(x, y, width, 20).build(), "Closes the terminal practice menu."));
    }

    private void open(TerminalType type) { McCompat.setScreen(Minecraft.getInstance(), new TermismPracticeScreen(this, type)); }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // The menu theme: a panel round the list with the title in its header bar.
        ScreenChrome.backdrop(graphics, this.width, this.height);
        int px = this.width / 2 - 130;
        int py = this.height / 2 - 152;
        themedBounds = new int[]{px, py, 260, 252};
        ScreenChrome.frame(graphics, px, py, 260, 252);
        ScreenChrome.headerBar(graphics, px, py, 260);
        ScreenChrome.titleCentred(graphics, "Termism - Terminal Practice", this.width / 2, this.height / 2 - 142, false);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() { McCompat.setScreen(this.minecraft, parent); }

    @Override
    public boolean isPauseScreen() { return false; }
}
