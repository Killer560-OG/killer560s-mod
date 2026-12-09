package com.killer560.hub;

import com.killer560.hub.dungeon.SimHost;
import com.killer560.hub.livemap.LiveMapConfig;
import com.killer560.hub.livemap.MapPainter;
import com.killer560.hub.livemap.autoclear.TeleportUtils;
import com.killer560.hub.runsummary.RunRecord;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.function.Consumer;

/** The features' answers to what the Dungeon Sim asks of them ({@link SimHost}), set from LegacyDungeonHooks. */
final class LegacySimHost implements SimHost.Host {

    @Override
    public boolean isPillarGlass(BlockPos pos, BlockState state) {
        return com.killer560.hub.diorite.DioriteGlassFeature.isPillarGlass(pos, state);
    }

    @Override
    public void bossDeviceRestart(boolean simonSays) {
        if (simonSays) {
            com.killer560.hub.simonsays.SimonSaysFeature.resetForSimRestart();
        } else {
            com.killer560.hub.i4sensors.I4SolverFeature.resetAttempt();
            com.killer560.hub.i4sensors.AutoI4Feature.resetAttempt();
        }
    }

    @Override
    public double etherwarpEye() { return TeleportUtils.eyeHeight(true); }

    @Override
    public SimHost.Ray etherwarpRay(Level level, double x0, double y0, double z0, double x1, double y1, double z1) {
        TeleportUtils.RaycastResult hit = TeleportUtils.traverseVoxels(level, x0, y0, z0, x1, y1, z1, true);
        return new SimHost.Ray(hit.succeeded(), hit.pos(), hit.state());
    }

    @Override
    public double etherwarpStandY(Level level, BlockPos target) {
        return com.killer560.hub.etherwarpoverlay.EtherwarpOverlayFeature.standYOn(level, target);
    }

    @Override
    public int mirrorFloor(ServerLevel level, int minX, int minZ, int maxX, int maxZ) {
        return com.killer560.hub.livemap.autoclear.LevelEtherGrid.mirror(level, minX, minZ, maxX, maxZ);
    }

    @Override
    public void dropFloorMirror() { com.killer560.hub.livemap.autoclear.LevelEtherGrid.dropMirror(); }

    @Override
    public void essenceCollected(BlockPos pos) {
        com.killer560.hub.secretwaypoints.SecretWaypointsFeature.markSimEssenceCollected(pos);
    }

    @Override
    public void puzzleFailed(String roomName) { com.killer560.hub.autopuzzles.AutoPuzzleActivity.simFailed(roomName); }

    @Override
    public void quizNewQuestion() { com.killer560.hub.puzzlesolvers.QuizSolverFeature.clearForNewQuestion(); }

    @Override
    public void weirdosNewRound() { com.killer560.hub.puzzlesolvers.WeirdosSolverFeature.clearForNewRound(); }

    @Override
    public boolean waterOptimizedPath() {
        return com.killer560.hub.puzzlesolvers.WaterSolverConfig.getInstance().isOptimizedPath();
    }

    @Override
    public boolean waterActiveSet() { return com.killer560.hub.puzzlesolvers.WaterSolverFeature.optimized(); }

    @Override
    public void waterForgetBoard() { com.killer560.hub.puzzlesolvers.WaterSolverFeature.forgetBoard(); }

    @Override
    public int[] roomOverride(String roomName) {
        return com.killer560.hub.livemap.autoclear.AutoClearUtils.roomOverride(roomName);
    }

    @Override
    public boolean[] architectDraft() {
        com.killer560.hub.architect.ArchitectDraftConfig cfg = com.killer560.hub.architect.ArchitectDraftConfig.getInstance();
        return new boolean[]{cfg.isAutoGetRaw(), cfg.isAutoRestart(), cfg.isClickMessageRaw()};
    }

    @Override
    public double keyPickupRange() {
        return com.killer560.hub.autosecret.AutoSecretConfig.getInstance().keyPickupRange();
    }

    @Override
    public int routeNodes(String roomName) {
        com.killer560.hub.autoroutes.Route route = com.killer560.hub.autoroutes.RouteStore.getInstance().forRoom(roomName);
        return route == null ? 0 : route.nodes().size();
    }

    @Override
    public void knownPlayers(Consumer<String> add) {
        com.killer560.hub.social.FriendsListConfig.getInstance().friends().forEach(f -> add.accept(f.name));
        com.killer560.hub.social.BestFriendsStore.records().forEach(r -> add.accept(r.lastKnownName));
        com.killer560.hub.modusers.ModUsers.names().forEach(add);
    }

    @Override
    public List<String> runDetailLines(RunRecord run) { return com.killer560.hub.runsummary.RunDetails.lines(run); }

    @Override
    public String currentIgn(RunRecord.PartyMember member) {
        return com.killer560.hub.runsummary.RunSummaryFeature.currentIgn(member);
    }

    @Override
    public String drawMapLabels(GuiGraphicsExtractor g, Font font, float cell, List<SimHost.MapLabel> labels) {
        // The live map's Room Labels setting picks the text; Off and Checkmarks read as Room Name here.
        LiveMapConfig labelCfg = LiveMapConfig.getInstance();
        int style = labelCfg.getRoomLabels() < 2 ? 3 : labelCfg.getRoomLabels();
        int textColour = MapPainter.unopenedTextColor();
        float want = MapPainter.LABEL_SCALE * labelCfg.getFontScale() * cell / (float) MapPainter.ROOM_PITCH_UNITS;
        StringBuilder drawnNow = new StringBuilder();
        for (SimHost.MapLabel l : labels) {
            List<String> lines = MapPainter.labelLines(style, l.type(), l.name().split(" "), l.secrets(),
                    l.known() ? MapPainter.unvisitedSecretsText(l.secrets()) : "?", false);
            if (lines.isEmpty()) continue;
            drawnNow.append(String.join("|", lines)).append(';');
            // The dungeon map's own fitting: one word a line, scaled down until it fits the room.
            MapPainter.drawFittedLines(g, font, lines.toArray(new String[0]), l.x0() + (l.x1() - l.x0()) / 2f,
                    l.y0() + (l.y1() - l.y0()) / 2f, l.x1() - l.x0() - 4, l.y1() - l.y0() - 4, want, textColour,
                    MapPainter.labelShadow(labelCfg, textColour, l.nameColor()));
        }
        return drawnNow.toString();
    }

    @Override
    public int[] mapDoorColors() {
        LiveMapConfig cfg = LiveMapConfig.getInstance();
        return new int[]{cfg.getColorWitherDoor(), cfg.getColorBlood(), cfg.getColorEntrance()};
    }

    @Override
    public int mapTypePriority(String type) { return MapPainter.typePriority(type); }
}
