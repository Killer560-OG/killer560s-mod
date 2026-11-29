package com.killer560.hub.gui.tab;

import com.killer560.hub.endernodes.EnderNodes;

/** Ender Nodes settings: see {@link EnderNodes}. Every part has its own switch, all off by default. */
public class EnderNodesTab extends IslandFeatureTab {

    public EnderNodesTab() {
        super("Ender Nodes", EnderNodes.CFG, false, "Marks Ender Nodes in The End.");
    }

    @Override
    protected void rows(Rows r) {
        r.toggle("Highlight Boxes", "boxes");
        r.color("Box Color", "color", 0);
        r.toggle("Debug Messages", "debug");
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            r.header("Cheat", true);
            r.toggle("Through Walls", "throughWalls");
            r.toggle("Tracer Lines", "tracers");
            r.slider("Tracer Count", "tracerCount", v -> v == 1 ? "1 node" : v + " nodes");
            r.toggle("Path Line", "path");
        }
    }
}
