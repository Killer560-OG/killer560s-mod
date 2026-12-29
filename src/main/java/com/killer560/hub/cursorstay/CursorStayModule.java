package com.killer560.hub.cursorstay;

import com.killer560.hub.gui.tab.CursorStayTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Keep Cursor Position. */
public final class CursorStayModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.path("cursorstay", "interface/cursorstay");
        ctx.card("Misc", CursorStayTab::new);
        for (String typed : new String[]{"mouse position", "cursor reset", "mouse reset", "cursor middle", "mouse middle", "cursor jump"}) {
            ctx.searchAlias(typed, "keep cursor position");
        }
    }
}
