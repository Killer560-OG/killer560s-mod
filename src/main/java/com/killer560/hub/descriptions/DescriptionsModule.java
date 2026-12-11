package com.killer560.hub.descriptions;

import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Descriptions: the Home card that hides the one-line card and HUD editor descriptions. Without the module they always show. */
public final class DescriptionsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.homeCard(20, com.killer560.hub.gui.tab.DescriptionsTab::new);
        ctx.tooltip("descriptions", "Show or hide the one-line descriptions: on the feature cards in this menu, and the hint lines in the HUD editor. The longer hover text stays either way.");
        ctx.tooltip("descriptions/descriptions", "Off hides every card description and HUD editor hint, whatever the two rows below say.");
        ctx.tooltip("descriptions/show descriptions", "Off hides the one-line description under each feature card's name. Hover a card for the longer text.");
        ctx.tooltip("descriptions/show editor descriptions", "Off hides the hint line at the top of the HUD editor (drag, resize, scroll, Esc). The line saying why the editor is empty stays.");
    }
}
