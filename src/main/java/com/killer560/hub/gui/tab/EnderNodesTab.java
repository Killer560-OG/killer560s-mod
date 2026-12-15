package com.killer560.hub.gui.tab;

import com.killer560.hub.endernodes.EnderNodes;

/** Ender Nodes settings: see {@link EnderNodes}. Every part has its own switch, all off by default. */
public class EnderNodesTab extends IslandFeatureTab {

    private static final String[] STYLES = {"Outline", "Fill", "Fill + Outline"};

    public EnderNodesTab() {
        super("Ender Nodes", EnderNodes.CFG, false, "Marks Ender Nodes in The End.");
    }

    @Override
    protected void rows(Rows r) {
        r.toggle("Highlight Boxes", "boxes");
        r.cycle("Box Style", "style", STYLES.length, i -> STYLES[i]);
        r.slider("Fill Opacity", "fillOpacity", "%");
        r.autoColor("Box Color", "color", () -> EnderNodes.color("color"));
        r.toggle("Tracer Lines", "tracers");
        r.slider("Tracer Count", "tracerCount", v -> v == 1 ? "1 node" : v + " nodes");
        r.toggle("Path Line", "path");
        r.autoColor("Path Color", "pathColor", () -> EnderNodes.color("pathColor"));
        r.toggle("Hide Node Particles", "hideParticles");
        r.toggle("Debug Messages", "debug");
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            r.header("Cheat", true);
            r.toggle("Through Walls", "throughWalls");
        }
        r.resetColors("Reset Colors to Default", "color", "pathColor");
        r.when(cfg.on("boxes"), "Highlight Boxes", "Box Style", "Fill Opacity");
        r.when(cfg.on("boxes") || cfg.on("tracers"), "Highlight Boxes|Tracer Lines", "Box Color");
        r.when(cfg.on("tracers"), "Tracer Lines", "Tracer Count");
        r.when(cfg.on("path"), "Path Line", "Path Color");
    }
}
