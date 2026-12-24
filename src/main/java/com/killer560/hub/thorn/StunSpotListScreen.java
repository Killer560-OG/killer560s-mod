package com.killer560.hub.thorn;

import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

import java.util.List;

/** Every saved stun spot with its own Remove button; opened from the Thorn tab. */
public final class StunSpotListScreen extends WindowScreen {

    private static final int REMOVE_W = 54;

    private final RowList list = new RowList(26) {
        @Override
        protected int size() {
            return spots().size();
        }

        @Override
        protected String empty() {
            return "No stun spots saved.";
        }

        @Override
        protected void buildRow(int i, int x, int y, int w) {
            danger("Remove", "Deletes this stun spot. Saved at once.", x + w - REMOVE_W - 2, y, REMOVE_W, () -> {
                ThornConfig cfg = ThornConfig.getInstance();
                cfg.removeStunSpot(i);
                cfg.save();
                rebuildWidgets();
            });
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            ThornConfig.StunSpot s = spots().get(i);
            int room = w - REMOVE_W - 14;
            ScreenChrome.text(g, MenuStyle.ellipsize((i + 1) + ". " + s.label() + "  " + (int) Math.floor(s.x()) + ", "
                    + (int) Math.floor(s.y()) + ", " + (int) Math.floor(s.z()) + "  (" + s.floor() + ")", room), x + 6, y + 4, MenuStyle.TXT);
            ScreenChrome.text(g, MenuStyle.ellipsize("Adaptive: " + classes(i), room), x + 6, y + 14, MenuStyle.DIM);
        }
    };

    public StunSpotListScreen(Screen parent) {
        super("Stun Spots", parent, 340, 254);
    }

    @Override
    protected void build() {
        list.place(left, top, inner, bottom - top);
    }

    @Override
    protected String headerNote() {
        return spots().size() + " saved";
    }

    @Override
    protected String backTip() {
        return "Goes back to the Thorn settings.";
    }

    private static List<ThornConfig.StunSpot> spots() {
        return ThornConfig.getInstance().getStunSpots();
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
}
