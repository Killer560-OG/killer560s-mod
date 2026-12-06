package com.killer560.hub.mining;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.ModuleKeybinds;
import com.killer560.hub.gui.profit.MiningProfitScreen;
import com.killer560.hub.gui.profit.NucleusProfitScreen;
import com.killer560.hub.gui.profit.ProfitPanels;
import com.killer560.hub.gui.profit.ProfitTracker;
import com.killer560.hub.gui.tab.MiningQolTab;
import com.killer560.hub.mining.nucleus.NucleusRunProfitTracker;
import com.killer560.hub.mining.profit.MiningItemPricer;
import com.killer560.hub.mining.profit.MiningProfitConfig;
import com.killer560.hub.mining.profit.MiningProfitTracker;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.util.AutoHooks;
import com.killer560.hub.util.MiningHooks;
import com.killer560.hub.util.RemoveFor20;
import com.killer560.hub.hud.HudElementRegistry;

/** The Mining category: Mining QoL, Powder Mining, the Crystal Hollows and Glacite features, Commission Block Colors and Mineshaft. */
public final class MiningModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        if (!RemoveFor20.ACTIVE) {
            return;
        }
        MiningHooks.treasureDig = p -> com.killer560.hub.powdermining.TreasureChests.onDigSent(p);
        MiningHooks.treasureUse = p -> com.killer560.hub.powdermining.TreasureChests.onUseBlock(p);
        MiningHooks.glowColor = e -> com.killer560.hub.miningqol.CommissionMobs.glowColor(e);
        MiningHooks.shouldGlow = e -> com.killer560.hub.miningqol.CommissionMobs.shouldGlow(e);
        MiningHooks.compassParticle = (packet, now) -> com.killer560.hub.mining.compass.WishingCompassSolver.onParticlePacket(packet, now);
        MiningHooks.powderSound = s -> com.killer560.hub.powdermining.PowderBreakSound.replace(s);
        MiningHooks.hideTreasureUncovered = () -> com.killer560.hub.powdermining.PowderMiningConfig.getInstance().isHideTreasureUncovered();
        MiningHooks.wantsLobbyRoom = () -> com.killer560.hub.mining.chmap.ChShare.wantsLobbyRoom();
        MiningHooks.actionBar = s -> com.killer560.hub.mining.metaldetector.MetalDetectorFeature.onActionBar(s);
        AutoHooks.useSent = (player, hand) -> com.killer560.hub.miningqol.FiestaFlask.onUse(player, hand);

        MiningQolTab.cards().forEach(c -> ctx.card("Mining", c));
        ctx.config(com.killer560.hub.mining.profit.MiningProfitConfig::load);
        ctx.config(com.killer560.hub.mining.nucleus.NucleusRunProfitConfig::load);
        ctx.config(com.killer560.hub.mining.chmap.CrystalHollowsMapConfig::load);
        ctx.config(com.killer560.hub.mining.metaldetector.MetalDetectorConfig::load);
        ctx.config(com.killer560.hub.mining.events.MiningEventsConfig::load);
        ctx.config(com.killer560.hub.mining.lobby.LobbyTrackerConfig::load);
        ctx.config(com.killer560.hub.mining.crystals.CrystalTrackerConfig::load);
        ctx.config(com.killer560.hub.mining.scanner.StructureScannerConfig::load);
        ctx.config(com.killer560.hub.mining.ghosts.GhostEspConfig::load);
        ctx.config(com.killer560.hub.miningqol.MiningQolConfig::load);
        ctx.config(com.killer560.hub.commissioncolors.CommissionColorsConfig::load);
        ctx.config(com.killer560.hub.powdermining.PowderMiningConfig::load);
        ctx.keybindExtra(ModuleKeybinds.STRUCTURE_SCANNER_ID, "Structure Scanner", ModuleKeybinds.STRUCTURE_SCANNER_LABEL,
                () -> com.killer560.hub.mining.scanner.StructureScannerConfig.getInstance().isEnabled(),
                v -> com.killer560.hub.mining.scanner.StructureScannerConfig.getInstance().setEnabled(v),
                () -> com.killer560.hub.mining.scanner.StructureScannerConfig.getInstance().save());
        ProfitTracker.source(ProfitTracker.MINING, MiningProfitScreen::new, MiningModule::miningSummary);
        ProfitTracker.source(ProfitTracker.NUCLEUS, NucleusProfitScreen::new, MiningModule::nucleusSummary);

        // No macros: Auto Nucleus Run and Lobby Swapper stay on staging.
        MiningProfitTracker.register();
        NucleusRunProfitTracker.register();
        com.killer560.hub.mining.chmap.ChDiscovery.register();
        com.killer560.hub.mining.chmap.ChWaypointRender.register();
        HudElementRegistry.register(new com.killer560.hub.mining.chmap.ChMapHud());
        com.killer560.hub.mining.chmap.ChShare.register();
        MiningIsland.register();
        com.killer560.hub.mining.metaldetector.MetalDetectorFeature.register();
        com.killer560.hub.mining.events.MiningEventsFeature.register();
        HudElementRegistry.register(com.killer560.hub.mining.events.MiningEventsFeature.HUD);
        com.killer560.hub.mining.lobby.LobbyTrackerFeature.register();
        HudElementRegistry.register(com.killer560.hub.mining.lobby.LobbyTrackerFeature.HUD);
        com.killer560.hub.mining.crystals.CrystalTrackerFeature.register();
        HudElementRegistry.register(com.killer560.hub.mining.crystals.CrystalTrackerFeature.HUD);
        com.killer560.hub.mining.fetchur.FetchurSolver.register();
        com.killer560.hub.mining.puzzler.PuzzlerSolver.register();
        com.killer560.hub.mining.cold.ColdOverlay.register();
        com.killer560.hub.mineshaft.Mineshaft.register();
        HudElementRegistry.register(com.killer560.hub.mineshaft.Mineshaft.HUD);
        com.killer560.hub.mining.skymall.SkyMallDisplay.register();
        com.killer560.hub.mining.deployables.MiningDeployables.register();
        com.killer560.hub.mining.worms.WormAlert.register();
        com.killer560.hub.mining.fossil.FossilSolver.register();
        com.killer560.hub.mining.compass.WishingCompassSolver.register();
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            com.killer560.hub.mining.scanner.StructureScannerFeature.register();
            com.killer560.hub.mining.ghosts.GhostEspFeature.register();
        }
        // Commission HUD, Pickobulus Estimate, Ability Ready Alert, Carpet Highlighter, Mithril As Stone, Titanium Highlight,
        // Raffle Ticket Highlight; then the Crystal Hollows powder grinding: treasure chests, lockpick helper, powder tracker, 2x powder.
        com.killer560.hub.miningqol.MiningQolFeatures.register();
        com.killer560.hub.powdermining.PowderMiningFeatures.register();
    }

    private static ProfitTracker.Summary miningSummary() {
        boolean on = MiningProfitConfig.getInstance().isEnabledRaw();
        if (MiningProfitTracker.getActiveMs() <= 0 && MiningProfitTracker.getTotalValueCoins() <= 0) {
            return new ProfitTracker.Summary(on ? "Nothing tracked yet" : "Tracker is off", ProfitPanels.DIM);
        }
        return new ProfitTracker.Summary(MiningItemPricer.shortNumber(MiningProfitTracker.getCoinsPerHour()) + " coins/hour, "
                + MiningItemPricer.shortNumber(MiningProfitTracker.getTotalValueCoins()) + " total", ProfitPanels.GOOD);
    }

    private static ProfitTracker.Summary nucleusSummary() {
        long runs = NucleusRunProfitTracker.getRunsCompleted();
        if (runs == 0) {
            return new ProfitTracker.Summary("No runs yet", ProfitPanels.DIM);
        }
        return new ProfitTracker.Summary(runs + " runs, " + MiningItemPricer.shortNumber(NucleusRunProfitTracker.getCoinsPerRun())
                + " coins/run", ProfitPanels.GOOD);
    }
}
