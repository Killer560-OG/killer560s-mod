package com.killer560.hub.runedisabler;

import com.killer560.hub.gui.tab.RuneDisablerTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.runedisabler.Rune.Place;

import java.util.Locale;

/** Rune Disabler. Its per-rune hover texts come from the enum. */
public final class RuneDisablerModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Cosmetics", RuneDisablerTab::new);
        for (String typed : new String[]{"hide runes", "rune hider", "rune effects", "rune particles", "disable runes"}) {
            ctx.searchAlias(typed, "rune disabler");
        }
        for (Rune r : Rune.ALL) {
            ctx.tooltip("rune disabler/" + r.label.toLowerCase(Locale.ROOT) + " rune", hover(r));
        }
        RuneDisabler.register();
    }

    /** What the rune draws, and how sure hiding it is. */
    private static String hover(Rune r) {
        if (!r.offered()) {
            return "A " + r.place.item + " rune. Nothing public says what it draws, so it cannot be turned off until its effect has been recorded in the game.";
        }
        String text = r.what + ", from a rune on " + (r.place == Place.FEET ? "" : "a ") + r.place.item + ". OFF hides it. ";
        if (!r.named) {
            return text + "Only your own: its particles have not been recorded yet, so every colored, item, block, leaf or snow particle in its place is hidden while you have the rune.";
        }
        text += "Yours is known by the rune on your item. ";
        if (r.place == Place.CHOP) {
            text += "Other players' are left alone.";
        } else {
            StringBuilder same = new StringBuilder();
            for (Rune o : Rune.ALL) {
                if (o != r && o.place == r.place && o.named && (o.looks & r.looks) != 0) {
                    same.append(same.isEmpty() ? "" : ", ").append(o.label);
                }
            }
            text += "Other players' are known by their look" + (same.isEmpty() ? "." : ", so these go with it: " + same + ".");
        }
        return text + ((r.looks & Looks.FIREWORK) != 0 ? " White sparkles stay in dungeons, where the mage beam is made of them." : "");
    }
}
