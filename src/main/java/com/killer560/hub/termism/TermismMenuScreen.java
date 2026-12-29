package com.killer560.hub.termism;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.terminals.TerminalType;
import net.minecraft.client.gui.screens.Screen;

import java.util.List;
import java.util.Random;

/** Entry menu for Termism (practice mode), opened via {@code /termism} or a settings button: a Random button and one
 *  per terminal type. Melody has its own button (a timing puzzle, no solver) but is excluded from
 *  {@link #PRACTICE_TYPES} so Random/New Puzzle never picks it. */
public class TermismMenuScreen extends WindowScreen {

    /** The Theme setting this screen follows (ScreenThemes; "Theme Default" = the menu's theme). */
    public static final String THEME_ID = "termism";

    // Package-visible so TermismPracticeScreen's New Puzzle reroll reuses the same never-Melody pool.
    static final List<TerminalType> PRACTICE_TYPES = List.of(
            TerminalType.PANES, TerminalType.RUBIX, TerminalType.NUMBERS,
            TerminalType.STARTS_WITH, TerminalType.SELECT
    );

    private final Random random = new Random();

    public TermismMenuScreen(Screen parent) {
        super("Termism - Terminal Practice", parent, 260,
                CONTENT_Y + CONTROL_H + PAD + (PRACTICE_TYPES.size() + 1) * (CONTROL_H + GAP) + PAD);
    }

    @Override
    protected void build() {
        int y = top;
        primary("Random", "Opens a practice terminal of a random type.", left, y, inner,
                () -> open(PRACTICE_TYPES.get(random.nextInt(PRACTICE_TYPES.size()))));
        y += CONTROL_H + PAD + GAP; // Random stands clear of the terminals
        for (TerminalType type : PRACTICE_TYPES) {
            button(type.displayName(), "Opens a practice " + type.displayName() + " terminal.", left, y, inner, () -> open(type));
            y += CONTROL_H + GAP;
        }
        // Outside PRACTICE_TYPES on purpose: never reachable via Random or New Puzzle.
        button(TerminalType.MELODY.displayName(), "Opens a practice Melody terminal. Random never picks this one.", left, y, inner,
                () -> open(TerminalType.MELODY));
    }

    private void open(TerminalType type) {
        McCompat.setScreen(this.minecraft, new TermismPracticeScreen(this, type));
    }

    @Override
    public String themeId() {
        return THEME_ID;
    }
}
