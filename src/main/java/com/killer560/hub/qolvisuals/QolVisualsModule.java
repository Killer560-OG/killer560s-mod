package com.killer560.hub.qolvisuals;

import com.killer560.hub.gui.tab.QolVisualsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** QoL Visuals' registration point: its menu card, config reload and texts. The render hooks are the mixins in {@code qolvisuals.mixin}. */
public final class QolVisualsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("qolvisuals", "interface/qolvisuals");
        ctx.config(QolVisualsConfig::load);
        ctx.card("HUD", QolVisualsTab::new);
        ctx.blurb("QolVisualsTab", "Draw less: range limits and hiders.");
        ctx.searchAlias("name tag range", "qol visuals");
        ctx.searchAlias("armor stand range", "qol visuals");
        ctx.searchAlias("nametag distance", "qol visuals");
        ctx.searchAlias("damage tilt", "qol visuals");
        ctx.searchAlias("hurt camera", "qol visuals");
        ctx.searchAlias("particles", "qol visuals");
        ctx.searchAlias("underwater", "qol visuals");
        ctx.tooltip("qol visuals", "Draws less to save frames and clear the view: range limits for name tags and armor stands and switches for some particles and screen effects. Only changes how the game draws; nothing is sent.");
        ctx.tooltip("name tag range", "Stops drawing name tags farther than this many blocks, measured to the nearest edge of the mob or player. The right end is no limit. Features that read the mob itself, such as Dungeon Mob Highlight, still work.");
        ctx.tooltip("armor stand range", "Stops drawing armor stands farther than this many blocks, measured to the nearest edge. SkyBlock mob names ride on invisible armor stands, so this also removes those names. The right end is no limit.");
        ctx.tooltip("hide explosions", "Hides explosion and explosion emitter particles.");
        ctx.tooltip("hide potion swirls", "Hides the swirls from potion effects and witch magic.");
        ctx.tooltip("hide fireworks", "Hides firework sparks and flashes.");
        ctx.tooltip("hide portal and enchant glyphs", "Hides portal particles and the glyphs that fly from enchanting tables.");
        ctx.tooltip("hide splashes", "Hides water splash particles.");
        ctx.tooltip("no damage tilt", "Stops the camera shaking when you take damage.");
        ctx.tooltip("no underwater tint", "Removes the blue screen tint while your head is underwater.");
        ctx.tooltip("see out of blocks", "Removes the dark screen overlay drawn when your head is inside a block.");
    }
}
