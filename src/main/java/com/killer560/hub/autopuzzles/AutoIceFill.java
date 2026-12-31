package com.killer560.hub.autopuzzles;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.puzzlesolvers.IceFillSolverFeature;
import com.killer560.hub.puzzlesolvers.PuzzleCoords;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Auto Ice Fill: with an AOTV/AOTE in hand and standing on a path point, right-clicks aimed from that point at the next
 * one. Adaptive off, a hop goes every "Ice Fill Delay" client ticks, waiting for nothing ({@link #pace}); Adaptive on,
 * each waits for the server to take the tile. Only with the solver's Optimized Path off.
 * Done when relative (15,71,26) becomes packed ice. With "Etherwarp Reposition" on and the player outside y 69.5..72.5
 * it warps onto the first unfilled ice tile.
 *
 * <p>A broken section stops everything until every tile of it is fresh ice again, then he is put back on its first tile
 * and the hops carry on. Finished sections are left alone. See {@link #recover}.
 */
final class AutoIceFill {

    private static final String ROOM = "Ice Fill";
    private static final double EPS = 1e-4;

    private static final AutoGuard GUARD = new AutoGuard("Auto Ice Fill", "Ice Fill Solver");
    /** Held from the first warp until the finish tile is packed ice (see {@link FreeCam}). */
    private static final FreeCam CAMERA = new FreeCam("IceFill");
    private static final AutoReposition REPOSITION = new AutoReposition("IceFill", CAMERA);
    /** The reward chests at the end of the fill, past the finish tile (15, 71, 26); see {@link RewardChest}. */
    private static final RewardChest CHEST = new RewardChest("Ice Fill", new int[]{15, 72, 28},
            new int[]{0, 66, 0, 31, 82, 31}, 2);

    private static List<Vec3> sourcePath = List.of();
    private static List<Vec3> path = List.of();
    private static int lastIndex = -1;
    private static int ticks = 0;
    // Adaptive off only: lastIndex is where the newest hop goes, landedIndex the newest point he was seen to land on.
    private static int landedIndex = -1;
    /** Ticks since his position last changed while hops are out. */
    private static int quiet = 0;
    private static Vec3 seenPos = Vec3.ZERO;
    /** His landings stopped following the path: nothing is sent until he is still, then it goes on from where he stands. */
    private static boolean stray = false;
    private static boolean done = false;
    private static boolean wasInRoom = false;

    // ---- sections and break recovery ----
    // Hypixel regenerates only the broken section after a couple of seconds. A reposition onto the first tile still made of
    // ice would skip a broken (air) section, so a break is caught first and recovered on its own.

    /** Per path point: which section (0..2) it belongs to - the order its height first appears in the path. */
    private static int[] sectionOf = new int[0];
    /** Per section: the ice tiles under its path points, in path order (stair midpoints excluded). */
    private static List<List<BlockPos>> sectionTiles = List.of();
    /** Per section: the path index of its first tile, which is where a recovery warps back to. */
    private static int[] sectionStart = new int[0];
    /** Stair midpoints added by {@link #stupidStairs}: they stand on the solid step, not on a section's ice. */
    private static final java.util.Set<Vec3> MIDPOINTS =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    /** The section being recovered, or -1 while solving normally. */
    private static int recovering = -1;
    /** True from the break until every tile of {@link #recovering} reads fresh ICE again. */
    private static boolean awaitingRegen = false;
    /** Ticks spent in the current recovery phase (waiting, then getting back on). */
    private static int recoveryTicks = 0;
    /** util/ServerLag on a recovery's first tick: a server stall extends the regenerate/return timeouts by its length. */
    private static long recoveryLag = 0L;
    /** Breaks recovered from in this room; past {@link #MAX_RECOVERIES} it stops rather than loop. */
    private static int recoveries = 0;
    /** True when a recovery could not finish; the auto stays off until he leaves the room. */
    private static boolean gaveUp = false;
    private static boolean holdAfterSection;
    private static int heldAfter;
    /** True while an Interactive Map walk this class started is still under way. */
    private static boolean mapWalkOurs = false;
    /** The last path point he was really standing on, for the "fell below the section" test. -1 when none. */
    private static int lastStood = -1;
    /** Ticks since the last hop went with no landing on its point yet, and util/ServerLag when it went. */
    private static int landWait = 0;
    private static long hopLag = 0L;
    /** A hop with no landing in this long (plus any server stall since) was dropped: it goes again. */
    private static final int LANDING_RESEND_TICKS = 20;
    /** Still this long (plus any server stall) after straying: every hop that was out has landed. */
    private static final int STRAY_STILL_TICKS = 10;
    /** An etherwarp lands him 0.05 over the block and gravity sets him down a tick later: both count as on the point. */
    private static final double HOVER = 0.06;
    /** The eye heights Hypixel's etherwarp was seen casting from (1.27 modern sneak, 1.54 1.8 sneak, 1.62 standing). */
    private static final double[] SERVER_EYES = {1.27, 1.54, 1.62};
    /** The block the recovery warp under way was aimed onto (the section's first tile or the stair step before it). */
    private static BlockPos warpTarget = null;

    /** Hypixel takes "two-ish seconds"; this is generous on purpose, and saying so in chat when it runs out. */
    private static final int REGEN_TIMEOUT_TICKS = 15 * 20;
    /** How long getting back onto the section's start may take once it is back. */
    private static final int RETURN_TIMEOUT_TICKS = 10 * 20;
    private static final int MAX_RECOVERIES = 5;
    /** Feet this far under the last tile stood on is "on the floor below it" (a section is one block thick). */
    private static final double FELL_BELOW = 1.5;

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-autopuzzles");

    /**
     * The last thing {@link #note} logged, so a state that holds for many ticks is one line.
     */
    private static String lastNote = "";

    private static void note(String key, String message, Object... args) {
        if (key.equals(lastNote)) {
            return;
        }
        lastNote = key;
        LOGGER.info("[AutoIceFill] " + message + " (tick " + com.killer560.hub.util.SessionRecorderSink.tick() + ")",
                args);
    }

    /** Tick of the first hop in this room, for elapsed-tick lines; -1 before it. */
    private static long firstHopTick = -1L;
    /** Hops sent in this room. */
    private static int hopsSent = 0;
    /** Most hops that were out ahead of a landing at once in this room (testkit 1202-sim-icefill-chain). */
    private static int aheadMax = 0;

    private static long sinceFirstHop() {
        return firstHopTick < 0 ? -1 : com.killer560.hub.util.SessionRecorderSink.tick() - firstHopTick;
    }

    private AutoIceFill() {
    }

    /** True once the finish tile was seen packed ice while he was in the room (reset when he leaves it). */
    static boolean isDone() {
        return done;
    }

    static void levelChanged(Minecraft client) {
        GUARD.levelChanged();
        CAMERA.drop();
        reset(client);
        CHEST.levelChanged();
    }

    static void tick(Minecraft client, String roomName) {
        // getAutoPath() copies the whole path: only while the guard can still learn from it or the auto runs.
        List<Vec3> raw = GUARD.observing() ? IceFillSolverFeature.getAutoPath() : null;
        if (raw != null) {
            GUARD.observe(raw.isEmpty());
        }
        AutoPuzzlesConfig cfg = AutoPuzzlesConfig.getInstance();
        if (!cfg.isAutoIceFillEnabled() || !ROOM.equals(roomName)) {
            if (wasInRoom) {
                reset(client);
            }
            wasInRoom = false;
            return;
        }
        if (raw == null) {
            raw = IceFillSolverFeature.getAutoPath();
        }
        wasInRoom = true;
        CAMERA.keep(client.player);
        if (done || CHEST.isActive() || CHEST.isOwed()) {
            // Secret Aura skips Ice Fill entirely, so the chests at the end are opened here.
            CHEST.start();
            CHEST.tick(client);
            return;
        }
        if (raw.isEmpty() || !GUARD.fresh()
                || com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            // Pure reads only, to name which of the four held it (the guard calls above have already run).
            if (raw.isEmpty()) {
                note("g-empty", "waiting: the solver has no path yet");
            } else if (com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
                note("g-screen", "waiting: a screen is open");
            } else {
                note("g-guard", "waiting: the guard holds it (solver data predates this world, or it is not trusted yet)");
            }
            return;
        }
        if (!raw.equals(sourcePath)) {
            sourcePath = raw;
            path = fillGaps(stupidStairs(raw));
            indexSections();
            lastIndex = -1;
            lastStood = -1;
            ticks = 0;
            stray = false;
            lastNote = "";
            note("path", "path built: {} solver point(s) -> {} hop point(s), {} to {}; {} section(s), starts at {}",
                    raw.size(), path.size(), path.get(0), path.get(path.size() - 1), sectionTiles.size(),
                    java.util.Arrays.toString(sectionStart));
        }
        int[] cr = DungeonModel.currentRoomClayAndRotation();
        if (cr == null) {
            note("noroom", "waiting: the live map has no clay corner/rotation for this room yet");
            return;
        }
        boolean paced = !cfg.isIceFillAdaptive();
        if (paced) {
            follow(client.player);
        }
        // Paced, the finish waits for the landing: a hop still out has not put him on the tile.
        if (client.level.getBlockState(PuzzleCoords.real(15, 71, 26, cr)).is(Blocks.PACKED_ICE)
                && !(paced && landedIndex < lastIndex)) {
            note("done", "done: the finish tile {} is packed ice - {} hop(s) sent, {} tick(s) since the first hop,"
                    + " {} break recovery(ies)", PuzzleCoords.real(15, 71, 26, cr), hopsSent, sinceFirstHop(), recoveries);
            done = true;
            REPOSITION.cancel(client);
            AutoReposition.releaseSneak(client);
            // The chest step begins in this tick, the body already on the chest (aimAhead below): its click goes now.
            CHEST.start(CAMERA, client.player);
            CHEST.tick(client);
            return;
        }
        if (gaveUp) {
            note("gaveup", "stopped: a break recovery did not finish - leave and re-enter the room to retry");
            return;
        }
        LocalPlayer player = client.player;
        // A BREAK COMES FIRST, before any reposition or hop: a section whose tiles have gone to air, or feet under
        // the section he was standing on. Everything else waits until that section is back.
        if (recovering < 0) {
            int broken = brokenSection(client);
            int fell = broken >= 0 ? -1 : fellFromSection(player);
            if (broken >= 0 || fell >= 0) {
                beginRecovery(client, broken >= 0 ? broken : fell,
                        broken >= 0 ? "its tiles are gone" : "you are on the floor below it");
            }
        }
        if (recovering >= 0) {
            recover(client, player, cfg);
            return;
        }
        if (REPOSITION.isActive()) {
            REPOSITION.tick(client);
            note("reposactive", "waiting: etherwarp reposition under way");
            return;
        }
        // 69.5..72.5 is the room-relative band of this room's three ice levels; the sim shifts every room vertically
        // (DungeonLayout.simYOffset(), zero on a real run). This is the way onto the fill, not back after a break.
        double floor = com.killer560.hub.livemap.DungeonLayout.simYOffset();
        // Back after a stop between sections (holdAfterSection): straight onto the next section's first tile, not over
        // the finished ones' packed ice again.
        int resume = lastIndex < 0 ? resumeSection(client) : -1;
        if (cfg.isEtherwarpReposition() && (player.getY() < 69.5 + floor || player.getY() > 72.5 + floor
                || resume > 0 && !onPoint(player, path.get(sectionStart[resume])))) {
            if (AutoPuzzleUtil.isMoving(player)) {
                note("reposmoving", "off the ice band at y {} - waiting for him to stop moving before a reposition",
                        player.getY());
                return;
            }
            for (int i = 0; i < path.size(); i++) {
                BlockPos below = BlockPos.containing(path.get(i)).below();
                int s = sectionOf[i];
                // An upper sheet's first tile stays plain ice once walked: it is the way on only while the sheet is unwalked.
                boolean walkedEntry = below.equals(entryTile(s)) && freshTiles(client, s) != fillCount(s);
                if (!walkedEntry && client.level.getBlockState(below).is(Blocks.ICE)) {
                    note("repos" + below, "off the ice band at y {} (band {}..{}) - etherwarp reposition onto {}",
                            player.getY(), 69.5 + floor, 72.5 + floor, below);
                    boolean started = REPOSITION.start(client, below, false, true, true);
                    if (!started) {
                        note("reposno" + below, "reposition onto {} refused (no etherwarp line from here)", below);
                    }
                    return;
                }
            }
        }
        if (!AutoPuzzleUtil.isAotv(player.getMainHandItem())) {
            note("aotv", "waiting: no Aspect of the Void/End in the main hand");
            return;
        }
        if (paced) {
            pace(client, player, cfg);
            return;
        }
        int index = pointAt(player);
        if (index == -1 || index >= path.size() - 1) {
            if (index == -1) {
                // The case that reads as "it froze": the last hop did not land on the next path point. Say where
                // he is, which point the auto expected, and the nearest one, so a stall names its own cause.
                int nearest = -1;
                double best = Double.MAX_VALUE;
                for (int i = 0; i < path.size(); i++) {
                    double d = path.get(i).distanceToSqr(player.getX(), player.getY() + 0.1, player.getZ());
                    if (d < best) {
                        best = d;
                        nearest = i;
                    }
                }
                String expected = lastIndex >= 0 && lastIndex < path.size() ? String.valueOf(path.get(lastIndex)) : "none";
                note("off" + lastIndex, "waiting: standing at ({}, {}, {}), which is no path point - "
                                + "expected point {} {}, nearest is point {} at {} block(s)",
                        String.format(java.util.Locale.ROOT, "%.3f", player.getX()),
                        String.format(java.util.Locale.ROOT, "%.3f", player.getY()),
                        String.format(java.util.Locale.ROOT, "%.3f", player.getZ()),
                        lastIndex, expected, nearest,
                        String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(best)));
                AutoPuzzleActivity.waitsForHim(CAMERA);
            } else {
                note("end", "at the last path point ({}) - nothing left to hop", index);
            }
            lastIndex = -1;
            return;
        }
        if (index != lastStood) {
            standTick = client.level.getGameTime();
            standLag = com.killer560.hub.util.ServerLag.mark();
        }
        lastStood = index;
        if (lastIndex == -1 || index > lastIndex) {
            lastIndex = index;
            ticks = 0;
        }
        if (lastIndex >= path.size() - 1) {
            CHEST.aimAhead(player, CAMERA, path.get(path.size() - 1)); // while the last hop is out
            return;
        }
        // A hop goes only from the point he is standing on, and waits for the last hop's landing (the stair step's too): two
        // uses reaching the server in one tick read as a two-tile move ("Don't move diagonally"). A landing that never comes
        // (a dropped use) is hopped again from where he stands.
        if (index != lastIndex) {
            if (++landWait >= LANDING_RESEND_TICKS + com.killer560.hub.util.ServerLag.ticksSince(hopLag)) {
                note("relanding" + lastIndex, "no landing on point {} {} tick(s) after its hop - hopping again from"
                        + " point {}, where he stands", lastIndex, landWait, index);
                lastIndex = index;
                ticks = 0;
                return;
            }
            // The landing is the server position packet that sets the gate's 1-tick teleport settle; one arriving after the hop's
            // 3-tick waiver ran out would deny the next hop and cost ~3 ticks.
            com.killer560.hub.util.ActionGate.expectSelfTeleport(com.killer560.hub.util.ActionGate.Actor.PUZZLE_WORLD, 2);
            if (!chainsHops(client, index)) {
                note("landing" + lastIndex, "waiting: hop to point {} not landed yet (standing on point {})",
                        lastIndex, index);
                return;
            }
        }
        if (player.isShiftKeyDown() || client.options.keyShift.isDown()) {
            // A use while sneaking is an etherwarp, not the one-block hop (an etherwarp reposition lets go of its
            // sneak in its landing tick; the server hears that a tick later).
            note("sneak" + lastIndex, "waiting: sneak is held - a hop now would be an etherwarp");
            return;
        }
        // Each section's first tile is waited for, adaptive or not: it turns packed ice when the server has him on it, and the
        // hop goes that tick; Hypixel never turns the first tile of the upper sheets, so a few ticks after landing it goes anyway.
        // Asked to stop between sections, it stops only on a finished section's last registered tile.
        if (holdsAtSectionEnd(client, true)) {
            return;
        }
        int section = sectionStartOf(lastIndex);
        boolean settled = section > 0 && index == lastIndex && client.level.getGameTime() - standTick
                >= SETTLE_TICKS + com.killer560.hub.util.ServerLag.ticksSince(standLag);
        if (section >= 0 && !settled && client.level.getBlockState(BlockPos.containing(path.get(lastIndex)).below())
                .is(Blocks.ICE)) {
            ticks = Math.min(ticks + 1, Integer.MAX_VALUE - 1);
            note("first" + lastIndex, "section {}: waiting for its first tile (point {}) to register before hopping on",
                    section + 1, lastIndex);
            return;
        }
        // ticks is only advanced on a tick we did NOT warp on: >= (not ==) so that a tick the gate holds back simply
        // leaves the warp due, and the very next allowed tick takes it. The unblocked cadence is unchanged.
        // Adaptive: no fixed delay, the next hop goes once the server has taken the tile he stands on (plain ice turns packed),
        // so lag cannot make it fail. Start and stair points are not ice and go at once. Hopping ahead of a landing
        // (chainsHops), the tile he stands on is the one the server must have taken.
        int judged = index < lastIndex ? index : lastIndex;
        Vec3 here = path.get(judged);
        if (!settled && client.level.getBlockState(BlockPos.containing(here).below()).is(Blocks.ICE)) {
            note("wait" + lastIndex, "adaptive: waiting for point {}'s tile to turn to packed ice", judged);
            return;
        }
        if (index == lastIndex) {
            ticks = Integer.MAX_VALUE - 1;
        }
        if (ticks + 1 >= cfg.getIceFillDelayTicks()) {
            hop(client, player, cfg, index);
        } else {
            LOGGER.debug("[AutoIceFill] point {}: delay tick {} of {}", lastIndex, ticks + 1, cfg.getIceFillDelayTicks());
            ticks++;
        }
    }

    /** The hop from path point {@link #lastIndex} to the next one; {@code standing} is the point he is on. */
    private static void hop(Minecraft client, LocalPlayer player, AutoPuzzlesConfig cfg, int standing) {
        Vec3 current = path.get(lastIndex);
        Vec3 next = path.get(lastIndex + 1);
        // The first hop follows the trip that brought him here, and is aimed this tick from the point he stands on:
        // the gate's 6-tick teleport settle after that landing held hop 0 from tick 6429 to 6435 of his 11-27 run
        // (reledger-1127pm). Later hops keep the settle after any teleport that is not their own landing.
        if (lastIndex == 0) {
            com.killer560.hub.util.ActionGate.expectSelfTeleport(com.killer560.hub.util.ActionGate.Actor.PUZZLE_WORLD, 1);
        }
        float[] dir = sendHop(client, player, current, next);
        if (dir == null) {
            note("gate" + lastIndex, "hop {} held back by the action gate this tick", lastIndex);
            return; // gate held this tick back - nothing warped, so lastIndex / ticks must not move
        }
        // "standing on" is the path point he is really on this tick. It differs from the hop's own start
        // only when the last hop has not landed yet, and then this hop is aimed from a point he is not at.
        if (firstHopTick < 0) {
            firstHopTick = com.killer560.hub.util.SessionRecorderSink.tick();
        }
        hopsSent++;
        aheadMax = Math.max(aheadMax, lastIndex - standing);
        note("hop" + lastIndex, "hop {} -> {}: from {} to {} (yaw {}, pitch {}), standing on point {}, item {},"
                        + " section {}, delay {} tick(s){}, hop #{} at {} tick(s) since the first",
                lastIndex, lastIndex + 1, current, next, String.format(java.util.Locale.ROOT, "%.1f", dir[0]),
                String.format(java.util.Locale.ROOT, "%.1f", dir[1]), standing,
                player.getMainHandItem().getHoverName().getString(),
                lastIndex < sectionOf.length ? sectionOf[lastIndex] + 1 : -1, cfg.getIceFillDelayTicks(),
                cfg.isIceFillAdaptive() ? " (adaptive)" : "", hopsSent, sinceFirstHop());
        lastIndex++;
        ticks = 0;
        landWait = 0;
        hopLag = com.killer560.hub.util.ServerLag.mark();
    }

    /** Stopping between sections was asked and the newest hop goes to a finished section's last tile. */
    private static boolean holdsAtSectionEnd(Minecraft client, boolean landed) {
        if (!holdAfterSection || !endsSection(lastIndex)) {
            return false;
        }
        int section = sectionOf[lastIndex];
        if (landed && heldAfter == 0 && freshTiles(client, section) == 0) {
            heldAfter = section + 1;
            note("held" + lastIndex, "section {} of {} done - holding here, asked to stop between sections", section + 1,
                    sectionStart.length);
            // Let go as the finish tile does, so the camera's lease no longer holds Auto Secret for the Quiz trip.
            CAMERA.release(client.player);
            AutoPuzzleActivity.paused("stopped after section " + (section + 1) + " as asked, the rest comes later");
        }
        return true;
    }

    /** The path point he is standing on, or -1. */
    private static int pointAt(LocalPlayer player) {
        for (int i = 0; i < path.size(); i++) {
            if (onPoint(player, path.get(i))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Adaptive off: follows the landings of the hops that are out. A landing on no later point up to {@link #lastIndex}, or
     * none at all for too long, means a use was dropped or he was moved: once he is still, lastIndex goes back to him.
     */
    private static void follow(LocalPlayer player) {
        if (lastIndex < 0 || landedIndex >= lastIndex && !stray) {
            return;
        }
        quiet = player.position().equals(seenPos) ? quiet + 1 : 0;
        seenPos = player.position();
        int at = pointAt(player);
        if (!stray) {
            if (at > landedIndex && at <= lastIndex) {
                landedIndex = at;
                quiet = 0;
                return;
            }
            if (at == landedIndex && quiet < LANDING_RESEND_TICKS + com.killer560.hub.util.ServerLag.ticksSince(hopLag)) {
                return;
            }
            stray = true;
            note("stray" + lastIndex, "the landings left the path (point {} landed, {} sent, now on point {}, {} still"
                    + " tick(s)) - holding until he is still", landedIndex, lastIndex, at, quiet);
        }
        if (quiet >= STRAY_STILL_TICKS + com.killer560.hub.util.ServerLag.ticksSince(hopLag)) {
            note("resync" + at, "going on from point {}, where he stands", at);
            stray = false;
            lastIndex = landedIndex = at;
            ticks = 0;
        }
    }

    /**
     * Adaptive off: a hop every "Ice Fill Delay" client ticks, each aimed from its own path point, waiting for no landing,
     * tile or section start. A tick the gate holds leaves the hop due.
     */
    private static void pace(Minecraft client, LocalPlayer player, AutoPuzzlesConfig cfg) {
        ticks++;
        if (stray) {
            return;
        }
        // Nothing out and he has left the point the next hop is aimed from: start again from where he stands.
        if (lastIndex >= 0 && landedIndex == lastIndex && !onPoint(player, path.get(lastIndex))) {
            lastIndex = -1;
        }
        if (lastIndex < 0) {
            int at = pointAt(player);
            if (at < 0 || at >= path.size() - 1) {
                note("paceoff" + at, "waiting: standing on {} ({})", at < 0 ? "no path point" : "the last path point",
                        player.position());
                if (at < 0) {
                    AutoPuzzleActivity.waitsForHim(CAMERA);
                }
                return;
            }
            lastIndex = landedIndex = at;
        }
        lastStood = landedIndex;
        if (landedIndex < lastIndex) {
            // Our own landings: neither the teleport settle nor the position packet's quiet tick may eat a tick of the pace.
            com.killer560.hub.util.ActionGate.expectSelfTeleport(com.killer560.hub.util.ActionGate.Actor.PUZZLE_WORLD, 2);
        }
        if (lastIndex >= path.size() - 1) {
            CHEST.aimAhead(player, CAMERA, path.get(path.size() - 1));
            return;
        }
        if (player.isShiftKeyDown() || client.options.keyShift.isDown()) {
            note("sneak" + lastIndex, "waiting: sneak is held - a hop now would be an etherwarp");
            return;
        }
        if (!holdsAtSectionEnd(client, landedIndex == lastIndex) && ticks >= cfg.getIceFillDelayTicks()) {
            boolean noneOut = landedIndex == lastIndex;
            int before = lastIndex;
            hop(client, player, cfg, landedIndex);
            if (noneOut && lastIndex > before) {
                quiet = 0;
                seenPos = player.position();
            }
        }
    }

    /** Ticks (plus any server stall) on an upper sheet's first tile, which may stay plain ice, before the next hop goes. */
    private static final int SETTLE_TICKS = 6;
    private static long standTick = 0L;
    private static long standLag = 0L;

    /** Hops sent ahead of the last landing at most, while {@link #chainsHops} chains them. */
    private static final int CHAIN_MAX = 4;

    /**
     * The next hop may go before the last one landed, only with Zero Ping Etherwarp working for Auto Puzzles. Every hop is
     * aimed from its own path point, and he is never moved here. A section's first tile and Adaptive still wait for the
     * server, at most {@link #CHAIN_MAX} hops are out, and none goes ahead while the server stalls (two uses in one server
     * tick are the two-tile move that breaks a section). Nothing chains from a first tile still plain ice: no turn has
     * shown the server has him there.
     */
    private static boolean chainsHops(Minecraft client, int standing) {
        com.killer560.hub.zpew.ZeroPingEtherwarpConfig z = com.killer560.hub.zpew.ZeroPingEtherwarpConfig.getInstance();
        return standing < lastIndex && lastIndex - standing < CHAIN_MAX && z.isActiveHere()
                && z.worksFor(com.killer560.hub.zpew.ZpewSource.AUTO_PUZZLES)
                && com.killer560.hub.util.ServerLag.ticksSince(hopLag) == 0
                && !(sectionStartOf(standing) >= 0 && client.level.getBlockState(BlockPos.containing(path.get(standing)).below())
                        .is(Blocks.ICE));
    }

    /**
     * Splits {@link #path} into its sections. A section is one of the room's three ice sheets, and they sit at three
     * different heights, so a point's section is the order its height first appears along the path. Stair midpoints
     * stand on the solid step between two sheets and are no section's tile.
     */
    private static void indexSections() {
        List<Long> heights = new ArrayList<>();
        sectionOf = new int[path.size()];
        List<List<BlockPos>> tiles = new ArrayList<>();
        List<Integer> starts = new ArrayList<>();
        for (int i = 0; i < path.size(); i++) {
            Vec3 p = path.get(i);
            long key = Math.round(p.y * 10);
            int s = heights.indexOf(key);
            if (s < 0) {
                heights.add(key);
                s = heights.size() - 1;
                tiles.add(new ArrayList<>());
                starts.add(-1);
            }
            sectionOf[i] = s;
            if (MIDPOINTS.contains(p)) {
                continue;
            }
            BlockPos tile = BlockPos.containing(p).below();
            if (!tiles.get(s).contains(tile)) {
                tiles.get(s).add(tile);
            }
            if (starts.get(s) < 0) {
                starts.set(s, i);
            }
        }
        sectionTiles = tiles;
        sectionStart = starts.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Point {@code i} is a section's last tile and a later section follows (the next point is a stair or that section). */
    private static boolean endsSection(int i) {
        return i >= 0 && i + 1 < path.size() && sectionOf[i] + 1 < sectionStart.length && !MIDPOINTS.contains(path.get(i))
                && (MIDPOINTS.contains(path.get(i + 1)) || sectionOf[i + 1] != sectionOf[i]);
    }

    /** The first section not begun when every one before it is finished (a fill stopped between sections), else -1. */
    private static int resumeSection(Minecraft client) {
        for (int s = 0; s < sectionTiles.size(); s++) {
            int fresh = freshTiles(client, s);
            if (fresh > 0) {
                return fresh == fillCount(s) ? s : -1;
            }
        }
        return -1;
    }

    /** Stop between sections (true) or carry on (false); Auto Secret asks it every tick of an Ice Fill. */
    static void holdAfterSection(boolean on) {
        holdAfterSection = on;
    }

    /** Sections finished when a stop asked for by {@link #holdAfterSection} took hold; 0 before. */
    static int heldAfterSection() {
        return heldAfter;
    }

    /** The section whose first tile is path point {@code index}, or -1. */
    private static int sectionStartOf(int index) {
        for (int s = 0; s < sectionStart.length; s++) {
            if (sectionStart[s] == index) {
                return s;
            }
        }
        return -1;
    }

    /** The first section with at least half its tiles gone to air - broken, waiting to come back - or -1. */
    private static int brokenSection(Minecraft client) {
        for (int s = 0; s < sectionTiles.size(); s++) {
            if (isBroken(client, s)) {
                return s;
            }
        }
        return -1;
    }

    private static boolean isBroken(Minecraft client, int s) {
        List<BlockPos> tiles = sectionTiles.get(s);
        int air = 0;
        for (BlockPos t : tiles) {
            if (client.level.getBlockState(t).isAir()) {
                air++;
            }
        }
        return !tiles.isEmpty() && air * 2 >= tiles.size();
    }

    /** How much of the fill's last section is walked (0..1), -1 before its path is known (PartyOccupancy's Ice Fill rule). */
    public static double lastSectionWalked(Minecraft client) {
        if (sectionTiles.isEmpty() || client.level == null || sectionTiles.get(sectionTiles.size() - 1).isEmpty()) {
            return -1;
        }
        List<BlockPos> last = sectionTiles.get(sectionTiles.size() - 1);
        return 1.0 - freshTiles(client, sectionTiles.size() - 1) / (double) fillCount(sectionTiles.size() - 1);
    }

    /** Tiles of section {@code s} still plain ice, leaving out an upper sheet's first tile (Hypixel never turns it). */
    private static int freshTiles(Minecraft client, int s) {
        int fresh = 0;
        BlockPos entry = entryTile(s);
        for (BlockPos t : sectionTiles.get(s)) {
            if (!t.equals(entry) && client.level.getBlockState(t).is(Blocks.ICE)) {
                fresh++;
            }
        }
        return fresh;
    }

    /** The tile of section {@code s}'s first point when it is an upper sheet, else null. */
    private static BlockPos entryTile(int s) {
        return s > 0 && s < sectionStart.length ? BlockPos.containing(path.get(sectionStart[s])).below() : null;
    }

    /** How many tiles of section {@code s} {@link #freshTiles} counts. */
    private static int fillCount(int s) {
        BlockPos entry = entryTile(s);
        return sectionTiles.get(s).size() - (entry != null && sectionTiles.get(s).contains(entry) ? 1 : 0);
    }

    /** The section he was last standing on, if his feet are now well under it - "on the floor below it". */
    private static int fellFromSection(LocalPlayer player) {
        if (lastStood < 0 || lastStood >= path.size()) {
            return -1;
        }
        double feet = path.get(lastStood).y - 0.1;
        return player.getY() < feet - FELL_BELOW ? sectionOf[lastStood] : -1;
    }

    /**
     * Standing on path point {@code p} (feet 0.1 under it), or hovering {@link #HOVER} over it the tick an etherwarp
     * landed him there; exact Y alone misread the landing tick as "no path point".
     */
    private static boolean onPoint(LocalPlayer player, Vec3 p) {
        double over = player.getY() + 0.1 - p.y;
        return Math.abs(player.getX() - p.x) < EPS && Math.abs(player.getZ() - p.z) < EPS && over > -EPS
                && over < HOVER;
    }

    /**
     * A look that etherwarps him onto {@code tile} whichever eye height the server casts from, or null. Every face point is
     * tried and a look is taken only when it holds (TeleportUtils.holdsOn) from all three eyes, since landing on a
     * neighboring tile spends it and breaks the walk.
     */
    static float[] firmAim(LocalPlayer player, BlockPos tile) {
        Vec3 feet = player.position();
        Vec3 eye = feet.add(0, AutoPuzzleUtil.EYE_SNEAKING, 0);
        double[] grid = {0.5, 0.3, 0.7, 0.15, 0.85};
        for (net.minecraft.core.Direction face : net.minecraft.core.Direction.values()) {
            for (double u : grid) {
                for (double v : grid) {
                    Vec3 point = facePoint(tile, face, u, v);
                    var r = com.killer560.hub.livemap.autoclear.TeleportUtils.getDirection(eye, point);
                    if (holdsFromEveryEye(feet, r.yaw(), r.pitch(), tile)) {
                        return new float[]{r.yaw(), r.pitch()};
                    }
                }
            }
        }
        return null;
    }

    static boolean holdsFromEveryEye(Vec3 feet, float yaw, float pitch, BlockPos tile) {
        for (double h : SERVER_EYES) {
            if (!com.killer560.hub.livemap.autoclear.TeleportUtils.holdsOn(feet.add(0, h, 0), yaw, pitch, 57.0, tile)) {
                return false;
            }
        }
        return true;
    }

    private static Vec3 facePoint(BlockPos b, net.minecraft.core.Direction face, double u, double v) {
        double x = b.getX(), y = b.getY(), z = b.getZ();
        return switch (face.getAxis()) {
            case X -> new Vec3(x + (face.getStepX() > 0 ? 1 : 0), y + u, z + v);
            case Y -> new Vec3(x + u, y + (face.getStepY() > 0 ? 1 : 0), z + v);
            case Z -> new Vec3(x + u, y + v, z + (face.getStepZ() > 0 ? 1 : 0));
        };
    }

    /** Stops every hop, warp and walk this auto has going, and starts waiting for section {@code s} to come back. */
    private static void beginRecovery(Minecraft client, int s, String why) {
        stopMoving(client);
        lastIndex = -1;
        lastStood = -1;
        ticks = 0;
        stray = false;
        recoveries++;
        if (recoveries > MAX_RECOVERIES) {
            giveUp(client, "section " + (s + 1) + " broke " + recoveries + " times in this room");
            return;
        }
        recovering = s;
        awaitingRegen = true;
        recoveryTicks = 0;
        LOGGER.info("[AutoIceFill] recovery: section {} broke ({}) - paused, waiting for it to regenerate "
                + "(break {} in this room)", s + 1, why, recoveries);
        ModChat.send(AutoPuzzlesFeature.CHAT, ModChat.bad("Auto Ice Fill: section " + (s + 1) + " broke"),
                ModChat.text(" - paused until it regenerates."));
    }

    /**
     * One tick of a recovery: wait until every tile of the broken section is fresh ice, then get back onto its first tile
     * (etherwarp reposition, or an Interactive Map walk without a line) and hand back to the hops. Earlier sections stay finished.
     */
    private static void recover(Minecraft client, LocalPlayer player, AutoPuzzlesConfig cfg) {
        int s = recovering;
        if (++recoveryTicks == 1) {
            recoveryLag = com.killer560.hub.util.ServerLag.mark();
        }
        if (awaitingRegen) {
            int fresh = freshTiles(client, s);
            int total = fillCount(s);
            if (fresh < total) {
                if (recoveryTicks >= REGEN_TIMEOUT_TICKS + com.killer560.hub.util.ServerLag.ticksSince(recoveryLag)) {
                    giveUp(client, "section " + (s + 1) + " did not regenerate in " + REGEN_TIMEOUT_TICKS / 20
                            + "s (" + fresh + " of " + total + " tiles back)");
                    return;
                }
                note("regen" + s, "recovery: paused, waiting for section {} to regenerate ({} of {} tile(s) "
                        + "fresh ice)", s + 1, fresh, total);
                return;
            }
            awaitingRegen = false;
            LOGGER.info("[AutoIceFill] recovery: section {} regenerated after {} tick(s) - getting back onto its "
                    + "start {}", s + 1, recoveryTicks, sectionTiles.get(s).get(0));
            recoveryTicks = 0;
        }
        if (isBroken(client, s)) {
            // Broke again before he was back on it (or the warp back went wrong) - wait for it all over again.
            stopMoving(client);
            awaitingRegen = true;
            recoveryTicks = 0;
            LOGGER.info("[AutoIceFill] recovery: section {} broke again before he was back on it - waiting", s + 1);
            return;
        }
        Vec3 start = path.get(sectionStart[s]);
        Vec3 stair = sectionStart[s] > 0 && MIDPOINTS.contains(path.get(sectionStart[s] - 1))
                ? path.get(sectionStart[s] - 1) : null;
        if (onPoint(player, start) || stair != null && onPoint(player, stair)) {
            LOGGER.info("[AutoIceFill] recovery: back on section {}'s {} ({}, {}, {}) after {} tick(s) - continuing",
                    s + 1, onPoint(player, start) ? "start" : "stair step",
                    String.format(java.util.Locale.ROOT, "%.2f", player.getX()),
                    String.format(java.util.Locale.ROOT, "%.2f", player.getY()),
                    String.format(java.util.Locale.ROOT, "%.2f", player.getZ()), recoveryTicks);
            recovering = -1;
            lastIndex = -1;
            ticks = 0;
            mapWalkOurs = false;
            warpTarget = null;
            lastNote = "";
            return;
        }
        if (REPOSITION.isActive()) {
            Vec3 used = REPOSITION.usePos();
            if (REPOSITION.inFlight() && used != null && warpTarget != null
                    && player.position().distanceToSqr(used) > 0.25 && !AutoPuzzleUtil.at(player, warpTarget)) {
                // Landed, but not on the block it was aimed at: say so now, not after the 40-tick arrival timeout, and warp again from here.
                LOGGER.info("[AutoIceFill] recovery: the warp onto {} landed at ({}, {}, {}) instead - warping again",
                        AutoPuzzleUtil.fmt(warpTarget), String.format(java.util.Locale.ROOT, "%.2f", player.getX()),
                        String.format(java.util.Locale.ROOT, "%.2f", player.getY()),
                        String.format(java.util.Locale.ROOT, "%.2f", player.getZ()));
                REPOSITION.cancel(client);
                warpTarget = null;
                return;
            }
            REPOSITION.tick(client);
            note("retrepos" + s, "recovery: etherwarp back onto section {}'s start under way", s + 1);
            return;
        }
        if (mapWalkOurs) {
            if (Activities.isRunning("mapwarps")) {
                note("retwalking" + s, "recovery: map walk back to section {}'s start under way", s + 1);
                return;
            }
            LOGGER.info("[AutoIceFill] recovery: map walk to section {}'s start ended after {} tick(s), player at"
                            + " ({}, {}, {})", s + 1, recoveryTicks,
                    String.format(java.util.Locale.ROOT, "%.2f", player.getX()),
                    String.format(java.util.Locale.ROOT, "%.2f", player.getY()),
                    String.format(java.util.Locale.ROOT, "%.2f", player.getZ()));
            mapWalkOurs = false;
        }
        if (recoveryTicks >= RETURN_TIMEOUT_TICKS + com.killer560.hub.util.ServerLag.ticksSince(recoveryLag)) {
            giveUp(client, "could not get back onto section " + (s + 1) + "'s start in "
                    + RETURN_TIMEOUT_TICKS / 20 + "s");
            return;
        }
        BlockPos tile = sectionTiles.get(s).get(0);
        if (!cfg.isEtherwarpReposition()) {
            note("retnorepos" + s, "recovery: section {} is back - Etherwarp Reposition is off, so stand on its "
                    + "start {} to carry on", s + 1, tile);
            AutoPuzzleActivity.waitsForHim(CAMERA);
            return;
        }
        if (AutoPuzzleUtil.isMoving(player)) {
            note("retmoving" + s, "recovery: waiting for him to stop moving before warping back to {}", tile);
            return;
        }
        // The section's first tile with a look that lands on it from every eye height; else the stair step before it
        // (solid, no tile of any section, so a near miss spends nothing); else the usual aim onto the tile, as before.
        BlockPos target = tile;
        float[] aim = AutoPuzzleUtil.etherwarpAim(client.level, player, tile) == null ? null : firmAim(player, tile);
        if (aim == null && stair != null) {
            BlockPos step = BlockPos.containing(stair).below();
            float[] stepAim = firmAim(player, step);
            if (stepAim != null) {
                target = step;
                aim = stepAim;
            }
        }
        if (REPOSITION.start(client, target, false, true, true, aim)) {
            warpTarget = target;
            note("ret" + s, "recovery: etherwarping back onto section {}'s {} {} ({})", s + 1,
                    target == tile ? "start" : "stair step", target,
                    aim == null ? "no look lands on it from every eye height - the usual aim" : "a look that lands from"
                            + " every eye height");
            return;
        }
        if (AutoPuzzleUtil.pathIfMapOn(tile, null)) {
            mapWalkOurs = true;
            note("retwalk" + s, "recovery: no etherwarp line onto section {}'s start {} - walking there with the "
                    + "Interactive Map", s + 1, tile);
            return;
        }
        note("retwait" + s, "recovery: waiting - no etherwarp line onto section {}'s start {} from here, and "
                + "pathing / the Interactive Map is off", s + 1, tile);
    }

    /** Cancels this auto's own reposition and map walk and lets go of sneak. Never touches anything it did not start. */
    private static void stopMoving(Minecraft client) {
        REPOSITION.cancel(client);
        AutoReposition.releaseSneak(client);
        if (mapWalkOurs) {
            mapWalkOurs = false;
            Activities.stop("mapwarps", "");
        }
    }

    /** One hop: a use aimed from {@code current}'s eye at {@code next}, under the free camera. Its look, or null when the
     *  gate held it back this tick (nothing sent). */
    private static float[] sendHop(Minecraft client, LocalPlayer player, Vec3 current, Vec3 next) {
        float[] dir = AutoPuzzleUtil.direction(new Vec3(current.x, current.y - 0.1 + player.getEyeHeight(), current.z), next);
        CAMERA.engage(player); // before the aim turns him
        if (!AutoPuzzleUtil.useItemRotated(client, player, dir[0], dir[1])) {
            return null;
        }
        // This warp is our own, so waive the gate's teleport stand-down for the next hop - otherwise the 6-tick teleport
        // window would override the 2-tick Delay setting on every single step of the path.
        com.killer560.hub.util.ActionGate.expectSelfTeleport(com.killer560.hub.util.ActionGate.Actor.PUZZLE_WORLD);
        return dir;
    }

    /** For the testkit's GrimAC case (GrimAC has no Ice Fill room): one hop exactly as the auto sends it, true when sent. */
    static boolean hopForTest(Minecraft client, Vec3 current, Vec3 next) {
        return client.player != null && sendHop(client, client.player, current, next) != null;
    }

    /** testkit (a Grim session, no dungeon room): the turn onto {@code chest} from {@code feet}, then the chest step on it. */
    static void aimAheadForTest(Minecraft client, BlockPos chest, Vec3 feet) {
        RewardChest.aimAt(client.player, CAMERA, feet, chest);
    }

    static void chestForTest(Minecraft client, BlockPos chest, boolean start) {
        if (start) {
            CHEST.reset(client);
            CHEST.startAt(chest);
        }
        CHEST.tick(client);
    }

    static int chestClicksForTest() {
        return CHEST.clicks();
    }

    /**
     * For the testkit's GrimAC case: one client tick of the paced hops along {@code lane} (a new list starts over). The hops
     * sent since the lane started.
     */
    static int paceForTest(Minecraft client, List<Vec3> lane) {
        if (path != lane) {
            path = lane;
            sectionOf = new int[lane.size()];
            sectionStart = new int[]{0};
            lastIndex = -1;
            ticks = 0;
            stray = false;
            hopsSent = 0;
        }
        follow(client.player);
        pace(client, client.player, AutoPuzzlesConfig.getInstance());
        return hopsSent;
    }

    static int aheadForTest() {
        return aheadMax;
    }

    /** Testkit 1118-grim-icefill: the run is over, the camera goes back. */
    static void endHopsForTest(Minecraft client) {
        CAMERA.release(client.player);
        path = List.of();
        sourcePath = List.of();
        hopsSent = 0;
    }

    private static void giveUp(Minecraft client, String why) {
        stopMoving(client);
        recovering = -1;
        awaitingRegen = false;
        gaveUp = true;
        // A stopped auto holds nothing, so the camera is not left held after a give-up.
        CAMERA.release(client.player);
        LOGGER.info("[AutoIceFill] recovery: gave up - {}", why);
        ModChat.send(AutoPuzzlesFeature.CHAT, ModChat.bad("Auto Ice Fill stopped: "), ModChat.text(why
                + ". Leave and re-enter the room to try again."));
        AutoPuzzleActivity.gaveUp(ROOM);
    }

    /** The reference fillGaps: insert 1-block interpolated points between consecutive path points. */
    private static List<Vec3> fillGaps(List<Vec3> points) {
        if (points.isEmpty()) {
            return points;
        }
        List<Vec3> updated = new ArrayList<>(points.size() * 2);
        for (int i = 0; i < points.size() - 1; i++) {
            Vec3 p1 = points.get(i);
            Vec3 p2 = points.get(i + 1);
            updated.add(p1);
            double dx = p2.x - p1.x;
            double dy = p2.y - p1.y;
            double dz = p2.z - p1.z;
            int steps = (int) Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
            for (int s = 1; s < steps; s++) {
                double r = (double) s / steps;
                updated.add(new Vec3(p1.x + dx * r, p1.y + dy * r, p1.z + dz * r));
            }
        }
        updated.add(points.get(points.size() - 1));
        return updated;
    }

    /**
     * Adds a midpoint before the first point at y 71.1 and before the first at y 72.1 (the two steps up out of the basin).
     * Both heights carry the sim's floor shift {@code SimAltitude.offset()}, or the comparisons never match there.
     */
    private static List<Vec3> stupidStairs(List<Vec3> points) {
        if (points.isEmpty()) {
            return points;
        }
        double shift = com.killer560.hub.livemap.DungeonLayout.simYOffset();
        double first = 71.1 + shift;
        double second = 72.1 + shift;
        MIDPOINTS.clear();
        List<Vec3> updated = new ArrayList<>(points.size() + 2);
        Vec3 lastPoint = points.get(0);
        boolean added71 = false;
        boolean added72 = false;
        for (Vec3 point : points) {
            if (!added71 && Math.abs(point.y - first) < EPS) {
                Vec3 mid = new Vec3((lastPoint.x + point.x) / 2, first, (lastPoint.z + point.z) / 2);
                MIDPOINTS.add(mid);
                updated.add(mid);
                added71 = true;
            } else if (!added72 && Math.abs(point.y - second) < EPS) {
                Vec3 mid = new Vec3((lastPoint.x + point.x) / 2, second, (lastPoint.z + point.z) / 2);
                MIDPOINTS.add(mid);
                updated.add(mid);
                added72 = true;
            }
            updated.add(point);
            lastPoint = point;
        }
        return updated;
    }

    private static void reset(Minecraft client) {
        if (hopsSent > 0 || !path.isEmpty()) {
            LOGGER.info("[AutoIceFill] reset: left the room, switched off or changed world - {} hop(s) sent, last"
                            + " point {} of {}, done={}, gaveUp={}, {} tick(s) since the first hop (tick {})",
                    hopsSent, lastIndex, path.size(), done, gaveUp, sinceFirstHop(),
                    com.killer560.hub.util.SessionRecorderSink.tick());
        }
        hopsSent = 0;
        firstHopTick = -1L;
        CAMERA.release(client.player);
        if (recovering >= 0) {
            LOGGER.info("[AutoIceFill] recovery of section {} abandoned - left the room or switched off", recovering + 1);
        }
        stopMoving(client);
        recovering = -1;
        awaitingRegen = false;
        recoveryTicks = 0;
        recoveries = 0;
        gaveUp = false;
        holdAfterSection = false;
        heldAfter = 0;
        lastStood = -1;
        landWait = 0;
        hopLag = 0L;
        aheadMax = 0;
        warpTarget = null;
        landedIndex = -1;
        stray = false;
        sectionOf = new int[0];
        sectionTiles = List.of();
        sectionStart = new int[0];
        sourcePath = List.of();
        path = List.of();
        lastIndex = -1;
        ticks = 0;
        done = false;
        CHEST.reset(client);
        lastNote = "";
    }
}
