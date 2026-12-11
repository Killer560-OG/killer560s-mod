package com.killer560.hub.puzzlehud;

import com.killer560.hub.gui.tab.PuzzleHudTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Puzzle HUD. */
public final class PuzzleHudModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", PuzzleHudTab::new);
        ctx.config(PuzzleHudConfig::load);
        com.killer560.hub.puzzlehud.PuzzleHudFeature.register();
        HudElementRegistry.register(com.killer560.hub.puzzlehud.PuzzleHudFeature.HUD);
    }
}
