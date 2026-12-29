package com.killer560.hub;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.accounts.HypixelJoinWatcher;
import com.killer560.hub.gui.ModScreen;
import com.killer560.hub.hud.HudConfig;
import com.killer560.hub.hud.HudEditorScreen;
import com.killer560.hub.modchat.ModChatFeature;
import com.killer560.hub.proxy.config.ProxyConfig;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import org.slf4j.Logger;

import java.util.List;

/**
 * The client entrypoint: core's own boot, then every feature in its old order (core and library code through
 * {@link #part}, a module through {@link Modules#loadHere} / {@link Modules#at}, which do nothing for a module the jar
 * lacks), then the modules no line placed. One that throws is logged and skipped, and the game still starts. Not guarded
 * on purpose: what keeps automation inside the rules, and the privacy start-up check, whose throw is meant to stop the game.
 */
public final class ModBoot implements ClientModInitializer {

    private static final Logger LOGGER = ModLog.get("killer560smod");
    private static boolean editKeyWasDown = false;
    /** Whether the player was typing at the previous Edit HUD key poll - see checkHudEditKeybind. */
    private static boolean editKeyTypingLastTick = false;

    @Override
    public void onInitializeClient() {
        com.killer560.hub.util.BootTimer.begin();
        com.killer560.hub.privacy.FirmamentGuard.check();
        // Some Java builds abort the game when they hand idle memory back to the system.
        part("heap shrink guard", () -> {
            if (com.killer560.hub.crashreport.HeapShrinkGuard.apply()) {
                LOGGER.info("This Java can crash while shrinking its memory; that shrinking is now off");
            }
        });
        // The shared record store's account, read once on the client thread so a record touched from another thread
        // still finds its account folder (SharedRecords.accountId).
        part("shared records", () -> com.killer560.hub.shared.SharedRecords.accountId());

        // Before anything reads a setting: sweep every killer560smod-* file and folder out of the config root into
        // config/killer560/<category>/<feature>/, so the root is clean even for features not touched this session.
        part("settings folders", () -> com.killer560.hub.util.ModPaths.migrateAll());
        part("settings backup", () -> com.killer560.hub.util.ConfigJson.backupUnreadableSettings());
        // Highlight render types (depth-writing, with OIT pipelines) must be registered before the renderer precompiles its list.
        part("highlight render types", () -> com.killer560.hub.util.EspTypes.init());
        part("highlight test hook", () -> com.killer560.hub.util.EspDepthTestHook.register());
        // Copies setting changes into the active profile and imports zips dropped into the profile import folder.
        part("profiles", () -> com.killer560.hub.profiles.ProfileManager.startBackgroundTasks());

        part("remote off list", () -> com.killer560.hub.killswitch.KillSwitch.start());

        // The one startup line: which jar is actually running (a stale .jar.pending, or legit versus cheat, cannot
        // be told apart once installed), in the log the bug report zip collects.
        LOGGER.info("Killer560's Mod starting: {} variant, {} build",
                BuildVariant.CHEAT_FEATURES_ENABLED ? "cheat" : "legit",
                BuildVariant.DEV_TOOLS ? "dev" : "release");
        // From here on one thread writes latest.log and the console, until the game closes.
        part("log writer", () -> {
            com.killer560.hub.util.LogQueue.install();
            net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(c -> com.killer560.hub.util.LogQueue.close());
        });

        // util/ChatColors carries the 16 legacy color RGB values by hand, because 26.2 removed
        // ChatFormatting.getColor(). On the version that still has it, check the table against it and log loudly on a
        // mismatch. On 26.2 the check cannot run, so the log line says which version it spoke for.
        if (BuildVariant.DEV_TOOLS) part("chat colors check", () -> {
            List<String> chatColorProblems = McCompat.verifyChatColors();
            if (!chatColorProblems.isEmpty()) {
                LOGGER.error("ChatColors disagrees with vanilla ChatFormatting in {} place(s): {}",
                        chatColorProblems.size(), String.join("; ", chatColorProblems));
            }
        });

        // THE ACTION GATE GOES FIRST. Every automated interaction runs on START_CLIENT_TICK, because one sent after
        // the tick's own movement packet is an order no vanilla client produces. The gate also observes on
        // START_CLIENT_TICK and rolls the per-tick want list, so an actor whose handler registered before it would
        // have its request wiped and priority yielding would stop working. Fabric runs handlers in registration
        // order, so it registers before any feature.
        part("screen restore", () -> com.killer560.hub.util.ScreenRestore.init());
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.criticalStart("ActionGate.onClientTick",
                com.killer560.hub.util.ActionGate::onClientTick));
        // Right after it: a camera lease nobody renewed gives the body back under the view.
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.criticalStart("ViewFreeze.startTick",
                com.killer560.hub.util.ViewFreeze::startTick));
        part("chest windows", () -> ClientTickEvents.START_CLIENT_TICK.register(
                FeatureGuard.start("ChestWindows.tickAutomation", com.killer560.hub.util.ChestWindows::tickAutomation)));

        // Before anything reads a config: a setting whose meaning changed between builds has to be fixed
        // before a feature loads it, not after.
        part("settings migrations", () -> com.killer560.hub.configversion.ConfigMigrations.run());
        // World render geometry: one draw call per render type per event (26.1.2; see McRender).
        part("world render batching", () -> com.killer560.hub.compat.McRender.registerBatching());
        part("world text widths", () -> com.killer560.hub.compat.McRender.registerTextWidths());
        // Every feature, each at its old place: core and library code as a part, a module at its loadHere / at line.
        FeatureHooks.install();
        // The automation engines (lib-auto): Auto Debuff first, the rest at their places below (LibAutoModule).
        Modules.loadHere("lib-auto");
        // The first-launch tour over the title screen.
        part("first-launch tour", () -> com.killer560.hub.intro.IntroLauncher.register());
        part("server lag", () -> com.killer560.hub.util.ServerLag.register());
        // Whether a hotbar swap may go out now or must wait for the next tick (GrimAC Post).
        com.killer560.hub.util.HotbarSelect.register();
        part("text boxes", () -> com.killer560.hub.gui.CommitEditBox.register());
        com.killer560.hub.util.BeforeMove.register();
        // The room captures (lib-rooms): reading them is slow, so it is done by the time the sim or the map's room
        // prediction asks. Runs once the title screen is up, not during the game's own loading (util/AfterStartup).
        if (Modules.installed("lib-rooms")) {
            part("room library", () -> com.killer560.hub.util.AfterStartup.run(com.killer560.hub.roomsim.RoomLibrary::loadAsync));
        }
        // The menu's classes, its cards and its first draw, at the title screen instead of in the frames that first open it.
        part("menu classes", () -> com.killer560.hub.util.AfterStartup.loadPackage("gui"));
        part("menu warm up", () -> com.killer560.hub.util.AfterStartup.run(ModScreen::warmUp));
        // The Dungeon Sim module (roomsim + bosssim), entered from the title screen's "Dungeon Sim" row, at its old place
        // in the boot so its event handlers keep their order against every feature registered after it.
        Modules.loadHere("sim");
        part("update check", () -> com.killer560.hub.updatecheck.UpdateCheckFeature.registerStartupNotice());
        part("Auto Update", () -> com.killer560.hub.autoupdate.AutoUpdateFeature.register());
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.JOIN.register((h, s, c) -> {
            com.killer560.hub.util.ConfigJson.flushBrokenNotices();
            FeatureGuard.tellNotStarted();
        });
        part("reboot timer", () -> com.killer560.hub.reboot.RebootFeature.register());
        part("Warp Out", () -> com.killer560.hub.warpout.WarpOutCommand.register());
        part("Hypixel join watcher", () -> HypixelJoinWatcher.register());
        part("account activity", () -> com.killer560.hub.accounts.AccountActivity.register());
        // Auto Report Bans (opt-in, OFF by default): loads its switch, which starts the session log tap when on.
        part("Auto Report Bans", () -> com.killer560.hub.banreport.BanReportFeature.register());
        // Auto Crash Reports (opt-in, OFF by default): one tick listener that looks for a new crash file once per start.
        part("Auto Crash Reports", () -> com.killer560.hub.crashreport.CrashReportFeature.register());
        // Share To Website (ON by default): uploads a finished run off-thread; a world join retries a waiting upload or delete.
        part("Share To Website", () -> com.killer560.hub.sharesite.ShareToWebsite.register());
        // Share Extra Data (opt-in through the tour, OFF in a fresh config): one join listener; nothing runs before a join.
        part("Share Extra Data", () -> com.killer560.hub.shareextra.ShareExtra.register());
        // Online Count (always on, no setting): an anonymous session id and the island, once a minute on Hypixel.
        part("Online Count", () -> com.killer560.hub.onlinecount.OnlinePresence.register());
        Modules.loadHere("autojoinskyblock");
        part("Proxy Client", () -> ProxyConfig.load());
        Modules.loadHere("spotify");
        Modules.loadHere("rngmeter");
        Modules.loadHere("luck");
        part("outgoing chat", () -> com.killer560.hub.util.OutgoingChat.register());
        Modules.loadHere("gifplayer");
        Modules.loadHere("dvd");
        // Main menu, menu themes and fonts (one module), at their old place in the boot.
        Modules.loadHere("mainmenu");
        Modules.loadHere("automeow");
        Modules.loadHere("architect");
        part("sack commands", () -> com.killer560.hub.util.SackCommands.register());
        Modules.loadHere("experiments");
        // The page capture every storage reader needs, then the Storage Overlay module at its old place in the boot.
        if (Modules.installed("lib-inventory")) {
            part("storage pages", () -> com.killer560.hub.storageoverlay.StoragePages.register());
        }
        Modules.loadHere("storageoverlay");
        // Terminal Custom GUI hides the whole terminal: no hidden slot hovers or takes input (ContainerCover).
        if (Modules.installed("lib-items")) part("terminal cover", () -> com.killer560.hub.containercover.ContainerCover.registerFull(
                s -> Modules.installed("terminals")
                        && com.killer560.hub.terminals.TerminalSolverFeature.isCustomGuiActive()));
        if (Modules.installed("lib-dungeon")) {
            part("secret drops", () -> com.killer560.hub.dungeon.SecretDrops.register());
            part("dungeon state", () -> DungeonState.register());
            part("crusher field", () -> com.killer560.hub.crushers.CrusherField.register());
        }
        Modules.loadHere("posmsg");
        Modules.loadHere("thorn");
        Modules.loadHere("f7spots");
        Modules.loadHere("p3nav");
        Modules.loadHere("p3status");
        Modules.loadHere("blessings");
        Modules.loadHere("puzzlehud");
        Modules.loadHere("reparty");
        Modules.loadHere("dungeonqol");
        Modules.loadHere("autoclosechest");
        Modules.loadHere("runsummary");
        if (com.killer560.hub.BuildVariant.TESTING) {
            part("testing commands", () -> com.killer560.hub.testing.TestingCommands.register());
        }
        Modules.loadHere("maxor");
        Modules.loadHere("bosshealth");
        Modules.loadHere("ragaxe");
        Modules.loadHere("teamledger");
        Modules.loadHere("scorecalc");
        Modules.loadHere("witherdragons");
        Modules.loadHere("chunkcache");
        Modules.loadHere("pathfinding");
        Modules.loadHere("chocolatefactory");
        Modules.loadHere("accadvisor");
        Modules.loadHere("chestvalue");
        Modules.loadHere("craftcost");
        Modules.loadHere("lowball");
        Modules.loadHere("dungeoninfo");
        Modules.loadHere("mobesp");
        Modules.loadHere("teammates");
        Modules.loadHere("simonsays");
        Modules.loadHere("secrets");
        Modules.loadHere("ticktimers");
        Modules.loadHere("splittimers");
        Modules.loadHere("itemrarity");
        Modules.at("lib-auto", "auras");
        Modules.loadHere("terminaltrigger");
        Modules.loadHere("autoroutes");
        Modules.loadHere("autoclear");
        Modules.at("autoroutes", "trap");
        Modules.at("lib-auto", "instaclear");
        // AP3 (a module, cheat build), at its old place in the boot so its event handlers keep their order.
        Modules.loadHere("ap3");
        // Seven always-on overlays (HUD layers, not Gui mixins, which crashed 26.2 at startup; see GuiOverlays).
        part("overlays", () -> com.killer560.hub.hud.GuiOverlays.register());
        part("menu close fade", () -> com.killer560.hub.gui.MenuCloseFade.register());
        Modules.loadHere("leapcounter");
        Modules.loadHere("kitcheck");
        Modules.loadHere("milestone");
        Modules.loadHere("sounddisabler");
        Modules.loadHere("tooltipscroll");
        Modules.loadHere("enchantcolors");
        Modules.loadHere("missingenchants");
        Modules.loadHere("dungeonalerts");
        Modules.loadHere("croesus");
        Modules.loadHere("carrytracker");
        Modules.loadHere("roomtimes");
        part("profit commands", () -> com.killer560.hub.gui.profit.ProfitCommands.register());
        part("HUD", () -> com.killer560.hub.hud.HudInGameRenderer.register());
        Modules.loadHere("maskinvincibility");
        // Mod Chat, mod detection, party data and the bridge to other mods need the social library.
        if (Modules.installed("lib-social")) {
            part("Mod Chat", () -> ModChatFeature.register());
            part("mod detection", () -> com.killer560.hub.interop.InteropFeature.register());
            part("party data", () -> com.killer560.hub.partydata.PartyDataFeature.register());
            part("mod bridge", () -> com.killer560.hub.bridge.BridgeFeature.register());
        }
        Modules.loadHere("melody");
        if (Modules.installed("lib-social")) {
            part("sharing defaults", () -> com.killer560.hub.interop.SharingDefaults.applyOnce());
        }
        Modules.loadHere("fastleap");
        Modules.loadHere("bloodcamp");
        Modules.loadHere("puzzlesolvers");
        // Before the Quiz Solver and Auto Quiz: Oruo's line moves the shared state first, so they read it on that line.
        Modules.loadHere("autopuzzles");
        // After the auto puzzles' START tick on purpose: a puzzle acting in a tick has it before Auto Clear's melee.
        Modules.at("lib-auto", "late");
        Modules.loadHere("storagesearch");
        Modules.loadHere("routes");
        Modules.loadHere("dungeonextras");
        Modules.loadHere("dungeonqueue");
        Modules.loadHere("creationcooldown");
        Modules.loadHere("calculator");
        Modules.loadHere("wikilookup");
        Modules.loadHere("mentionalert");
        Modules.loadHere("reminders");
        Modules.loadHere("pickuplog");
        Modules.loadHere("instaclearwarning");
        Modules.loadHere("bloodrush");
        Modules.loadHere("gyrooverlay");
        Modules.loadHere("itemalerts");
        Modules.loadHere("discordrpc");
        Modules.at("puzzlesolvers", "late");
        Modules.loadHere("boss");
        Modules.loadHere("inventoryhud");
        Modules.loadHere("armorhud");
        Modules.loadHere("inventoryequipment");
        Modules.loadHere("scoreboard");
        Modules.loadHere("profileviewer");
        Modules.loadHere("termism");
        Modules.loadHere("arrowalign");
        Modules.loadHere("secretaura");
        Modules.loadHere("doorhelpers");
        Modules.loadHere("playerstats");
        part("SkyBlock check", () -> com.killer560.hub.util.SkyblockGate.register());
        if (Modules.installed("lib-dungeon")) {
            part("party tracker", () -> com.killer560.hub.leapmenu.PartyTracker.register());
        }
        Modules.loadHere("leapmenu");
        Modules.loadHere("etherwarpoverlay");
        Modules.loadHere("smoothtp");
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            Modules.loadHere("terminatorclicker");
        }
        part("keybinds", () -> com.killer560.hub.gui.ModuleKeybinds.register());
        Modules.loadHere("slotbinds");
        Modules.loadHere("partycommands");
        Modules.loadHere("autokick");
        // "/autokick populate [player]" fills the per-floor target times from a real Hypixel clear time.
        // Custom Party Finder (/pf).
        Modules.loadHere("lfg");
        // Auto Accept Invites, after PartyTracker, whose party it reads.
        Modules.loadHere("autoacceptinvites");
        Modules.loadHere("doorkeys");
        if (!Modules.installed("doorkeys") && Modules.installed("lib-dungeon")) {
            part("dungeon keys", () -> com.killer560.hub.doorkeys.DungeonKeys.register());   // Door Keys registers it otherwise
        }
        Modules.loadHere("clicksound");
        Modules.loadHere("witherdoors");
        Modules.loadHere("goldor");
        Modules.loadHere("trajectories");
        Modules.loadHere("loadoutkeybinds");
        Modules.loadHere("abilitykeybinds");
        Modules.loadHere("p4platform");
        Modules.loadHere("diorite");
        Modules.loadHere("chatkeybinds");
        Modules.loadHere("inventorysearch");
        Modules.loadHere("autoreclaim");
        Modules.loadHere("inventorytheme");
        Modules.loadHere("hideeffects");
        Modules.loadHere("displayoptions");
        Modules.loadHere("itemprotect");
        // Object Hider and Hide Players (one module), at their old place in the boot.
        Modules.loadHere("objecthider");
        Modules.loadHere("chattidy");
        Modules.loadHere("endernodes");
        Modules.loadHere("runedisabler");
        Modules.loadHere("collectiontracker");
        Modules.loadHere("terminals");
        Modules.loadHere("itembrowser");
        Modules.loadHere("i4sensors");
        if (Modules.installed("lib-dungeon")) {
            part("Live Map", () -> com.killer560.hub.livemap.LiveMapFeature.register());
            part("puzzle done", () -> com.killer560.hub.dungeon.PuzzleDone.register());
        }
        Modules.loadHere("livemap");
        Modules.loadHere("interactivemap");
        Modules.loadHere("runstats");
        Modules.loadHere("secretwaypoints");
        Modules.loadHere("etherwarp");
        Modules.loadHere("autosuperboom");
        if (Modules.installed("lib-social")) {
            part("mod conflict warnings", () -> com.killer560.hub.interop.ModConflictWarnings.register());
        }
        Modules.loadHere("bestfriends");
        Modules.loadHere("friendslist");
        Modules.loadHere("petwheel");
        Modules.loadHere("trading");
        Modules.loadHere("reforge");
        Modules.at("etherwarp", "hud");
        Modules.loadHere("invsort");
        Modules.loadHere("autosell");
        Modules.loadHere("autocorrect");
        Modules.at("terminals", "extras");
        Modules.loadHere("gfs");
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            if (Modules.installed("lib-movement")) part("Zero Ping Etherwarp", () -> com.killer560.hub.zpew.ZeroPingEtherwarp.register());
            Modules.loadHere("streamer");
            Modules.loadHere("streamsafe");
            Modules.loadHere("blink");
            if (Modules.installed("lib-movement")) part("Left Click Etherwarp", () -> com.killer560.hub.leftclickew.LeftClickEtherwarp.register());
        }
        Modules.loadHere("harp");
        Modules.loadHere("autoanvil");

        part("event log", () -> ClientTickEvents.END_CLIENT_TICK.register(
                FeatureGuard.end("EventLog.tick", com.killer560.hub.bugreport.EventLog::tick)));

        // Two back-to-back END handlers as one listener, same order, each still guarded under its own name.
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.endAll(
                new String[]{"ModBoot.checkHudEditKeybind", "SweatMode.tick"},
                ModBoot::checkHudEditKeybind,
                c -> com.killer560.hub.util.SweatMode.tick()));

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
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
        Modules.loadHere("commandprefix");

        // /online: the Discord /online counts (players per island) in a screen.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("online").executes(context -> {
                    Minecraft client = Minecraft.getInstance();
                    client.execute(() -> client.setScreenAndShow(new com.killer560.hub.onlinecount.OnlineScreen(McCompat.screen(client))));
                    return 1;
                })));

        Modules.loadHere("translate");
        // Modules last: their registration order is Fabric's entrypoint order, after every feature (docs/MODULES.md).
        Modules.loadEntrypoints();
        com.killer560.hub.util.BootTimer.end();
    }

    /** Runs one part of core's or a library's boot. Give it a lambda that makes the call, not a method reference: that
     *  would load the part's class here, outside the guard. */
    private static void part(String name, Runnable body) { FeatureGuard.module(name, body); }

    private static void checkHudEditKeybind(Minecraft client) {
        ModScreen.checkOpenKey(client);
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
