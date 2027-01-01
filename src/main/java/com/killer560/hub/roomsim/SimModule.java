package com.killer560.hub.roomsim;

import com.killer560.hub.bosssim.BossArena;
import com.killer560.hub.bosssim.BossPortal;
import com.killer560.hub.bosssim.BossSim;
import com.killer560.hub.bosssim.BossStartScreen;
import com.killer560.hub.bugreport.ReportSnapshot;
import com.killer560.hub.dungeon.SimHooks;
import com.killer560.hub.gui.tab.SimSettingsTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.roomsim.puzzles.SimBlazePuzzle;
import com.killer560.hub.roomsim.puzzles.SimBoulderPuzzle;
import com.killer560.hub.roomsim.puzzles.SimCreeperPuzzle;
import com.killer560.hub.roomsim.puzzles.SimIceFillPuzzle;
import com.killer560.hub.roomsim.puzzles.SimIcePathPuzzle;
import com.killer560.hub.roomsim.puzzles.SimPuzzles;
import com.killer560.hub.roomsim.puzzles.SimQuizPuzzle;
import com.killer560.hub.roomsim.puzzles.SimTeleportMazePuzzle;
import com.killer560.hub.roomsim.puzzles.SimTicTacToePuzzle;
import com.killer560.hub.roomsim.puzzles.SimWaterPuzzle;
import com.killer560.hub.secrets.DummyLevers;
import com.killer560.hub.util.ServerCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;

import java.util.List;

/**
 * The Dungeon Sim (roomsim + bosssim) as one module. ModBoot loads it at the sim's old place in the boot
 * ({@code Modules.loadHere("sim")}), so its event handlers keep their order against every feature's.
 */
public final class SimModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        SimHooks.install(new Answers());
        com.killer560.hub.dungeon.SimHost.ether = new SimEtherMath();
        PartyTracker.simClasses(name -> SimState.isActive() ? SimClasses.mateClass(name) : null);
        ServerCommands.localServer = SimCommandRoots::answers;
        LiveMapFeature.simFloor = SimWitherDoors::publish;
        LiveMapFeature.simRoomState = SimRoomState::stateFor;
        DummyLevers.simVersion = SimRoomIndex::version;
        DummyLevers.simRooms = sink -> {
            for (SimRoomIndex.Placed p : SimRoomIndex.placedView()) {
                sink.add(p.name(), p.clayX(), p.clayZ(), p.rotation());
            }
        };
        ReportSnapshot.line(50, "Sim run running", SimRun::isRunning);
        ReportSnapshot.line(50, "Sim co-op host", SimHost::status);

        ctx.menuFile();
        ctx.card("Dungeons", SimSettingsTab::new);
        ctx.searchCommand("roomsim", "SimSettingsTab");
        ctx.searchCommand("bosssim", "SimSettingsTab");
        ctx.config(SimLoadout::reload);
        ctx.config(SimMenuPrefs::reload);
        ctx.config(SimCoopConfig::load);
        ctx.config(SimRoomFilters::reloadAll);
        ctx.config(BossStartScreen::reload);
        ctx.derived(SimSpeed::forgetSaved);
        ctx.derived(SimRoomCycle::forgetKeys);
        ctx.derived(SimBreakerState::forgetSecretCharges);

        SimAbilities.register();
        SimActionBar.register();
        // Per-tick pings from the sim's server, as Hypixel sends them: what util/ServerLag measures stalls by.
        SimServerTicks.register();
        SimTalismans.register();
        SimSpiritSceptre.register();
        // Lets the Terminator's own arrows be recognized when they land, which arms Salvation.
        SimTerminator.register();
        SimPuzzleSolvedLine.register();
        SimBlessingChests.register();
        SimWorld.register();
        SimBuildQueue.register();
        SimBreakerState.register();
        SimItemLore.register();
        SimPauseEntry.register();
        SimSurvival.register();
        SimItems.register();
        SimCoop.register();
        SimBuilder.register();
        SimDoors.register();
        SimMobs.register();
        SimSecretItems.register();
        SimRun.register();
        // The F7 boss in the sim: its own package, after the sim it builds into.
        BossSim.register();
        // The sim's Catacombs sidebar. Without it DungeonState sees no dungeon in the sim and every feature gated on
        // it stays off there.
        SimSidebar.register();
        SimTabList.register();
        SimClass.register();
        SimSpeed.register();
        // Before SimMimic: it counts every chest click as a secret, and Fabric stops at the first non-PASS.
        SimTeleportMazePuzzle.registerChestGuard();
        SimMimic.register();
        SimScoreCommand.register();
        SimCenterCommand.register();
        SimPartyChat.register();
        SimWardrobe.register();
        SimMasks.register();
        SimGuestCommands.register();
        SimTeleportCommands.register();
        SimHelp.register();
        SimRoomCycle.register();
        SimRoomDrills.register();
        HudElementRegistry.register(SimRoomDrills.HUD);
        SimResetCommand.register();
        SimLoadout.register();
        // The sim's puzzles. Each owns its own arena and its own failure rule; they do nothing outside the sim.
        SimSecrets.register();
        SimRoomLevers.register();
        SimCrushers.register();
        SimRedstoneKey.register();
        // Creeper Beams draws a beam between the two ends of each pair it has joined.
        SimCreeperPuzzle.registerRender();
        SimWhere.register();
        SimBlazePuzzle.register();
        SimCreeperPuzzle.register();
        SimQuizPuzzle.register();
        com.killer560.hub.roomsim.puzzles.SimWeirdosPuzzle.register();
        SimTicTacToePuzzle.register();
        SimRoomPuzzles.register();
        SimWaterPuzzle.register();
        SimBoulderPuzzle.register();
        SimTeleportMazePuzzle.register();
        SimIceFillPuzzle.register();
        SimIcePathPuzzle.register();
        SimPuzzles.register();
    }

    /** The sim's answers to {@link SimHooks}. */
    private static final class Answers implements SimHooks.Sim {
        @Override public boolean isActive() { return SimState.isActive(); }

        @Override public boolean canAct(Minecraft client) { return SimState.canAct(client); }

        @Override public boolean isGuest(Minecraft client) { return SimState.isGuest(client); }

        @Override public boolean isGeneratedFloor() { return SimState.isGeneratedFloor(); }

        @Override public boolean arrivalHolding() { return SimArrival.holding(); }

        @Override public boolean planBoss() { return "plan".equals(BossArena.source()); }

        @Override public boolean terrorArmor() { return SimArmor.current() == SimArmor.TERROR; }

        @Override public int keysHeld() { return SimDoors.keysHeld(); }

        @Override public boolean isLockedDoorBlock(BlockPos pos) { return SimDoors.isLockedDoorBlock(pos); }

        @Override public Boolean keyRoomMade(String roomName) { return SimKeyRoom.made(roomName); }

        @Override public boolean keyRoomShown(String roomName) { return SimKeyRoom.shown(roomName); }

        @Override public boolean keyRoomInstaReady(String roomName) { return SimKeyRoom.instaReady(roomName); }

        @Override public boolean mapHeldForTest() { return SimKeyRoom.mapHeldForTest(); }

        @Override public int[] bossPortal() { return BossPortal.portal(); }

        @Override public void recordMiniboss(String room, Object frame, Player boss, Iterable<? extends Player> players) {
            SimMobLooks.recordMiniboss(room, (com.killer560.hub.autoroutes.RouteCoords.Frame) frame, boss, players);
        }

        @Override public boolean dispatchCommand(String command) { return SimCommandRoots.dispatch(command); }

        @Override public boolean breakRefuses(BlockGetter level, BlockPos pos) { return SimBreakRules.refuses(level, pos); }

        @Override public boolean runStarted() { return SimRun.hasStarted(); }

        @Override public boolean runArmed() { return SimRun.isArmed(); }

        @Override public boolean witherDoorTheoretical(int idx) { return SimWitherDoors.isTheoretical(idx); }

        @Override public int roomState(String roomName) { return SimRoomState.stateFor(roomName); }

        @Override public String roomNameAtCell(int cell) { return SimRoomIndex.nameAtCell(cell); }

        @Override public List<int[]> identifiedRoomsWithRotation() { return SimRoomIndex.identifiedRoomsWithRotation(); }

        @Override public RoomEntry roomEntryAt(int id) { return SimRoomIndex.roomEntryAt(id); }

        @Override public boolean roomHasCell(int id, int cell) { return SimRoomIndex.roomHasCell(id, cell); }

        @Override public int puzzleDy(String roomName) { return SimRoomPuzzles.dyFor(roomName); }

        @Override public Screen openMenu(Screen parent) { return SimMenuScreen.open(parent); }
    }
}
