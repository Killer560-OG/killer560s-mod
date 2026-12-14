package com.killer560.hub;

import com.killer560.hub.gui.UiHooks;
import com.killer560.hub.gui.profit.ProfitScope;
import com.killer560.hub.gui.profit.ProfitTracker;
import com.killer560.hub.util.EspDepthTestHook;
import com.killer560.hub.util.TypingDetector;

import java.util.ArrayList;
import java.util.List;

/**
 * The features' answers to core's hooks, set before any feature registers. Every answer is a lambda, so no feature class
 * loads here. A feature that becomes a module takes its lines with it.
 */
final class FeatureHooks {

    private FeatureHooks() {
    }

    static void install() {
        // Each library's hooks only when it is in the jar.
        if (com.killer560.hub.modules.Modules.installed("lib-dungeon")) FeatureDungeonHooks.install();
        if (com.killer560.hub.modules.Modules.installed("lib-items")) FeatureItemHooks.install();
        if (com.killer560.hub.modules.Modules.installed("lib-inventory")) FeatureInventoryHooks.install();
        if (com.killer560.hub.modules.Modules.installed("lib-social")) FeatureSocialHooks.install();
        if (com.killer560.hub.modules.Modules.installed("lib-movement")) FeatureMovementHooks.install();
        if (com.killer560.hub.modules.Modules.installed("lib-market")) FeatureMarketHooks.install();
        FeatureActivities.install();
        FeatureAutoHooks.install();
        if (com.killer560.hub.modules.Modules.installed("livemap")) UiHooks.glyphGeneration = () -> com.killer560.hub.livemap.MapDrawCache.fontGeneration();
        if (com.killer560.hub.modules.Modules.installed("streamer")) UiHooks.hidesCheatUi = () -> com.killer560.hub.streamer.StreamerMode.hidesCheatUi();
        if (com.killer560.hub.modules.Modules.installed("itemrarity")) UiHooks.rarityBox = (graphics, stack, x, y, size) ->
                com.killer560.hub.itemrarity.ItemRarityFeature.drawBox(graphics, stack, x, y, size);
        if (com.killer560.hub.modules.Modules.installed("inventorysearch")) UiHooks.keepAbove = (screen, x, y, w, h) ->
                com.killer560.hub.inventorysearch.InventorySearchFeature.keepAbove(screen, x, y, w, h);
        if (com.killer560.hub.modules.Modules.installed("lib-items")) UiHooks.coverRect = (owner, x0, y0, x1, y1) ->
                com.killer560.hub.containercover.ContainerCover.coverRectOnCurrentScreen(owner, x0, y0, x1, y1);
        if (com.killer560.hub.modules.Modules.installed("lib-dungeon")) UiHooks.terminalTitle = title -> com.killer560.hub.terminals.TerminalType.match(title) != null;
        UiHooks.updates = new UiHooks.Updates() {
            @Override
            public void checkNow() {
                com.killer560.hub.gui.tab.AutoUpdateTab.checkNow(() -> { });
            }

            @Override
            public String statusLine() {
                return com.killer560.hub.gui.tab.AutoUpdateTab.statusLine();
            }
        };

        if (com.killer560.hub.modules.Modules.installed("trading")) TypingDetector.source(screen ->
                screen instanceof com.killer560.hub.auction.screen.AuctionHouseScreen ah && ah.isSearchFocused());
        if (com.killer560.hub.modules.Modules.installed("trading")) TypingDetector.source(screen -> com.killer560.hub.bazaar.BazaarView.isSearchFocused()
                && (com.killer560.hub.bazaar.BazaarReskin.isHiding(screen)
                || screen.getClass().getName().startsWith("com.killer560.hub.bazaar.")));
        if (com.killer560.hub.modules.Modules.installed("inventorysearch")) TypingDetector.source(screen -> com.killer560.hub.inventorysearch.InventorySearchFeature.isListening()
                && screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>);

        if (com.killer560.hub.modules.Modules.installed("secretwaypoints")) EspDepthTestHook.waypointDraw = (ctx, box, throughWalls) ->
                com.killer560.hub.secretwaypoints.SecretWaypointsRenderer.drawForTest(ctx, box, throughWalls);

        if (com.killer560.hub.modules.Modules.installed("profittracker")) ProfitTracker.installer = () -> com.killer560.hub.gui.profit.ProfitSources.install();
        if (com.killer560.hub.modules.Modules.installed("lib-market")) ProfitScope.skyblockProfile = () -> com.killer560.hub.pathfinding.ProfileTracker.profileName();
        ProfitScope.launcherAccounts = () -> {
            List<String[]> out = new ArrayList<>();
            for (var account : com.killer560.hub.accounts.core.LauncherAccounts.load()) {
                out.add(new String[]{account.name(), account.uuid()});
            }
            return out;
        };
        if (com.killer560.hub.modules.Modules.installed("croesus")) ProfitScope.onRename((oldName, newName) ->
                com.killer560.hub.croesus.CroesusProfitLog.renameModProfile(oldName, newName));
        if (com.killer560.hub.modules.Modules.installed("experiments")) ProfitScope.onRename((oldName, newName) ->
                com.killer560.hub.experiments.ExperimentsProfitTracker.renameModProfile(oldName, newName));
        if (BuildVariant.CHEAT_FEATURES_ENABLED && com.killer560.hub.modules.Modules.installed("profittracker")) {
            ProfitScope.onRename((oldName, newName) ->
                    com.killer560.hub.bazaarflip.BazaarFlipProfitLog.renameModProfile(oldName, newName));
        }
    }
}
