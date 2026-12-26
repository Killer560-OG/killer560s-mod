package com.killer560.hub.blink;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.BlinkTab;
import com.killer560.hub.gui.tab.InventoryWalkTab;
import com.killer560.hub.invwalk.InventoryWalkConfig;
import com.killer560.hub.invwalk.InventoryWalkFeature;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.pathfinding.MoveHooks;
import com.killer560.hub.util.AutoHooks;

/** Blink and Inventory Walk (they name each other, so one module). Cheat only. */
public final class BlinkModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("invwalk", "skyblock/invwalk");
        ctx.menuFile();
        ctx.config(InventoryWalkConfig::load);
        AutoHooks.serverStill = InventoryWalkFeature::serverHasStillInput;
        MoveHooks.blinkHolding = BlinkFeature::isHolding;
        MoveHooks.invWalkHeld = InventoryWalkFeature::heldNow;
        AutoHooks.usesWait = InventoryWalkFeature::usesWait;
        com.killer560.hub.util.ModScreens.walkInventory = InventoryWalkFeature::keepsRoutes;
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", BlinkTab::new);
            ctx.card("Misc", InventoryWalkTab::new);
            BlinkFeature.register();
            InventoryWalkFeature.register();
        }
    }
}
