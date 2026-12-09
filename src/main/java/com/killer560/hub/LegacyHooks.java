package com.killer560.hub;

import com.killer560.hub.gui.UiHooks;
import com.killer560.hub.gui.profit.ProfitScope;
import com.killer560.hub.gui.profit.ProfitTracker;
import com.killer560.hub.hud.GuiOverlays;
import com.killer560.hub.util.EspDepthTestHook;
import com.killer560.hub.util.TypingDetector;

import java.util.ArrayList;
import java.util.List;

/**
 * The features' answers to core's hooks, set before any feature registers. Every answer is a lambda, so no feature class
 * loads here. A feature that becomes a module takes its lines with it.
 */
final class LegacyHooks {

    private LegacyHooks() {
    }

    static void install() {
        LegacyDungeonHooks.install();
        LegacyItemHooks.install();
        LegacySocialHooks.install();
        LegacyMovementHooks.install();
        LegacyMarketHooks.install();
        LegacyActivities.install();
        LegacyAutoHooks.install();
        com.killer560.hub.playerstats.StatsHudImpl.install();
        com.killer560.hub.gui.tab.MenuCategories.legacyCards = out -> com.killer560.hub.gui.tab.LegacyMenu.categories(out);
        com.killer560.hub.gui.tab.HomeTab.extraCards = cards -> com.killer560.hub.gui.tab.LegacyMenu.homeCards(cards);
        com.killer560.hub.gui.tab.HomeMainTab.rows = (slot, x, y, width) ->
                com.killer560.hub.gui.tab.LegacyMenu.homeRows(slot, x, y, width);
        UiHooks.fontVersion = () -> com.killer560.hub.fonts.FontConfig.version();
        UiHooks.glyphGeneration = () -> com.killer560.hub.livemap.MapDrawCache.fontGeneration();
        UiHooks.hidesCheatUi = () -> com.killer560.hub.streamer.StreamerMode.hidesCheatUi();
        UiHooks.titleColours = () -> com.killer560.hub.mainmenu.TitleScreenLooks.menuColours();
        UiHooks.rarityBox = (graphics, stack, x, y, size) ->
                com.killer560.hub.itemrarity.ItemRarityFeature.drawBox(graphics, stack, x, y, size);
        UiHooks.keepAbove = (screen, x, y, w, h) ->
                com.killer560.hub.inventorysearch.InventorySearchFeature.keepAbove(screen, x, y, w, h);
        UiHooks.coverRect = (owner, x0, y0, x1, y1) ->
                com.killer560.hub.containercover.ContainerCover.coverRectOnCurrentScreen(owner, x0, y0, x1, y1);
        UiHooks.terminalTitle = title -> com.killer560.hub.terminals.TerminalType.match(title) != null;
        UiHooks.sceneChip = new UiHooks.SceneChip() {
            @Override
            public String[] labels() {
                var modes = com.killer560.hub.mainmenu.MainMenuThemeConfig.SceneMode.values();
                String[] out = new String[modes.length];
                for (int i = 0; i < modes.length; i++) {
                    out[i] = modes[i].label;
                }
                return out;
            }

            @Override
            public String label() {
                return com.killer560.hub.mainmenu.MainMenuThemeConfig.getInstance().getSceneMode().label;
            }

            @Override
            public void step(int dir) {
                var c = com.killer560.hub.mainmenu.MainMenuThemeConfig.getInstance();
                c.setSceneMode(com.killer560.hub.gui.SettingsButtonWidget.step(c.getSceneMode(), dir));
                c.save();
            }
        };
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

        TypingDetector.source(screen ->
                screen instanceof com.killer560.hub.auction.screen.AuctionHouseScreen ah && ah.isSearchFocused());
        TypingDetector.source(screen -> com.killer560.hub.bazaar.BazaarView.isSearchFocused()
                && (com.killer560.hub.bazaar.BazaarReskin.isHiding(screen)
                || screen.getClass().getName().startsWith("com.killer560.hub.bazaar.")));
        TypingDetector.source(screen -> com.killer560.hub.inventorysearch.InventorySearchFeature.isListening()
                && screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>);

        GuiOverlays.overlay("gif_player", graphics -> com.killer560.hub.gifplayer.GifPlayerFeature.renderOverlay(graphics));
        GuiOverlays.overlay("dvd", graphics -> com.killer560.hub.dvd.DvdFeature.renderOverlay(graphics));
        EspDepthTestHook.waypointDraw = (ctx, box, throughWalls) ->
                com.killer560.hub.secretwaypoints.SecretWaypointsRenderer.drawForTest(ctx, box, throughWalls);

        ProfitTracker.installer = () -> com.killer560.hub.gui.profit.ProfitSources.install();
        ProfitScope.skyblockProfile = () -> com.killer560.hub.pathfinding.ProfileTracker.profileName();
        ProfitScope.launcherAccounts = () -> {
            List<String[]> out = new ArrayList<>();
            for (var account : com.killer560.hub.accounts.core.LauncherAccounts.load()) {
                out.add(new String[]{account.name(), account.uuid()});
            }
            return out;
        };
        ProfitScope.onRename((oldName, newName) ->
                com.killer560.hub.croesus.CroesusProfitLog.renameModProfile(oldName, newName));
        ProfitScope.onRename((oldName, newName) ->
                com.killer560.hub.experiments.ExperimentsProfitTracker.renameModProfile(oldName, newName));
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ProfitScope.onRename((oldName, newName) ->
                    com.killer560.hub.bazaarflip.BazaarFlipProfitLog.renameModProfile(oldName, newName));
        }
    }
}
