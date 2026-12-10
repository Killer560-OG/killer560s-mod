package com.killer560.hub.playerstats;

import com.killer560.hub.gui.tab.HealthAndManaBarsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.pathfinding.MoveHooks;
import net.minecraft.world.item.ItemStack;

/** Health and Mana Bars, and the mana figure the movement features read. */
public final class PlayerStatsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("HUD", HealthAndManaBarsTab::new);
        ctx.config(PlayerStatsConfig::load);
        StatsHudImpl.install();
        MoveHooks.mana = new MoveHooks.Mana() {
            @Override public long now() { return PlayerStatsFeature.manaNow(); }
            @Override public boolean barSaysShort() { return PlayerStatsFeature.manaShortNow(); }
            @Override public long cost(ItemStack held) { return PlayerStatsFeature.abilityCost(held, true); }
        };
        PlayerStatsFeature.register();
        StatElements.registerAll();
    }
}
