package com.killer560.hub;

import com.killer560.hub.dungeon.SimHost;
import com.killer560.hub.livemap.LiveMapConfig;
import com.killer560.hub.livemap.MapPainter;
import com.killer560.hub.runsummary.RunRecord;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;

/**
 * The features' answers to what the Dungeon Sim asks of them ({@link SimHost}), set from FeatureDungeonHooks. One
 * statement per feature, each a lambda so nothing loads at boot: a feature that becomes a module takes its statement into its own {@code register}.
 */
final class FeatureSimHost {

    private FeatureSimHost() {
    }

    static void install() {
        if (com.killer560.hub.modules.Modules.installed("diorite")) SimHost.pillarGlass = (pos, state) -> com.killer560.hub.diorite.DioriteGlassFeature.isPillarGlass(pos, state);
        SimHost.onDeviceRestart(ss -> {
            if (ss && com.killer560.hub.modules.Modules.installed("simonsays")) com.killer560.hub.simonsays.SimonSaysFeature.resetForSimRestart();
        });
        SimHost.onDeviceRestart(ss -> {
            if (!ss && com.killer560.hub.modules.Modules.installed("i4sensors")) com.killer560.hub.i4sensors.I4SolverFeature.resetAttempt();
        });
        SimHost.onDeviceRestart(ss -> {
            if (!ss && com.killer560.hub.modules.Modules.installed("i4sensors")) com.killer560.hub.i4sensors.AutoI4Feature.resetAttempt();
        });
        SimHost.onDeviceRestart(ss -> {
            if (!ss && com.killer560.hub.modules.Modules.installed("arrowalign")) com.killer560.hub.arrowalign.ArrowAlignFeature.resetForSimRestart();
        });
        if (com.killer560.hub.modules.Modules.installed("secretwaypoints")) SimHost.essenceTaken = pos -> com.killer560.hub.secretwaypoints.SecretWaypointsFeature.markSimEssenceCollected(pos);
        if (com.killer560.hub.modules.Modules.installed("puzzlesolvers")) SimHost.solvers = new Solvers();
        if (com.killer560.hub.modules.Modules.installed("lib-auto")) SimHost.roomSpot = room -> com.killer560.hub.livemap.autoclear.AutoClearUtils.roomOverride(room);
        if (com.killer560.hub.modules.Modules.installed("architect")) SimHost.architectDraft = () -> {
            var cfg = com.killer560.hub.architect.ArchitectDraftConfig.getInstance();
            return new boolean[]{cfg.isAutoGetRaw(), cfg.isAutoRestart(), cfg.isClickMessageRaw()};
        };
        if (com.killer560.hub.modules.Modules.installed("modusers")) SimHost.modUsers = add -> com.killer560.hub.modusers.ModUsers.names().forEach(add);
        if (com.killer560.hub.modules.Modules.installed("runsummary")) SimHost.runs = new Runs();
        if (com.killer560.hub.modules.Modules.installed("livemap")) SimHost.map = new MapLook();
    }

    /** The puzzlesolvers package. */
    private static final class Solvers implements SimHost.Solvers {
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
        public boolean beamHidden(net.minecraft.core.BlockPos a, net.minecraft.core.BlockPos b) {
            return com.killer560.hub.puzzlesolvers.BeamsSolverFeature.hidesBeam(a, b);
        }
    }

    /** The runsummary package. */
    private static final class Runs implements SimHost.Runs {
        @Override
        public List<String> detailLines(RunRecord run) { return com.killer560.hub.runsummary.RunDetails.lines(run); }

        @Override
        public String currentIgn(RunRecord.PartyMember member) {
            return com.killer560.hub.runsummary.RunSummaryFeature.currentIgn(member);
        }
    }

    /** The dungeon map (livemap). */
    private static final class MapLook implements SimHost.MapLook {
        @Override
        public String drawLabels(GuiGraphicsExtractor g, Font font, float cell, List<SimHost.MapLabel> labels) {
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
        public int[] doorColors() {
            LiveMapConfig cfg = LiveMapConfig.getInstance();
            return new int[]{cfg.getColorWitherDoor(), cfg.color(com.killer560.hub.livemap.MapThemes.BLOOD_DOOR),
                    cfg.getColorEntrance()};
        }

        @Override
        public int typePriority(String type) { return MapPainter.typePriority(type); }
    }
}
