package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * A section header that opens and closes its section ({@code ▶ Title} closed, {@code ▼ Title} open). The caller owns
 * the open flag (keep it in the feature's config to survive a restart) and adds the section's widgets only when open.
 */
public final class CollapsibleSection {

    private static final int ROW = 18;
    private static final int GAP = 4;

    private CollapsibleSection() {
    }

    /**
     * Adds the header row at {@code (x, y)} and returns the y just below it. {@code cheatOnly} uses the red cheat header
     * ({@link SectionHeaders}), else the amber one. {@code onToggle} should flip the flag, persist it and rebuild the tab.
     */
    public static int header(List<AbstractWidget> widgets, int x, int y, int width, String title, boolean cheatOnly,
                             boolean open, Runnable onToggle) {
        String text = (open ? "▼ " : "▶ ") + SectionHeaders.prefix(cheatOnly) + title;
        widgets.add(SettingsButtonWidget.builder(Component.literal(text), btn -> onToggle.run())
                .bounds(x, y + 4, Math.max(1, width), ROW).build());
        return y + 4 + ROW + GAP;
    }
}
