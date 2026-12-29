package com.killer560.hub.gui.tab;

import com.killer560.hub.cursorstay.CursorStay;

/** Keep Cursor Position (Misc), see {@link CursorStay}. */
public class CursorStayTab extends IslandFeatureTab {

    public CursorStayTab() {
        super("Keep Cursor Position", CursorStay.CFG, false, "Mouse stays between menus.");
    }

    @Override
    protected void rows(Rows r) {
        r.slider("Longest Gap", "gap", v -> v / 10 + "." + v % 10 + " s");
    }
}
