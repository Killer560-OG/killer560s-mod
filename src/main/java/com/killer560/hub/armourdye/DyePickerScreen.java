package com.killer560.hub.armourdye;

import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;

import java.util.List;
import java.util.function.IntConsumer;

/** The Dye list of the Custom Color page ({@link HypixelDyes}). Left click hands the dye's ARGB color to {@code
 *  onPick}; on an animated dye right click picks the second color. */
public final class DyePickerScreen extends WindowScreen {

    private final IntConsumer onPick;
    /** Clear Dye, or null. */
    private final Runnable onClear;
    private final List<HypixelDyes.Dye> dyes = HypixelDyes.all();

    private final RowList list = new RowList(TEXT_ROW_H) {
        @Override
        protected int size() {
            return dyes.size();
        }

        @Override
        protected String empty() {
            return "";
        }

        @Override
        protected boolean clickRow(int i, MouseButtonEvent event) {
            int button = McInput.button(event);
            if (button > 1) {
                return false;
            }
            HypixelDyes.Dye dye = dyes.get(i);
            onPick.accept(0xFF000000 | (button == 1 && dye.animated() ? dye.to() : dye.from()));
            onClose();
            return true;
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            HypixelDyes.Dye dye = dyes.get(i);
            g.fill(x + 6, y + 3, x + 18, y + 14, 0xFF000000 | dye.from());
            if (dye.animated()) {
                // Both colors, split down the middle: left click takes the left one, right click the right one.
                g.fill(x + 12, y + 3, x + 18, y + 14, 0xFF000000 | dye.to());
            }
            ScreenChrome.text(g, MenuStyle.ellipsize(dye.animated() ? dye.name() + " (animated)" : dye.name(), w - 30),
                    x + 24, y + 5, hover ? MenuStyle.OR_HOVER : MenuStyle.TXT);
        }
    };

    public DyePickerScreen(Screen parent, IntConsumer onPick) {
        this(parent, onPick, null);
    }

    public DyePickerScreen(Screen parent, IntConsumer onPick, Runnable onClear) {
        super("Dyes", parent, 310, 280);
        this.onPick = onPick;
        this.onClear = onClear;
    }

    @Override
    protected String heading() {
        return "Dyes (" + dyes.size() + ")";
    }

    @Override
    protected void build() {
        label("Animated: left click first color, right click second", left, top);
        if (onClear != null) {
            button("Clear Dye", null, right - 72, footer(CONTROL_H), 72, () -> {
                onClear.run();
                onClose();
            });
        }
        int y = top + LABEL_H + GAP;
        list.place(left, y, inner, bottom - y);
    }

    @Override
    public String themeId() {
        return "custom_items";
    }
}
