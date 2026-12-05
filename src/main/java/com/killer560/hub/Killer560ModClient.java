package com.killer560.hub;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.accounts.HypixelJoinWatcher;
import com.killer560.hub.autojoinskyblock.AutoJoinSkyblockFeature;
import com.killer560.hub.automeow.AutoMeowFeature;
import com.killer560.hub.compat.ModCompatibility;
import java.util.List;
import com.killer560.hub.cringe.CringeFeature;
import com.killer560.hub.dungeoninfo.DungeonInfoFeature;
import com.killer560.hub.dvd.DvdFeature;
import com.killer560.hub.etherwarp.EtherwarpFeature;
import com.killer560.hub.etherwarp.EtherwarpHudElement;
import com.killer560.hub.experiments.ExperimentsFeature;
import com.killer560.hub.gifplayer.GifPlayerFeature;
import com.killer560.hub.gui.ModScreen;
import com.killer560.hub.gui.tab.TranslateTab;
import com.killer560.hub.hud.HudConfig;
import com.killer560.hub.hud.HudEditorScreen;
import net.minecraft.client.gui.screens.Screen;
import com.killer560.hub.leapmessage.LeapMessageFeature;
import com.killer560.hub.i4sensors.I4SensorsFeature;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.maskinvincibility.MaskInvincibilityFeature;
import com.killer560.hub.mobesp.MobEspFeature;
import com.killer560.hub.modchat.ModChatFeature;
import com.killer560.hub.secretwaypoints.SecretWaypointsFeature;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.notify.ModOverlayMessage;
import com.killer560.hub.posmsg.PosmsgConfig;
import com.killer560.hub.posmsg.PosmsgEntry;
import com.killer560.hub.posmsg.PosmsgFeature;
import com.killer560.hub.proxy.config.ProxyConfig;
import com.killer560.hub.rngmeter.MagicFindTracker;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.rngmeter.RngMeterEngine;
import com.killer560.hub.rngmeter.RngMeterOverlay;
import com.killer560.hub.simonsays.SimonSaysFeature;
import com.killer560.hub.splittimers.SplitTimersFeature;
import com.killer560.hub.spotify.SpotifyLyricsFeature;
import com.killer560.hub.storageoverlay.StorageOverlayFeature;
import com.killer560.hub.ticktimers.TickTimersFeature;
import com.killer560.hub.termism.TermismMenuScreen;
import com.killer560.hub.translate.TranslateConfig;
import com.killer560.hub.voicetotext.VoiceToTextFeature;
import com.killer560.hub.translate.TranslateLanguages;
import com.killer560.hub.window.WindowModeFeature;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.Locale;
import java.util.Optional;
import com.killer560.hub.compat.McCompat;

public class Killer560ModClient implements ClientModInitializer {

    private static final Logger LOGGER = ModLog.get("killer560smod");
    private static boolean editKeyWasDown = false;
    /** Whether the player was typing at the previous Edit HUD key poll - see checkHudEditKeybind. */
    private static boolean editKeyTypingLastTick = false;
    // /language opens the menu with the Translate feature's drawer open (ModScreen.atTab takes a category or feature name).
    private static final String TRANSLATE_TAB = "Translate";

    @Override
    public void onInitializeClient() {
        com.killer560.hub.util.BootTimer.begin();
        ModCompatibility.refuseIfFirmamentPresent();
        // The shared record store's account, read once on the client thread so a record touched from another thread
        // still finds its account folder (SharedRecords.accountId).
        com.killer560.hub.shared.SharedRecords.accountId();

        // Before anything reads a setting: sweep every killer560smod-* file and folder out of the config root into
        // config/killer560/<category>/<feature>/, so the root is clean even for features not touched this session.
        com.killer560.hub.util.ModPaths.migrateAll();
        // Highlight render types (depth-writing, with OIT pipelines) must be registered before the renderer precompiles its list.
        com.killer560.hub.util.EspTypes.init();
        com.killer560.hub.util.EspDepthTestHook.register();
        // Copies setting changes into the active profile and imports zips dropped into the profile import folder.
        com.killer560.hub.profiles.ProfileManager.startBackgroundTasks();

        // The one startup line: which jar is actually running (a stale .jar.pending, or legit versus cheat, cannot
        // be told apart once installed), in the log the bug report zip collects.
        LOGGER.info("Killer560's Mod starting: {} variant, {} build",
                BuildVariant.CHEAT_FEATURES_ENABLED ? "cheat" : "legit",
                BuildVariant.DEV_TOOLS ? "dev" : "release");

        // util/ChatColors carries the 16 legacy color RGB values by hand, because 26.2 removed
        // ChatFormatting.getColor(). On the version that still has it, check the table against it and log loudly on a
        // mismatch. On 26.2 the check cannot run, so the log line says which version it spoke for.
        if (BuildVariant.DEV_TOOLS) {
            List<String> chatColorProblems = McCompat.verifyChatColors();
            if (!chatColorProblems.isEmpty()) {
                LOGGER.error("ChatColors disagrees with vanilla ChatFormatting in {} place(s): {}",
                        chatColorProblems.size(), String.join("; ", chatColorProblems));
            }
        }

        // THE ACTION GATE GOES FIRST. Every automated interaction runs on START_CLIENT_TICK, because one sent after
        // the tick's own movement packet is an order no vanilla client produces. The gate also observes on
        // START_CLIENT_TICK and rolls the per-tick want list, so an actor whose handler registered before it would
        // have its request wiped and priority yielding would stop working. Fabric runs handlers in registration
        // order, so it registers before any feature.
        com.killer560.hub.util.ScreenRestore.init();
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.criticalStart("ActionGate.onClientTick",
                com.killer560.hub.util.ActionGate::onClientTick));
        // Right after it: a camera lease nobody renewed gives the body back under the view.
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.criticalStart("ViewFreeze.startTick",
                com.killer560.hub.util.ViewFreeze::startTick));

        // Before anything reads a config: a setting whose meaning changed between builds has to be fixed
        // before a feature loads it, not after.
        com.killer560.hub.configversion.ConfigMigrations.run();
        // World render geometry: one draw call per render type per event (26.1.2; see McRender).
        com.killer560.hub.compat.McRender.registerBatching();
        com.killer560.hub.compat.McRender.registerTextWidths();
        com.killer560.hub.autodebuff.AutoDebuffFeature.register();
        // The first-launch tour over the title screen.
        com.killer560.hub.intro.IntroLauncher.register();
        // The sim's entry point is the title screen's "Dungeon Sim" row, which MainMenuTitleLayout
        // places under Multiplayer - so there is nothing to register here.
        com.killer560.hub.roomsim.SimAbilities.register();
        com.killer560.hub.roomsim.SimActionBar.register();
        // Per-tick pings from the sim's server, as Hypixel sends them: what util/ServerLag measures stalls by.
        com.killer560.hub.roomsim.SimServerTicks.register();
        com.killer560.hub.util.ServerLag.register();
        // Whether a hotbar swap may go out now or must wait for the next tick (GrimAC Post).
        com.killer560.hub.util.HotbarSelect.register();
        com.killer560.hub.util.BeforeMove.register();
        com.killer560.hub.roomsim.SimSpiritSceptre.register();
        // Lets the Terminator's own arrows be recognized when they land, which arms Salvation.
        com.killer560.hub.roomsim.SimTerminator.register();
        com.killer560.hub.roomsim.SimPuzzleSolvedLine.register();
        com.killer560.hub.roomsim.SimWorld.register();
        com.killer560.hub.roomsim.SimBuildQueue.register();
        com.killer560.hub.roomsim.SimBreakerState.register();
        com.killer560.hub.roomsim.SimItemLore.register();
        com.killer560.hub.roomsim.SimPauseEntry.register();
        com.killer560.hub.roomsim.SimSurvival.register();
        com.killer560.hub.roomsim.FloorSizeLog.register();
        // Started without waiting for a screen to ask: reading it is slow, so it is done by the time the sim opens.
        // Runs once the title screen is up, not during the game's own loading (util/AfterStartup).
        com.killer560.hub.util.AfterStartup.run(com.killer560.hub.roomsim.RoomLibrary::loadAsync);
        com.killer560.hub.roomsim.SimItems.register();
        com.killer560.hub.roomsim.SimCoop.register();
        com.killer560.hub.roomsim.SimBuilder.register();
        com.killer560.hub.roomsim.SimDoors.register();
        com.killer560.hub.roomsim.SimMobs.register();
        com.killer560.hub.roomsim.SimSecretItems.register();
        com.killer560.hub.roomsim.SimRun.register();
        // The F7 boss in the sim: its own package, after the sim it builds into.
        com.killer560.hub.bosssim.BossSim.register();
        // The sim's Catacombs sidebar. Without it DungeonState sees no dungeon in the sim and every feature gated on
        // it stays off there.
        com.killer560.hub.roomsim.SimSidebar.register();
        com.killer560.hub.roomsim.SimTabList.register();
        com.killer560.hub.roomsim.SimClass.register();
        com.killer560.hub.roomsim.SimSpeed.register();
        // Before SimMimic: it counts every chest click as a secret, and Fabric stops at the first non-PASS.
        com.killer560.hub.roomsim.puzzles.SimTeleportMazePuzzle.registerChestGuard();
        com.killer560.hub.roomsim.SimMimic.register();
        com.killer560.hub.roomsim.SimScoreCommand.register();
        com.killer560.hub.roomsim.SimCenterCommand.register();
        com.killer560.hub.roomsim.SimPartyChat.register();
        com.killer560.hub.roomsim.SimWardrobe.register();
        com.killer560.hub.roomsim.SimMasks.register();
        com.killer560.hub.roomsim.SimGuestCommands.register();
        com.killer560.hub.roomsim.SimTeleportCommands.register();
        com.killer560.hub.roomsim.SimHelp.register();
        com.killer560.hub.roomsim.SimRoomCycle.register();
        com.killer560.hub.roomsim.SimRoomDrills.register();
        HudElementRegistry.register(com.killer560.hub.roomsim.SimRoomDrills.HUD);
        com.killer560.hub.roomsim.SimResetCommand.register();
        com.killer560.hub.roomsim.SimLoadout.register();
        // The sim has no secret highlighter of its own; Secret Waypoints is the only one.
        // The sim's puzzles. Each owns its own arena and its own failure rule; they do nothing outside the sim.
        com.killer560.hub.roomsim.SimSecrets.register();
        com.killer560.hub.roomsim.SimRoomLevers.register();
        com.killer560.hub.roomsim.SimRedstoneKey.register();
        // Creeper Beams draws a beam between the two ends of each pair it has joined.
        com.killer560.hub.roomsim.puzzles.SimCreeperPuzzle.registerRender();
        com.killer560.hub.roomsim.SimWhere.register();
        // The always-on map logger: skulls in each dungeon room, for checking captures against (dev builds only).
        com.killer560.hub.maplog.MapLogger.register();
        com.killer560.hub.roomsim.puzzles.SimBlazePuzzle.register();
        com.killer560.hub.roomsim.puzzles.SimCreeperPuzzle.register();
        com.killer560.hub.roomsim.puzzles.SimQuizPuzzle.register();
        com.killer560.hub.roomsim.puzzles.SimTicTacToePuzzle.register();
        com.killer560.hub.roomsim.puzzles.SimWaterPuzzle.register();
        com.killer560.hub.roomsim.puzzles.SimBoulderPuzzle.register();
        com.killer560.hub.roomsim.puzzles.SimTeleportMazePuzzle.register();
        com.killer560.hub.roomsim.puzzles.SimIceFillPuzzle.register();
        com.killer560.hub.roomsim.puzzles.SimIcePathPuzzle.register();
        com.killer560.hub.roomsim.puzzles.SimPuzzles.register();
        com.killer560.hub.updatecheck.UpdateCheckFeature.registerStartupNotice();
        com.killer560.hub.autoupdate.AutoUpdateFeature.register();
        com.killer560.hub.reboot.RebootFeature.register();
        com.killer560.hub.packdisabler.PackDisabler.register();
        HypixelJoinWatcher.register();
        com.killer560.hub.accounts.AccountActivity.register();
        // Auto Report Bans (opt-in, OFF by default): loads its switch, which starts the session log tap when on.
        com.killer560.hub.banreport.BanReportFeature.register();
        // Auto Crash Reports (opt-in, OFF by default): one tick listener that looks for a new crash file once per start.
        com.killer560.hub.crashreport.CrashReportFeature.register();
        // Share To Website (ON by default): uploads a finished run off-thread; a world join retries a waiting upload or delete.
        com.killer560.hub.sharesite.ShareToWebsite.register();
        // Online Count (always on, no setting): an anonymous session id and the island, once a minute on Hypixel.
        com.killer560.hub.onlinecount.OnlinePresence.register();
        AutoJoinSkyblockFeature.register();
        ProxyConfig.load();
        SpotifyLyricsFeature.init();
        com.killer560.hub.spotify.SongShare.register();
        com.killer560.hub.spotify.SpotifyControls.register();
        com.killer560.hub.spotify.SpotifyHudControls.register();
        MagicFindTracker.register();
        com.killer560.hub.luck.LuckFeature.register();
        RngMeterOverlay.register();
        RngMeterEngine.PRICES.startAutoRefresh();
        com.killer560.hub.util.OutgoingChat.register();
        LeapMessageFeature.register();
        GifPlayerFeature.register();
        DvdFeature.register();
        com.killer560.hub.mainmenu.MainMenuTitleLayout.register();
        com.killer560.hub.mainmenu.SceneShaders.register();
        com.killer560.hub.mainmenu.MainMenuScenes.preloadPictures();
        com.killer560.hub.fonts.CustomFonts.register();
        com.killer560.hub.menuthemes.ThemeMusic.register();
        com.killer560.hub.menuthemes.ThemeBackgroundPlayer.register();
        AutoMeowFeature.register();
        com.killer560.hub.architect.ArchitectDraftFeature.register();
        com.killer560.hub.screenshotcopy.ScreenshotCopyFeature.register();
        com.killer560.hub.util.SackCommands.register();
        ExperimentsFeature.register();
        StorageOverlayFeature.register();
        // Terminal Custom GUI hides the whole terminal: no hidden slot hovers or takes input (ContainerCover).
        com.killer560.hub.containercover.ContainerCover.registerFull(
                s -> com.killer560.hub.terminals.TerminalSolverFeature.isCustomGuiActive());
        DungeonState.register();
        PosmsgFeature.register();
        com.killer560.hub.thorn.ThornFeature.register();
        HudElementRegistry.register(com.killer560.hub.thorn.ThornFeature.HUD);
        com.killer560.hub.f7spots.F7SpotsFeature.register();
        com.killer560.hub.p3nav.P3NavFeature.register();
        com.killer560.hub.p3status.P3StatusFeature.register();
        HudElementRegistry.register(com.killer560.hub.p3status.P3StatusFeature.HUD);
        com.killer560.hub.blessings.BlessingsFeature.register();
        com.killer560.hub.puzzlehud.PuzzleHudFeature.register();
        com.killer560.hub.reparty.RepartyFeature.register();
        com.killer560.hub.splittimers.WatcherHelper.register();
        com.killer560.hub.dungeonqol.IcedMobsFeature.register();
        com.killer560.hub.dungeonqol.RoomNameHud.register();
        com.killer560.hub.autoclosechest.AutoCloseChestClick.register();
        com.killer560.hub.runsummary.RunSummaryFeature.register();
        com.killer560.hub.runsummary.RunLogCommands.register();
        if (com.killer560.hub.BuildVariant.TESTING) {
            com.killer560.hub.testing.TestingCommands.register();
        }
        if (com.killer560.hub.util.RemoveFor20.ACTIVE) {
            // The Mining category's features. No macros: Auto Nucleus Run and Lobby Swapper stay on staging.
            com.killer560.hub.mining.profit.MiningProfitTracker.register();
            com.killer560.hub.mining.nucleus.NucleusRunProfitTracker.register();
            com.killer560.hub.mining.chmap.ChDiscovery.register();
            com.killer560.hub.mining.chmap.ChWaypointRender.register();
            HudElementRegistry.register(new com.killer560.hub.mining.chmap.ChMapHud());
            com.killer560.hub.mining.chmap.ChShare.register();
            com.killer560.hub.mining.MiningIsland.register();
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
            com.killer560.hub.foraging.InvisibugHighlight.register();
            com.killer560.hub.mineshaft.Mineshaft.register();
            HudElementRegistry.register(com.killer560.hub.mineshaft.Mineshaft.HUD);
            com.killer560.hub.mining.skymall.SkyMallDisplay.register();
            com.killer560.hub.mining.deployables.MiningDeployables.register();
            com.killer560.hub.mining.worms.WormAlert.register();
            com.killer560.hub.mining.fossil.FossilSolver.register();
            com.killer560.hub.mining.compass.WishingCompassSolver.register();
            if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
                com.killer560.hub.mining.scanner.StructureScannerFeature.register();
                com.killer560.hub.mining.ghosts.GhostEspFeature.register();
            }
        }
        HudElementRegistry.register(com.killer560.hub.blessings.BlessingsFeature.HUD);
        HudElementRegistry.register(com.killer560.hub.chatchannel.ChatChannelFeature.HUD);
        HudElementRegistry.register(com.killer560.hub.puzzlehud.PuzzleHudFeature.HUD);
        HudElementRegistry.register(com.killer560.hub.dungeonqol.RoomNameHud.HUD);
        com.killer560.hub.maxor.MaxorCrystalsFeature.register();
        com.killer560.hub.maxor.MaxorAggroSphere.register();
        HudElementRegistry.register(com.killer560.hub.maxor.MaxorCrystalsFeature.HUD);
        com.killer560.hub.bosshealth.BossHealthFeature.register();
        HudElementRegistry.register(com.killer560.hub.bosshealth.BossHealthFeature.HUD);
        com.killer560.hub.ragaxe.RagAxeFeature.register();
        com.killer560.hub.teamledger.TeammateLedger.register();
        com.killer560.hub.ragaxe.RagAxeFeature.hudElements().forEach(HudElementRegistry::register);
        com.killer560.hub.scorecalc.ScoreCalculatorFeature.register();
        com.killer560.hub.witherdragons.WitherDragonsFeature.register();
        com.killer560.hub.chunkcache.ChunkCacheManager.register();
        com.killer560.hub.pathfinding.PathfindingFeature.register();
        com.killer560.hub.chocolatefactory.ChocolateFactoryHelper.register();
        com.killer560.hub.accadvisor.AccessoryAdvisor.register();
        com.killer560.hub.gardenplotmenu.GardenPlotMenu.register(); // Remove for 2.0, restore after
        com.killer560.hub.chestvalue.ChestValue.register();
        com.killer560.hub.craftcost.CraftCost.register();
        HudElementRegistry.register(new com.killer560.hub.witherdragons.WitherDragonsFeature.DragonTimersHudElement());
        HudElementRegistry.register(new com.killer560.hub.witherdragons.KingRelicsFeature.RelicTimerHudElement());
        HudElementRegistry.register(com.killer560.hub.scorecalc.ScoreCalculatorFeature.ScoreHudElement.INSTANCE);
        DungeonInfoFeature.register();
        HudElementRegistry.register(new DungeonInfoFeature.SecretsHudElement());
        MobEspFeature.register();
        com.killer560.hub.teammates.TeammatesFeature.register();
        SimonSaysFeature.register();
        HudElementRegistry.register(new SimonSaysFeature.PartyProgressHudElement());
        TickTimersFeature.register();
        HudElementRegistry.register(new TickTimersFeature.TickTimersHudElement());
        SplitTimersFeature.register();
        HudElementRegistry.register(new SplitTimersFeature.SplitTimersHudElement());
        com.killer560.hub.splittimers.BloodRushSplits.register();
        HudElementRegistry.register(new com.killer560.hub.splittimers.BloodRushSplits.Hud());
        com.killer560.hub.splittimers.TerminalTimersFeature.register();
        com.killer560.hub.splittimers.MelodyLost.register();
        HudElementRegistry.register(com.killer560.hub.splittimers.MelodyLost.HUD);
        com.killer560.hub.itemrarity.ItemRarityFeature.register();
        com.killer560.hub.cheatutils.CheatUtils.register();
        com.killer560.hub.leveraura.LeverAuraFeature.register();
        com.killer560.hub.lightsdevice.LightsDeviceFeature.register();
        com.killer560.hub.terminalaura.TerminalAuraFeature.register();
        com.killer560.hub.terminaltrigger.TerminalTriggerbotFeature.register();
        com.killer560.hub.witherdragons.RelicHelpersFeature.register();
        com.killer560.hub.autoroutes.AutoRoutesFeature.register();
        com.killer560.hub.autoroutes.AutoRoutesCommands.register();
        com.killer560.hub.autoroutes.AutoRoutesKeybinds.register();
        com.killer560.hub.autoroutes.AutoRoutesEditInput.register();
        com.killer560.hub.autoclear.AutoClearFeature.register();
        // Every Spirit Sceptre bat's life (log only, both builds).
        com.killer560.hub.autoclear.BatLog.register();
        com.killer560.hub.util.CommandTreeRefresh.watch(() -> com.killer560.hub.autoclear.AutoClearConfig.getInstance().isEnabledRaw());
        com.killer560.hub.autosecret.AutoSecretFeature.register();
        com.killer560.hub.autosecret.DungeonsAutopilot.register();
        com.killer560.hub.autotrap.AutoTrap.register();
        // Insta-clear recorder for Auto Secret: passive, cheat build only (register() is a no-op in legit), idempotent.
        com.killer560.hub.autosecret.InstaClearTracker.register();
        com.killer560.hub.ap3.Ap3Feature.register();
        HudElementRegistry.register(com.killer560.hub.ap3.Ap3Feature.STOPWATCH_HUD);
        com.killer560.hub.ap3.Ap3EditInput.register();
        com.killer560.hub.ap3.Ap3Commands.register();
        // /ap3 and /ar are gated on their feature; re-add them to tab completion when it is switched on in game.
        com.killer560.hub.util.CommandTreeRefresh.watch(() -> com.killer560.hub.ap3.Ap3Config.getInstance().isEnabledRaw());
        com.killer560.hub.util.CommandTreeRefresh.watch(() -> com.killer560.hub.autoroutes.AutoRoutesConfig.getInstance().isEnabledRaw());
        // Seven always-on overlays (HUD layers, not Gui mixins, which crashed 26.2 at startup; see GuiOverlays).
        com.killer560.hub.hud.GuiOverlays.register();
        // Session Recorder: records feature log lines to a file while switched on; never acts on the game.
        com.killer560.hub.sessionrecorder.SessionRecorder.register();
        com.killer560.hub.gui.MenuCloseFade.register();
        // Custom Crosshair wraps vanilla's crosshair HUD layer (no Gui mixin, so nothing to break on 26.2).
        com.killer560.hub.crosshair.CustomCrosshairFeature.register();
        com.killer560.hub.ap3.Ap3Keybinds.register();
        com.killer560.hub.leapcounter.LeapCounterFeature.register();
        com.killer560.hub.kitcheck.KitCheckFeature.register();
        com.killer560.hub.milestone.MilestoneFeature.register();
        HudElementRegistry.register(com.killer560.hub.milestone.MilestoneFeature.HUD);
        com.killer560.hub.sounddisabler.SoundDisabler.register();
        com.killer560.hub.armourdye.ArmourDyeFeature.register();
        com.killer560.hub.tooltipscroll.TooltipScrollFeature.register();
        com.killer560.hub.enchantcolors.EnchantColorsFeature.register();
        com.killer560.hub.missingenchants.MissingEnchantsFeature.register();
        com.killer560.hub.shorts.ShortsFeature.register();
        com.killer560.hub.dungeonalerts.DungeonAlertsFeature.register();
        com.killer560.hub.dungeonalerts.DungeonAlertsFeature.hudElements().forEach(HudElementRegistry::register);
        com.killer560.hub.namechanger.NameChangerFeature.register();
        com.killer560.hub.croesus.ChestProfitFeature.register();
        com.killer560.hub.croesus.AutoCroesusFeature.register();
        com.killer560.hub.croesus.CroesusExtras.register();
        HudElementRegistry.register(new com.killer560.hub.croesus.CroesusExtras.ChestCountHudElement());
        HudElementRegistry.register(new com.killer560.hub.carrytracker.CarryHud());
        com.killer560.hub.carrytracker.CarryCommands.register();
        com.killer560.hub.croesus.CroesusCommands.register();
        com.killer560.hub.gui.profit.ProfitCommands.register();
        com.killer560.hub.hud.HudInGameRenderer.register();
        MaskInvincibilityFeature.register();
        HudElementRegistry.register(new MaskInvincibilityFeature.MaskInvincibilityHudElement());
        ModChatFeature.register();
        com.killer560.hub.interop.InteropFeature.register();
        com.killer560.hub.partydata.PartyDataFeature.register();
        com.killer560.hub.bridge.BridgeFeature.register();
        com.killer560.hub.melody.MelodyTrackerFeature.register();
        com.killer560.hub.interop.SharingDefaults.applyOnce();
        com.killer560.hub.fastleap.FastLeapFeature.register();
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("QueueLeap.onEndTick", com.killer560.hub.fastleap.QueueLeap::onEndTick));
        }
        com.killer560.hub.bloodcamp.BloodCampFeature.register();
        com.killer560.hub.bloodcamp.BloodCampFeature.hudElements().forEach(HudElementRegistry::register);
        com.killer560.hub.puzzlesolvers.BoulderSolverFeature.register();
        // Before the Quiz Solver and Auto Quiz: Oruo's line moves the shared state first, so they read it on that line.
        com.killer560.hub.puzzlesolvers.QuizState.register();
        com.killer560.hub.puzzlesolvers.QuizLog.register();   // always on, log only
        com.killer560.hub.puzzlesolvers.QuizSolverFeature.register();
        HudElementRegistry.register(new com.killer560.hub.puzzlesolvers.QuizSolverFeature.TimerHudElement());
        com.killer560.hub.puzzlesolvers.IceFillSolverFeature.register();
        com.killer560.hub.puzzlesolvers.WeirdosSolverFeature.register();
        com.killer560.hub.autopuzzles.AutoPuzzlesFeature.register();
        // After the auto puzzles' START tick on purpose: a puzzle acting in a tick has it before Auto Clear's melee.
        com.killer560.hub.autoclear.DefendMelee.register();
        com.killer560.hub.storagesearch.StorageSearchFeature.register();
        com.killer560.hub.routes.WaypointRoutesFeature.register();
        com.killer560.hub.dungeonextras.DungeonExtrasFeature.register();
        com.killer560.hub.dungeonqueue.DungeonQueueFeature.register();
        com.killer560.hub.creationcooldown.CreationCooldownFeature.register();
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            com.killer560.hub.mapcycler.MapCyclerFeature.register();
        }
        HudElementRegistry.register(com.killer560.hub.creationcooldown.CreationCooldownFeature.HUD);
        com.killer560.hub.kickrejoin.KickRejoinFeature.register();
        HudElementRegistry.register(com.killer560.hub.kickrejoin.KickRejoinFeature.HUD);
        com.killer560.hub.qol.CalculatorFeature.register();
        com.killer560.hub.qol.WikiLookupFeature.register();
        com.killer560.hub.qol.MentionAlertFeature.register();
        com.killer560.hub.qol.RemindersFeature.register();
        com.killer560.hub.qol.PickupLogFeature.register();
        HudElementRegistry.register(com.killer560.hub.qol.PickupLogFeature.HUD);
        com.killer560.hub.instaclearwarning.InstaClearWarningFeature.register();
        com.killer560.hub.instaclearwarning.BlockInstaClear.register();
        com.killer560.hub.bloodrush.BloodRushHelperFeature.register();
        com.killer560.hub.gyrooverlay.GyroOverlayFeature.register();
        com.killer560.hub.chattabs.ChatTabsFeature.register();
        com.killer560.hub.chatchannel.ChatChannelFeature.register();
        com.killer560.hub.itemalerts.ItemAlertsFeature.register();
        HudElementRegistry.register(com.killer560.hub.instaclearwarning.InstaClearWarningFeature.HUD);
        com.killer560.hub.motionblur.MotionBlurFeature.register();
        com.killer560.hub.discordrpc.DiscordRpcFeature.register();
        com.killer560.hub.windowlayout.WindowLayoutFeature.register();
        com.killer560.hub.window.ConfineMouseFeature.register();
        com.killer560.hub.puzzlesolvers.WaterSolverFeature.register();
        com.killer560.hub.puzzlesolvers.BeamsSolverFeature.register();
        com.killer560.hub.puzzlesolvers.BlazeSolverFeature.register();
        com.killer560.hub.puzzlesolvers.TicTacToeSolverFeature.register();
        com.killer560.hub.puzzlesolvers.TeleportMazeSolverFeature.register();
        com.killer560.hub.puzzlesolvers.IcePathSolverFeature.register();
        com.killer560.hub.boss.LividSolverFeature.register();
        com.killer560.hub.boss.AutoM5Feature.register();
        HudElementRegistry.register(new com.killer560.hub.boss.LividSolverFeature.InvulnTimerHudElement());
        com.killer560.hub.quiver.QuiverDisplayFeature.register();
        HudElementRegistry.register(new com.killer560.hub.quiver.QuiverDisplayFeature.QuiverHudElement());
        com.killer560.hub.inventoryhud.InventoryHudFeature.register();
        HudElementRegistry.register(com.killer560.hub.inventoryhud.InventoryHudFeature.InventoryHudElement.INSTANCE);
        // Armor HUD: worn armor and the cached Skyblock equipment.
        com.killer560.hub.armorhud.ArmorHudFeature.register();
        HudElementRegistry.register(com.killer560.hub.armorhud.ArmorHudFeature.Element.INSTANCE);
        HudElementRegistry.register(com.killer560.hub.realtime.RealTimeFeature.RealTimeHudElement.INSTANCE);
        HudElementRegistry.register(com.killer560.hub.spotify.SpotifyHud.INSTANCE);
        HudElementRegistry.register(com.killer560.hub.position.PositionFeature.PositionHudElement.INSTANCE);
        com.killer560.hub.scoreboard.CustomScoreboardFeature.register();
        com.killer560.hub.profileviewer.ProfileViewerFeature.register();
        com.killer560.hub.arrowalign.ArrowAlignFeature.register();
        com.killer560.hub.secrettrigger.SecretTriggerbotFeature.register();
        com.killer560.hub.doorhelpers.DoorHelpersFeature.register();
        HudElementRegistry.register(com.killer560.hub.scoreboard.CustomScoreboardFeature.Element.INSTANCE);
        com.killer560.hub.playerstats.PlayerStatsFeature.register();
        com.killer560.hub.playerstats.StatElements.registerAll();
        com.killer560.hub.util.SkyblockGate.register();
        com.killer560.hub.spiritleap.SpiritLeapOverlayFeature.register();
        com.killer560.hub.leapmenu.PartyTracker.register();
        com.killer560.hub.leapmenu.LeapRunMemory.register();
        com.killer560.hub.etherwarpoverlay.EtherwarpOverlayFeature.register();
        com.killer560.hub.smoothtp.SmoothTeleport.register();
        com.killer560.hub.freelook.FreelookFeature.register();
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            com.killer560.hub.terminatorclicker.TerminatorClickerFeature.register();
        }
        com.killer560.hub.gui.ModuleKeybinds.register();
        com.killer560.hub.slotbinds.SlotBindsFeature.register();
        com.killer560.hub.partycommands.PartyCommandsFeature.register();
        com.killer560.hub.autokick.AutoKickFeature.register();
        // "/autokick populate [player]" fills the per-floor target times from a real Hypixel clear time.
        com.killer560.hub.autokick.AutoKickCommands.register();
        // Custom Party Finder (/pf).
        com.killer560.hub.lfg.LfgFeature.register();
        com.killer560.hub.lfg.LfgCommands.register();
        // Auto Accept Invites, after PartyTracker, whose party it reads.
        com.killer560.hub.partyinvites.AutoAcceptInvitesFeature.register();
        com.killer560.hub.doorkeys.DoorKeysFeature.register();
        com.killer560.hub.clicksound.ClickSounds.register();
        com.killer560.hub.witherdoors.WitherDoorsFeature.register();
        com.killer560.hub.goldor.GoldorTriggerbotFeature.register();
        com.killer560.hub.trajectories.TrajectoriesFeature.register();
        com.killer560.hub.loadoutkeybinds.LoadoutKeybindsFeature.register();
        com.killer560.hub.abilitykeybinds.AbilityKeybindsFeature.register();
        com.killer560.hub.p4platform.P4PlatformHighlightFeature.register();
        com.killer560.hub.diorite.DioriteGlassFeature.register();
        com.killer560.hub.partyfinder.PartyFinderOverlay.register();
        com.killer560.hub.commandkeybinds.CommandKeybindsFeature.register();
        com.killer560.hub.inventorysearch.InventorySearchFeature.register();
        com.killer560.hub.autoreclaim.AutoReclaimFeature.register();
        com.killer560.hub.inventorytheme.InventoryThemeFeature.register();
        com.killer560.hub.inventorytheme.HotbarTheme.register();
        com.killer560.hub.hideeffects.HideEffectsFeature.register();
        com.killer560.hub.tabtop.TabOnTop.register();
        com.killer560.hub.itemprotect.ItemProtectFeature.register();
        com.killer560.hub.objecthider.ObjectHiderFeature.register();
        com.killer560.hub.chattidy.ChatTidy.register();
        com.killer560.hub.endernodes.EnderNodes.register();
        com.killer560.hub.abilitycooldown.AbilityCooldownFeature.register();
        HudElementRegistry.register(new com.killer560.hub.abilitycooldown.AbilityCooldownFeature.CooldownHudElement());
        if (com.killer560.hub.util.RemoveFor20.ACTIVE) {
            // Commission HUD, Pickobulus Estimate, Ability Ready Alert, Carpet Highlighter, Mithril As Stone,
            // Titanium Highlight, Raffle Ticket Highlight.
            com.killer560.hub.miningqol.MiningQolFeatures.register();
            // Crystal Hollows powder grinding: treasure chests, lockpick helper, powder tracker, 2x powder.
            com.killer560.hub.powdermining.PowderMiningFeatures.register();
        }
        com.killer560.hub.collectiontracker.CollectionTracker.register();
        com.killer560.hub.lagdisplay.LagDisplayFeature.register();
        HudElementRegistry.register(new com.killer560.hub.lagdisplay.LagDisplayFeature.LagHudElement());
        com.killer560.hub.terminals.TerminalQolFeature.register();
        com.killer560.hub.itembrowser.ItemBrowserFeature.register();
        I4SensorsFeature.register();
        com.killer560.hub.i4sensors.AutoI4Feature.register();
        LiveMapFeature.register();
        com.killer560.hub.livemap.predict.RoomPredictor.register();
        HudElementRegistry.register(new LiveMapFeature.LiveMapHudElement());
        com.killer560.hub.runstats.RunStatsFeature.register();
        com.killer560.hub.deathpatterns.DeathPatterns.register();
        VoiceToTextFeature.register();
        SecretWaypointsFeature.register();
        EtherwarpFeature.register();
        com.killer560.hub.autosuperboom.AutoSuperboomFeature.register();
        com.killer560.hub.trail.TrailFeature.register();
        com.killer560.hub.interop.ModConflictWarnings.register();
        com.killer560.hub.social.BestFriendsTracker.register();
        com.killer560.hub.social.BestFriendsCommands.register();
        com.killer560.hub.social.FriendsListCommands.register();
        com.killer560.hub.social.FriendsListSync.register();
        com.killer560.hub.petwheel.PetWheelFeature.register();
        com.killer560.hub.auction.AuctionHouseFeature.register();
        com.killer560.hub.bazaar.BazaarFeature.register();
        com.killer560.hub.auction.ListingHelperFeature.register();
        com.killer560.hub.reforge.ReforgeHelperFeature.register();
        com.killer560.hub.supporters.SupportersFeature.register();
        com.killer560.hub.commandshortcuts.CommandShortcutsFeature.register();
        HudElementRegistry.register(new EtherwarpHudElement());
        com.killer560.hub.invsort.InventorySorterExecutor.register();
        com.killer560.hub.invsort.InvSortDump.register();
        com.killer560.hub.invsort.InventorySorterCommands.register();
        com.killer560.hub.autosell.AutoSellFeature.register();
        com.killer560.hub.autosell.QuickDropFeature.register();
        com.killer560.hub.autocorrect.AutoCorrectFeature.register();
        com.killer560.hub.autosell.AutoSellCommands.register();
        com.killer560.hub.autosell.AutoSellToggleKey.register();
        com.killer560.hub.terminals.FakeCursor.register();
        com.killer560.hub.terminals.HoldToClickFeature.register();
        com.killer560.hub.terminals.TerminalExtras.register();
        com.killer560.hub.zoom.ZoomFeature.register();
        com.killer560.hub.imagepreview.ImagePreviewFeature.register();
        com.killer560.hub.gfs.LegitGfs.register();
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            com.killer560.hub.zpew.ZeroPingEtherwarp.register();
            com.killer560.hub.streamer.StreamerCommands.register();
            com.killer560.hub.blink.BlinkFeature.register();
            com.killer560.hub.invwalk.InventoryWalkFeature.register();
            com.killer560.hub.leftclickew.LeftClickEtherwarp.register();
            com.killer560.hub.islands.AutoHarpFeature.register();
        }
        com.killer560.hub.islands.HarpHelperFeature.register();
        if (com.killer560.hub.util.RemoveFor20.ACTIVE) {
            com.killer560.hub.foraging.BeaconReadyAlert.register();
            com.killer560.hub.foraging.BeaconTuner.register();
            com.killer560.hub.foraging.BeeheemothHighlight.register();
            com.killer560.hub.foraging.AgathaContest.register();
            com.killer560.hub.foraging.TreeRegen.register();
            com.killer560.hub.foraging.SweepOverlay.register();
        }
        com.killer560.hub.autoanvil.AutoAnvilFeature.register();
        com.killer560.hub.bazaarflip.BazaarFlipFeature.register();
        com.killer560.hub.bazaaradvisor.BazaarAdvisorFeature.register();
        com.killer560.hub.bazaaradvisor.BazaarAdvisorCommands.register();
        com.killer560.hub.bazaarflip.BazaarFlipCommands.register();
        com.killer560.hub.ahflip.AhFlipper.register();

        // Four back-to-back END handlers as one listener, same order, each still guarded under its own name.
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.endAll(
                new String[]{"Killer560ModClient.checkHudEditKeybind", "PeekChatFeature.tick", "SweatMode.tick",
                        "WindowModeFeature.tickApplyOnce"},
                Killer560ModClient::checkHudEditKeybind,
                com.killer560.hub.peekchat.PeekChatFeature::tick,
                c -> com.killer560.hub.util.SweatMode.tick(),
                WindowModeFeature::tickApplyOnce));

        // "/ew waypoint add|remove|undo|redo|clear": remove deletes the closest, undo undoes the last.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("ew")
                        .then(ClientCommands.literal("waypoint")
                                .then(ClientCommands.literal("add")
                                        .executes(context -> {
                                            if (blockedBySkyblockOnly()) return 0;
                                            // addAtFeet logs and returns a status string; no HUD pop-up is shown.
                                            EtherwarpFeature.addAtFeet(null);
                                            return 1;
                                        })
                                        .then(ClientCommands.argument("name", StringArgumentType.greedyString())
                                                .executes(context -> {
                                                    if (blockedBySkyblockOnly()) return 0;
                                                    EtherwarpFeature.addAtFeet(
                                                            StringArgumentType.getString(context, "name"));
                                                    return 1;
                                                })))
                                .then(ClientCommands.literal("remove").executes(context -> {
                                    ModOverlayMessage.show(EtherwarpFeature.removeClosest(), 3000);
                                    return 1;
                                }))
                                .then(ClientCommands.literal("undo")
                                        .executes(context -> EtherwarpFeature.undo() ? 1 : 0))
                                .then(ClientCommands.literal("redo")
                                        .executes(context -> EtherwarpFeature.redo() ? 1 : 0))
                                // clearCurrentRoom() clears only the room the player is in and says how many.
                                .then(ClientCommands.literal("clear")
                                        .executes(context -> EtherwarpFeature.clearCurrentRoom() ? 1 : 0)))
                        // /ew delete and /ew remove work as in AP3 (no number = the one you clearly stand on). One history
                        // covers every add, delete and clear, so all are undoable (EtherwarpWaypointsStore).
                        .then(ClientCommands.literal("clear")
                                .executes(context -> EtherwarpFeature.clearCurrentRoom() ? 1 : 0))
                        .then(ClientCommands.literal("undo")
                                .executes(context -> EtherwarpFeature.undo() ? 1 : 0))
                        .then(ClientCommands.literal("redo")
                                .executes(context -> EtherwarpFeature.redo() ? 1 : 0))
                        .then(ewDeleteBranch("delete"))
                        .then(ewDeleteBranch("remove"))));
        // /leaporder opens the Leap Order editor, the one place a player's class is set.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommands.literal("leaporder")
                    .executes(context -> com.killer560.hub.leapmenu.LeapOrderScreen.openFromCommand()));
            // /bugreport and /logreport open the bug report screen, as "/killer560 bugreport" does; text after them
            // goes in its Title box.
            for (String n : new String[] {"bugreport", "logreport"}) {
                dispatcher.register(ClientCommands.literal(n)
                        .executes(context -> com.killer560.hub.bugreport.BugReportFeature.generate())
                        .then(ClientCommands.argument("note", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                                .executes(context -> com.killer560.hub.bugreport.BugReportFeature.generate(
                                        com.mojang.brigadier.arguments.StringArgumentType.getString(context, "note")))));
            }
        });
        com.killer560.hub.commandprefix.CommandPrefixFeature.register(name ->
                ClientCommands.literal(name)
                        .executes(context -> {
                            com.killer560.hub.commandprefix.CommandPrefixFeature.requireOn(name);
                            Minecraft client = Minecraft.getInstance();
                            client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
                            // Deferred via client.execute: ChatScreen sets the screen to null right after the command
                            // returns, so a setScreen here would be undone (docs/LESSONS-GUI.md, "closed again by the
                            // chat screen").
                            client.execute(() -> {
                                client.setScreenAndShow(new ModScreen(McCompat.screen(client)));
                            });
                            return 1;
                        })
                        // "/killer560 bugreport": one zip with the log, the configs and the build details, credentials stripped.
                        .then(ClientCommands.literal("bugreport").requires(src -> com.killer560.hub.commandprefix.CommandPrefixFeature.on(name))
                                .executes(context -> com.killer560.hub.bugreport.BugReportFeature.generate())
                                .then(ClientCommands.argument("note", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                                        .executes(context -> com.killer560.hub.bugreport.BugReportFeature.generate(
                                                com.mojang.brigadier.arguments.StringArgumentType.getString(context, "note")))))
                        // "/killer560 leaporder" opens the Leap Order menu directly.
                        .then(ClientCommands.literal("leaporder").requires(src -> com.killer560.hub.commandprefix.CommandPrefixFeature.on(name))
                                .executes(context -> com.killer560.hub.leapmenu.LeapOrderScreen.openFromCommand())));

        // Posmsg, a chat-relayed waypoint system: "/posmsg add" then the message, the center coordinate and the
        // radius creates a reusable custom waypoint and sends it at once; "send <name>" re-sends an existing
        // preset/custom entry by name (case-insensitive), honoring its own once-per-run toggle.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("posmsg")
                        .then(ClientCommands.literal("add")
                                .then(ClientCommands.argument("rest", StringArgumentType.greedyString())
                                        .executes(Killer560ModClient::posmsgAdd)))
                        .then(ClientCommands.literal("send")
                                .then(ClientCommands.argument("name", StringArgumentType.greedyString())
                                        .executes(context -> {
                                            if (blockedBySkyblockOnly()) return 0;
                                            String name = StringArgumentType.getString(context, "name");
                                            PosmsgEntry entry = PosmsgConfig.getInstance().byName(name);
                                            if (entry == null) {
                                                ModOverlayMessage.show("§c[Posmsg] No waypoint named \"" + name + "\".", 3000);
                                                return 0;
                                            }
                                            PosmsgFeature.send(entry);
                                            return 1;
                                        })))));

        // /online: the Discord /online counts (players per island) in a screen.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("online").executes(context -> {
                    Minecraft client = Minecraft.getInstance();
                    client.execute(() -> client.setScreenAndShow(new com.killer560.hub.onlinecount.OnlineScreen(McCompat.screen(client))));
                    return 1;
                })));

        // Termism: the command half; TermismTab is the settings half.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("termism")
                        .executes(context -> {
                            if (blockedBySkyblockOnly()) return 0;
                            Minecraft client = Minecraft.getInstance();
                            client.execute(() -> client.setScreenAndShow(new TermismMenuScreen(McCompat.screen(client))));
                            return 1;
                        })));

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            SuggestionProvider<FabricClientCommandSource> languageSuggestions = (context, builder) -> {
                String remaining = builder.getRemaining().toLowerCase(Locale.US);
                for (TranslateLanguages.Lang lang : TranslateLanguages.ALL) {
                    if (lang.name().toLowerCase(Locale.US).startsWith(remaining)) {
                        builder.suggest(lang.name());
                    }
                }
                return builder.buildFuture();
            };

            dispatcher.register(ClientCommands.literal("translate")
                    .then(ClientCommands.argument("language", StringArgumentType.greedyString())
                            .suggests(languageSuggestions)
                            .executes(Killer560ModClient::setLanguageFromCommand)));

            // "/language" alone opens the searchable picker; "/language <name>" sets it directly, like "/translate <name>".
            dispatcher.register(ClientCommands.literal("language")
                    .executes(context -> {
                        Minecraft client = Minecraft.getInstance();
                        TranslateTab.openPickerOnNextBuild = true;
                        client.execute(() -> client.setScreenAndShow(ModScreen.atTab(McCompat.screen(client), TRANSLATE_TAB)));
                        return 1;
                    })
                    .then(ClientCommands.argument("language", StringArgumentType.greedyString())
                            .suggests(languageSuggestions)
                            .executes(Killer560ModClient::setLanguageFromCommand)));

            SuggestionProvider<FabricClientCommandSource> cringeChannelSuggestions = (context, builder) -> {
                String remaining = builder.getRemaining().toLowerCase(Locale.US);
                for (String alias : CringeFeature.channelAliases()) {
                    if (alias.startsWith(remaining)) {
                        builder.suggest(alias);
                    }
                }
                return builder.buildFuture();
            };

            dispatcher.register(ClientCommands.literal("cringe")
                    .executes(context -> {
                        if (blockedBySkyblockOnly()) return 0;
                        CringeFeature.sendRandom();
                        return 1;
                    })
                    .then(ClientCommands.argument("channel", StringArgumentType.word())
                            .suggests(cringeChannelSuggestions)
                            .executes(context -> {
                                if (blockedBySkyblockOnly()) return 0;
                                String typed = StringArgumentType.getString(context, "channel");
                                String channel = CringeFeature.resolveChannel(typed);
                                if (channel == null) {
                                    ModOverlayMessage.show("§c[Killer560's Mod] Unknown chat channel: " + typed, 3000);
                                    return 0;
                                }
                                CringeFeature.sendRandom(channel);
                                return 1;
                            })));
        });
        com.killer560.hub.util.BootTimer.end();
    }

    /** Parses {@code /posmsg add <message...> <x> <y> <z> <radius>}: the message can contain spaces, so the trailing
     *  4 tokens are the numbers and the rest is the message (Brigadier cannot express "greedy but not the last 4"). */
    private static int posmsgAdd(CommandContext<FabricClientCommandSource> context) {
        if (blockedBySkyblockOnly()) return 0;
        String rest = StringArgumentType.getString(context, "rest").trim();
        String[] tokens = rest.split("\\s+");
        if (tokens.length < 5) {
            ModOverlayMessage.show("§c[Posmsg] Usage: /posmsg add <message> <x> <y> <z> <radius>", 4000);
            return 0;
        }
        try {
            double radius = Double.parseDouble(tokens[tokens.length - 1]);
            double z = Double.parseDouble(tokens[tokens.length - 2]);
            double y = Double.parseDouble(tokens[tokens.length - 3]);
            double x = Double.parseDouble(tokens[tokens.length - 4]);
            String message = String.join(" ", java.util.Arrays.copyOfRange(tokens, 0, tokens.length - 4));
            if (message.isBlank()) {
                ModOverlayMessage.show("§c[Posmsg] Usage: /posmsg add <message> <x> <y> <z> <radius>", 4000);
                return 0;
            }
            PosmsgFeature.addAndSend(message, x, y, z, radius);
            ModOverlayMessage.show("[Posmsg] Added and sent \"" + message + "\"", 3000);
            return 1;
        } catch (NumberFormatException e) {
            ModOverlayMessage.show("§c[Posmsg] The last 4 words must be numbers: x y z radius", 4000);
            return 0;
        }
    }

    /** {@code /ew delete|remove [n]}, the shape of {@code Ap3Commands.deleteBranch}: no number deletes the waypoint
     *  you clearly stand nearest, {@code n} deletes waypoint #n of the room you stand in. */
    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource> ewDeleteBranch(String word) {
        return ClientCommands.literal(word)
                .executes(context -> EtherwarpFeature.deleteNearest() ? 1 : 0)
                .then(ClientCommands.argument("n", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1))
                        .executes(context -> EtherwarpFeature.deleteNumber(
                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "n")) ? 1 : 0));
    }

    /** Skyblock Only: feature commands (cringe, posmsg, mod chat, etherwarp add, termism) do nothing outside
     *  Skyblock / p3sim while the toggle is on. Settings/profile/menu commands are never blocked. */
    private static boolean blockedBySkyblockOnly() {
        if (com.killer560.hub.util.SkyblockGate.allows()) return false;
        ModOverlayMessage.show("§c[Skyblock Only] Mods are paused outside Skyblock / p3sim.", 3000);
        return true;
    }

    private static int setLanguageFromCommand(CommandContext<FabricClientCommandSource> context) {
        String typed = StringArgumentType.getString(context, "language");
        Minecraft client = Minecraft.getInstance();
        Optional<TranslateLanguages.Lang> match = TranslateLanguages.findByName(typed);
        if (match.isEmpty()) {
            ModOverlayMessage.show("§c[Killer560's Mod] Unknown language: " + typed, 3000);
            return 0;
        }
        TranslateConfig cfg = TranslateConfig.getInstance();
        cfg.setTargetLanguageCode(match.get().code());
        cfg.setEnabled(true);
        cfg.save();
        ModOverlayMessage.show("[Killer560's Mod] Chat Translate: " + match.get().name(), 3000);
        return 1;
    }

    private static boolean openMenuKeyWasDown = false;
    private static boolean openMenuTypingLastTick = false;

    /**
     * The Open Menu key (backslash by default): opens the mod's menu like /killer560, in game with no screen open
     * and not while typing (the same typing rule as the Edit HUD key).
     */
    private static void checkOpenMenuKey(Minecraft client) {
        int code = HudConfig.getInstance().getOpenMenuKeyCode();
        if (code == com.killer560.hub.util.KeyUtil.NONE || client.getWindow() == null) {
            openMenuKeyWasDown = false;
            return;
        }
        boolean down = com.killer560.hub.util.KeyUtil.isKeyDown(client.getWindow(), code);
        boolean typing = com.killer560.hub.util.TypingDetector.isTyping(client);
        boolean typedLastTick = openMenuTypingLastTick;
        openMenuTypingLastTick = typing;
        if (down && !openMenuKeyWasDown && McCompat.screen(client) == null && !typing && !typedLastTick
                && client.level != null) {
            client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
            McCompat.setScreen(client, new ModScreen(null));
        }
        openMenuKeyWasDown = down;
    }

    private static void checkHudEditKeybind(Minecraft client) {
        checkOpenMenuKey(client);
        int code = HudConfig.getInstance().getEditKeyCode();
        if (code == com.killer560.hub.util.KeyUtil.NONE || client.getWindow() == null) {
            editKeyWasDown = false;
            return;
        }
        boolean down = com.killer560.hub.util.KeyUtil.isKeyDown(client.getWindow(), code);
        // Works over any screen except while typing. Opened over a container, the editor draws that container behind
        // its boxes and Esc goes back to it, so its overlays are placed in context. The key is read raw every tick,
        // so a letter typed into a text box must not count: util/TypingDetector.
        Screen open = McCompat.screen(client);
        // Typing on the previous tick counts too: a key press reaches the screen before this end-of-tick poll, so the
        // press that ends a "Press any key..." capture (or submits a text box) already finds it over.
        boolean typing = com.killer560.hub.util.TypingDetector.isTyping(client);
        boolean typedLastTick = editKeyTypingLastTick;
        editKeyTypingLastTick = typing;
        if (down && !editKeyWasDown && !(open instanceof HudEditorScreen) && !typing && !typedLastTick
                // Not with an item on the cursor: leaving a container screen drops it client-side.
                && !(open instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> c
                        && !c.getMenu().getCarried().isEmpty())
                // Not at the main menu: the editor places the live HUD over the game.
                && client.level != null) {
            McCompat.setScreen(client, new HudEditorScreen(open));
        }
        editKeyWasDown = down;
    }
}
