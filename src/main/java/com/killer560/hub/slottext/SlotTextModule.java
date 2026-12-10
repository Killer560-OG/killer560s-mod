package com.killer560.hub.slottext;

import com.killer560.hub.gui.tab.SlotTextTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import java.util.Locale;

/** Slot Text. Its per-kind hover texts come from the enum. */
public final class SlotTextModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", SlotTextTab::new);
        ctx.config(SlotTextConfig::load);
        for (SlotTextType t : SlotTextType.values()) {
            ctx.tooltip("slot text/" + t.label.toLowerCase(Locale.ROOT), t.description);
        }
    }
}
