package com.killer560.hub.gui.tab;

import com.killer560.hub.islands.AutoHarpFeature;

/** Auto Melody's Harp settings (cheat build only): see {@link AutoHarpFeature}. */
public class AutoHarpTab extends IslandFeatureTab {

    public AutoHarpTab() {
        super("Auto Melody's Harp", AutoHarpFeature.CFG, true, "Plays Melody's Harp for you.");
    }

    @Override
    protected void rows(Rows r) {
        r.toggle("Auto Detect Lag", "detectLag");
        r.toggle("Auto Detect Ping", "detectPing");
        r.slider("Click Offset", "offset", v -> (v > 0 ? "+" : "") + v + " ms");
        r.toggle("Restart on Miss", "restartOnMiss");
        r.toggle("Perfect All Songs", "perfectAll");
        r.toggle("Repeat Song", "repeat");
        r.cycle("Count", "count", 2, i -> i == 0 ? "Runs This Session" : "Total Completions");
        r.number("Stop At (0 = Never)", "stopAt");
        r.toggle("Count Only 100% Runs", "perfectOnly");
        r.when("Repeat Song", "Count", "Stop At (0 = Never)", "Count Only 100% Runs");
    }
}
