package com.killer560.hub.autopuzzles;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.livemap.autoclear.TeleportUtils;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.puzzlesolvers.IcePathSolverConfig;
import com.killer560.hub.puzzlesolvers.IcePathSolverFeature;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.AttackCooldown;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.SessionRecorderSink;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Silverfish;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Auto Ice Path on top of {@link IcePathSolverFeature}: it hits the silverfish with whatever is in hand from anywhere in reach, looking along
 * the board toward the next stop, because Hypixel slides it along the board axis nearest the look it last heard. A hit counts from the tick
 * the silverfish has reached its stop on the server, where the client draws it up to 1.2 blocks short of the stop for {@link #DRAWN_LATE}
 * ticks more, and GrimAC judges a hit by where the client draws it. So while it slides he warps to a spot by the stop from which both places
 * lie along the next slide ("Etherwarp Reposition"; with it off you stand there yourself), and after the last hit onto the exit, turned to the
 * reward chest. {@link #MISSES_TO_BOW} hits in a row that move nothing hand the rest of the visit to the shortbow, shot straight down from the
 * silverfish's cell.
 * <p>
 * Every decline is logged once per change of reason, and every hit and shot with its yaw and target.
 */
final class AutoIcePath {

    private static final Logger LOGGER = ModLog.get("killer560smod-autopuzzles");
    private static final String ROOM = "Ice Path";
    /** Hypixel's answer to a hit that came before the end of a slide. */
    static final String REFUSED = "You cannot hit the silverfish while it's moving!";
    /** Reach to the silverfish from the eye, a little under what the game allows. */
    private static final double REACH = 2.9;
    /** How far off the next slide's axis a look may point, sideways per block along it (40 degrees; from 45 on it is another axis). */
    private static final double MAX_OFF = 0.84;
    /** How far off the middle of the silverfish (0.4 wide) a look may aim. */
    private static final double INSET = 0.15;
    /** Ticks from its stop on the server until the client draws the silverfish there. */
    /** Hypixel takes the silverfish away about 3 ticks after it rests at the exit; one still there after this many is no longer waited for. */
    private static final int EXIT_TICKS = 10;
    private static final int DRAWN_LATE = 3;
    /** Ticks after which a search for a warp that found none runs again from the same place. */
    private static final int SEARCH_AGAIN = 10;
    /** Most ticks added to each hit for the ones {@link #REFUSED}. */
    private static final int MAX_SETTLE = 3;
    private static final int MISSES_TO_BOW = 2;
    /** Hits or shots at one resting cell before it is worth a WARN that the silverfish is not moving. */
    private static final int STUCK = 3;
    private static final long NEVER = Long.MIN_VALUE / 2;

    private static final AutoGuard GUARD = new AutoGuard("Auto Ice Path", "Ice Path Solver");
    /** Held from the first aim until the silverfish reaches the exit (see {@link FreeCam}). */
    private static final FreeCam CAMERA = new FreeCam("IcePath");
    private static final AutoReposition REPOSITION = new AutoReposition("IcePath", CAMERA);
    /** The reward chest in the alcove past the exit gap (row -1 is relative z 25; see {@link RewardChest}). */
    private static final RewardChest CHEST = new RewardChest("Ice Path", new int[]{15, 67, 28},
            new int[]{4, 60, 23, 26, 76, 31}, 1);

    /** Tick of the first hit or shot this visit, -1 before it: after it a silverfish that is gone is one it got out. */
    private static long firstShoveTick = -1L;
    /** Stops left when the last hit went - 1 means that one sends it out of the exit. */
    private static int stopsLeftAtShove = Integer.MAX_VALUE;
    private static long lastHit = NEVER;
    /** First tick the silverfish takes another hit: it is immune for a while after one. */
    private static long nextHit = NEVER;
    /** Ticks a hit waits past the end of a slide: one for each {@link #REFUSED} on this visit. */
    private static int settle = 0;
    private static long lastShotTime = 0L;
    /** Hits moved nothing on this visit: the shortbow has it. */
    private static boolean bow = false;
    private static boolean wasInRoom = false;
    private static String lastSaid = null;
    private static BlockPos shoveCell = null;
    private static int shovesAtCell = 0;
    /** The warp under way goes here, and spots by a stop no warp of this visit came to. */
    private static BlockPos warpSpot = null;
    private static final Set<BlockPos> NEVER_REACHED = new HashSet<>();
    /** Where and when a search for a warp last found none. */
    private static Vec3 searchedFrom = null;
    private static long searchedAt = NEVER;

    private AutoIcePath() {
    }

    static void levelChanged(Minecraft client) {
        GUARD.levelChanged();
        CAMERA.drop();
        reset(client);
        CHEST.levelChanged();
    }

    /** One INFO line per change of state, so a per-tick decline is one line, not twenty a second. */
    private static void say(String what) {
        if (what.equals(lastSaid)) {
            return;
        }
        lastSaid = what;
        LOGGER.info("[AutoIcePath] {} (tick {})", what, SessionRecorderSink.tick());
    }

    static void tick(Minecraft client, String roomName) {
        if (GUARD.observing()) { // only read while the guard can still learn from it
            GUARD.observe(IcePathSolverFeature.getPath().isEmpty());
        }
        AutoPuzzlesConfig cfg = AutoPuzzlesConfig.getInstance();
        if (!ROOM.equals(roomName)) {
            if (wasInRoom) {
                reset(client);
                GUARD.leftRoom();
            }
            wasInRoom = false;
            lastSaid = null;
            return;
        }
        if (!cfg.isAutoIcePathEnabled()) {
            if (wasInRoom) {
                reset(client);
            }
            wasInRoom = false;
            if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
                say("in Ice Path - Auto Ice Path is off in settings");
            }
            return;
        }
        if (!wasInRoom) {
            say("in Ice Path - auto on, reposition " + (cfg.isEtherwarpReposition() ? "on" : "off"));
        }
        wasInRoom = true;
        CAMERA.keep(client.player);
        if (!GUARD.solverOn(IcePathSolverConfig.getInstance().isEnabled())) {
            say("waiting: Ice Path Solver is off");
            CAMERA.release(client.player);
            return;
        }
        IcePathSolverFeature.scanNow(client);
        List<Vec3> path = IcePathSolverFeature.getPath();
        Silverfish fish = IcePathSolverFeature.getSilverfish();
        LocalPlayer player = client.player;
        if (!GUARD.fresh()) {
            say("waiting: solver data predates this world");
            return;
        }
        if (CHEST.isActive() || CHEST.isOwed()) {
            CHEST.start();
            CHEST.tick(client);
            return;
        }
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            say("waiting: a screen is open");
            return;
        }
        // At the exit but not taken away yet: the chest is locked until it is.
        boolean leaving = fish != null && firstShoveTick >= 0 && path.size() == 1
                && SessionRecorderSink.tick() - IcePathSolverFeature.restsAt() < EXIT_TICKS;
        if (firstShoveTick >= 0 && !CHEST.isFinished() && !leaving
                && ((fish == null && stopsLeftAtShove <= 1) || path.size() == 1)) {
            // Solved: the silverfish is out (Hypixel takes it away at the exit). Secret Aura skips Ice Path, so its chest is ours.
            LOGGER.info("[AutoIcePath] solved: fish={} stops left at the last hit={} pathSize={} hits at the last cell={} bow={} -"
                            + " starting the reward chest, {} tick(s) since the first hit (tick {})",
                    fish == null ? "gone" : AutoPuzzleUtil.fmt(fish.blockPosition()), stopsLeftAtShove, path.size(), shovesAtCell, bow,
                    SessionRecorderSink.tick() - firstShoveTick, SessionRecorderSink.tick());
            REPOSITION.cancel(client);
            AutoReposition.releaseSneak(client);
            CHEST.start(CAMERA, player);
            CHEST.tick(client);
            return;
        }
        if (fish == null) {
            say("waiting: the solver has no silverfish");
            CAMERA.release(player); // gone without a hit of ours: nothing to hold his view for
            return;
        }
        if (path.size() < 2 && !leaving) {
            say(path.isEmpty() ? "waiting: the solver has no path yet" : "done: the silverfish is at the exit");
            if (!path.isEmpty()) {
                CAMERA.release(player);
            }
            return;
        }
        if (REPOSITION.isActive()) {
            REPOSITION.tick(client);
            if (REPOSITION.isActive() || !AutoReposition.landedThisTick()) {
                say(REPOSITION.isActive() ? "waiting: etherwarp reposition under way"
                        : "waiting: etherwarp reposition ended without a landing this tick");
                if (!REPOSITION.isActive()) {
                    NEVER_REACHED.add(warpSpot);
                }
                return;
            }
            LOGGER.info("[AutoIcePath] reposition landed at {} (tick {})", AutoPuzzleUtil.fmt(player.blockPosition()),
                    SessionRecorderSink.tick());
            // Landed this tick: carry on below, so that a second warp (onto the cell after a hop that sees it) or the turn starts now.
        }
        boolean reposition = cfg.isEtherwarpReposition();
        boolean moving = IcePathSolverFeature.isSilverfishMoving();
        BlockPos stop = BlockPos.containing(path.get(moving && !leaving ? 1 : 0)); // where it is or is going, at the solver's own ice height
        if (!stop.equals(shoveCell)) {
            shoveCell = stop;
            shovesAtCell = 0;
            searchedFrom = null;
        }
        if (leaving || moving && path.size() == 2) {
            // On its way out: he goes ahead, so that the chest's click waits for no warp and no turn.
            if (AutoPuzzleUtil.at(player, stop)) {
                CHEST.aimAhead(player, CAMERA);
            } else if (reposition) {
                warpToward(client, player, stop, false);
            }
            return;
        }
        if (shovesAtCell > 0 && answerDue()) {
            return; // the last hit's slide may still show
        }
        if (!bow && shovesAtCell >= MISSES_TO_BOW && AutoPuzzleUtil.holdShortbow(client, player) != AutoPuzzleUtil.BowState.NONE) {
            bow = true;
            LOGGER.info("[AutoIcePath] {} hits from {} moved nothing - the shortbow from now on (tick {})", shovesAtCell,
                    AutoPuzzleUtil.fmt(stop), SessionRecorderSink.tick());
        }
        BlockPos next = BlockPos.containing(path.get(moving ? 2 : 1));
        long restsAt = IcePathSolverFeature.restsAt();
        if (bow) {
            if (!AutoPuzzleUtil.at(player, stop)) {
                if (reposition || !moving) {
                    getOnto(client, player, stop, reposition);
                }
                return;
            }
            if (moving || !shoot(client, player, stop, next)) {
                return;
            }
        } else {
            long due = Math.max(restsAt + settle, nextHit);
            if (SessionRecorderSink.tick() < due || !strike(client, player, fish, stop, next)) {
                if (!prepare(client, player, fish, stop, next, restsAt, due, reposition) && !AutoPuzzleUtil.at(player, stop)
                        && (reposition || !moving)) {
                    getOnto(client, player, stop, reposition);
                }
                return;
            }
        }
        if (firstShoveTick < 0) {
            firstShoveTick = SessionRecorderSink.tick();
        }
        stopsLeftAtShove = path.size() - 1;
        shovesAtCell++;
        lastSaid = null; // whatever it waits on after this is news again
        LOGGER.info("[AutoIcePath] {} {} from {} toward the next stop {} (from {}, yaw {}, item {}), {} blocks short of it on screen {} tick(s) after"
                        + " its stop, {} stop(s) left (tick {})", bow ? "shot" : "hit", shovesAtCell, AutoPuzzleUtil.fmt(stop),
                AutoPuzzleUtil.fmt(next), AutoPuzzleUtil.fmt(player.blockPosition().below()), String.format(Locale.US, "%.1f", player.getYRot()),
                player.getMainHandItem().getHoverName().getString(),
                String.format(Locale.US, "%.1f", fish.position().distanceTo(Vec3.atBottomCenterOf(stop.above()))),
                restsAt == NEVER ? "any" : SessionRecorderSink.tick() - restsAt, path.size() - 1, SessionRecorderSink.tick());
        if (shovesAtCell == STUCK) {
            LOGGER.warn("[AutoIcePath] {} {} from {} and the silverfish has not moved", STUCK, bow ? "hits and shots" : "hits",
                    AutoPuzzleUtil.fmt(stop));
        }
    }

    /** A hit's slide may still be on its way to the client. */
    private static boolean answerDue() {
        return SessionRecorderSink.tick() - lastHit <= AutoPuzzleUtil.answerWindow();
    }

    /** The last hit was {@link #REFUSED}: it is no miss, the next one goes at once, and from here on each a tick later. */
    static void refused() {
        if (shovesAtCell > 0 && answerDue()) {
            shovesAtCell--;
            lastHit = nextHit = NEVER;
            settle = Math.min(MAX_SETTLE, settle + 1);
            LOGGER.info("[AutoIcePath] the hit came before the end of the slide - each {} tick(s) later now (tick {})", settle,
                    SessionRecorderSink.tick());
        }
    }

    /** The board direction from one stop to the next, a unit vector. */
    private static Vec3 way(BlockPos stop, BlockPos next) {
        return Vec3.atLowerCornerOf(next.subtract(stop)).normalize();
    }

    /**
     * Hits the silverfish so that it slides from {@code stop} toward {@code next}. False, nothing sent: the look the server has heard does not meet
     * it where it is drawn now, he holds a bow, or his own click goes this tick.
     */
    private static boolean strike(Minecraft client, LocalPlayer player, Entity fish, BlockPos stop, BlockPos next) {
        Vec3 way = way(stop, next);
        Vec3 eye = player.getEyePosition();
        AABB box = fish.getBoundingBox();
        if (!meets(client, player, AutoPuzzleUtil.heardLook(player), eye, box, way)
                || !meets(client, player, AutoPuzzleUtil.look(player.getYRot(), player.getXRot()), eye, box, way)
                || !armed(client, player) || AutoReposition.landedThisTick() || player.isUsingItem()
                || ActionGate.hisAttackOrSwapQueued(client) || ActionGate.hisUseGoesThisTick(client)
                || !ActionGate.tryAct(ActionGate.Actor.PUZZLE_WORLD)) {
            return false;
        }
        client.gameMode.attack(player, fish);
        McCompat.swingAttack(player);
        lastHit = SessionRecorderSink.tick();
        nextHit = lastHit + AttackCooldown.sameMobTicks(client);
        return true;
    }

    /**
     * What a hit at tick {@code due} needs, the look at least a tick before it (the server goes by the look of his last movement packet) and a
     * warp first where another spot lets it go sooner. False: he cannot hit it from here, and no such warp was found.
     */
    private static boolean prepare(Minecraft client, LocalPlayer player, Entity fish, BlockPos stop, BlockPos next, long restsAt, long due,
                                   boolean reposition) {
        Vec3 way = way(stop, next);
        Vec3 eye = player.getEyePosition();
        long now = SessionRecorderSink.tick();
        long soonest = Math.max(due, now + 1);
        long at = soonest - 1; // the first tick a hit can go from here
        AABB box = null;
        float[] look = null;
        while (look == null && at < soonest + DRAWN_LATE) {
            box = drawnAt(fish, stop, restsAt, ++at);
            look = lookAt(client, player, eye, box, way);
        }
        long warped = now + Math.max(1, REPOSITION.lastTravelTicks()) + (player.isShiftKeyDown() ? 1 : 2);
        if (reposition && (look == null || Math.max(due, warped) < at) && searchDue(player)) {
            BlockPos spot = spotBy(client, player, stop, way, drawnAt(fish, stop, restsAt, Math.max(soonest, warped)));
            if (spot != null && warp(client, spot, true)) {
                say("warping to " + AutoPuzzleUtil.fmt(spot) + " for the hit from " + AutoPuzzleUtil.fmt(stop));
                return true;
            }
            if (look != null) {
                searchedNothing(player);
            }
        }
        if (look == null) {
            return false;
        }
        if (at <= now + 2) {
            armed(client, player);
        }
        if (!meets(client, player, AutoPuzzleUtil.look(player.getYRot(), player.getXRot()), eye, box, way)) {
            CAMERA.engage(player);
            AutoPuzzleUtil.rotateCamera(player, look[0], look[1]);
        }
        return true;
    }

    /**
     * The silverfish's box as the client will draw it at the start of tick {@code at}: the next one moves it as the last one did, and at the end
     * of a slide it is {@link #DRAWN_LATE} ticks behind.
     */
    private static AABB drawnAt(Entity fish, BlockPos stop, long restsAt, long at) {
        Vec3 left = Vec3.atBottomCenterOf(stop.above()).subtract(fish.position()).multiply(1, 0, 1);
        double off = left.length();
        if (off < 1.0E-3) {
            return fish.getBoundingBox();
        }
        double then = at <= SessionRecorderSink.tick() + 1 ? off - Math.hypot(fish.getX() - fish.xo, fish.getZ() - fish.zo)
                : (restsAt + DRAWN_LATE - at) * IcePathSolverFeature.SLIDE_SPEED;
        return fish.getBoundingBox().move(left.scale(1 - Mth.clamp(then, 0, off) / off));
    }

    /** {yaw, pitch} from {@code eye} to the part of {@code box} nearest the line along {@code way}, or null when that look does not {@link #meets} it. */
    private static float[] lookAt(Minecraft client, LocalPlayer player, Vec3 eye, AABB box, Vec3 way) {
        Vec3 to = box.getCenter().subtract(eye);
        double side = to.x * way.z - to.z * way.x;
        double in = Mth.clamp(side, -INSET, INSET);
        double push = in != side || to.dot(way) < INSET ? INSET : 0;
        float[] look = AutoPuzzleUtil.direction(Vec3.ZERO, to.add(way.x * push - way.z * in, 0, way.z * push + way.x * in));
        return meets(client, player, AutoPuzzleUtil.look(look[0], look[1]), eye, box, way) ? look : null;
    }

    /** Whether {@code look} hits {@code box} from {@code eye}, in reach and with no block between, and shoves it along {@code way}. */
    private static boolean meets(Minecraft client, LocalPlayer player, Vec3 look, Vec3 eye, AABB box, Vec3 way) {
        if (Math.abs(look.x * way.z - look.z * way.x) > MAX_OFF * look.dot(way)) {
            return false;
        }
        Optional<Vec3> at = box.clip(eye, eye.add(look.scale(REACH)));
        return at.isPresent() && AutoPuzzleUtil.isPathClear(client.level, player, eye, at.get());
    }

    /** Whether he can hit with what he holds. If not, the swap goes: a bow in hand moves nothing on Hypixel, and a left click ability would go off. */
    private static boolean armed(Minecraft client, LocalPlayer player) {
        if (punches(player.getMainHandItem())) {
            return true;
        }
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (!stack.isEmpty() && punches(stack)) {
                AutoPuzzleUtil.swapTo(client, player, AutoIcePath::punches);
                return false;
            }
        }
        return true; // nothing better in the hotbar: two hits that move nothing bring out the shortbow
    }

    private static boolean punches(ItemStack stack) {
        return !(stack.getItem() instanceof ProjectileWeaponItem) && !AutoPuzzleUtil.loreContains(stack, "LEFT CLICK");
    }

    /**
     * The ice or the top of a wall near {@code stop} he can warp onto now and from there hit the silverfish both in {@code box}, where it is drawn
     * when the hit is due, and at rest, should it go late; the one whose looks are nearest {@code way}, or null.
     */
    private static BlockPos spotBy(Minecraft client, LocalPlayer player, BlockPos stop, Vec3 way, AABB box) {
        Vec3 middle = Vec3.atBottomCenterOf(stop.above());
        AABB rest = box.move(middle.x - box.getCenter().x, 0, middle.z - box.getCenter().z);
        float yaw = AutoPuzzleUtil.direction(Vec3.ZERO, way)[0];
        BlockPos best = null;
        double bestOff = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(stop.offset(-3, 0, -3), stop.offset(3, 1, 3))) {
            if (!TeleportUtils.landable(p) || NEVER_REACHED.contains(p) || AutoPuzzleUtil.at(player, p)) {
                continue;
            }
            Vec3 eye = Vec3.atBottomCenterOf(p.above()).add(0, AutoPuzzleUtil.EYE_SNEAKING, 0);
            float[] first = lookAt(client, player, eye, box, way);
            float[] late = first == null ? null : lookAt(client, player, eye, rest, way);
            if (late == null) {
                continue;
            }
            double off = Math.max(Math.abs(Mth.wrapDegrees(first[0] - yaw)), Math.abs(Mth.wrapDegrees(late[0] - yaw))) + eye.distanceTo(middle);
            if (off < bestOff && AutoPuzzleUtil.etherwarpAim(client.level, player, p) != null) {
                best = p.immutable();
                bestOff = off;
            }
        }
        return best;
    }

    private static boolean searchDue(LocalPlayer player) {
        return !player.position().equals(searchedFrom) || SessionRecorderSink.tick() - searchedAt >= SEARCH_AGAIN;
    }

    private static void searchedNothing(LocalPlayer player) {
        searchedFrom = player.position();
        searchedAt = SessionRecorderSink.tick();
    }

    /** One shortbow shot straight down, its yaw the board direction. False: nothing sent. Its arrow is never seen, so it teaches the shot interval nothing. */
    private static boolean shoot(Minecraft client, LocalPlayer player, BlockPos stop, BlockPos next) {
        long now = System.currentTimeMillis();
        if (AutoReposition.landedThisTick() || !AttackCooldown.shotReady(client, now - lastShotTime)) {
            return false;
        }
        if (AutoPuzzleUtil.holdShortbow(client, player) != AutoPuzzleUtil.BowState.HELD) {
            say("waiting: the shortbow is not in hand");
            return false;
        }
        CAMERA.engage(player); // before the aim turns him
        if (!AutoPuzzleUtil.useItemRotated(client, player, AutoPuzzleUtil.direction(Vec3.ZERO, way(stop, next))[0], 90f)) {
            say("held: the action gate refused the shot");
            return false;
        }
        lastShotTime = now;
        return true;
    }

    /** An etherwarp onto {@code spot}. The sneak stays down for the next one ({@code more}), or is let go of on the landing. */
    private static boolean warp(Minecraft client, BlockPos spot, boolean more) {
        REPOSITION.keepSneak = more;
        warpSpot = spot;
        return REPOSITION.start(client, spot, bow && more, false, false);
    }

    /** An etherwarp onto {@code cell}, or first onto an open one that sees it. */
    private static boolean warpToward(Minecraft client, LocalPlayer player, BlockPos cell, boolean more) {
        if (warp(client, cell, more)) {
            say("warping onto " + AutoPuzzleUtil.fmt(cell));
            return true;
        }
        if (searchDue(player)) {
            BlockPos hop = hopToward(client, player, cell);
            if (hop != null && warp(client, hop, true)) {
                say("no line onto " + AutoPuzzleUtil.fmt(cell) + " - warping to " + AutoPuzzleUtil.fmt(hop) + " first, which can see it");
                return true;
            }
            searchedNothing(player);
        }
        return false;
    }

    /**
     * Gets him onto the silverfish's cell. From the board itself its top face often cannot be seen: the eye is 1.27 above the ice, so the ray to
     * a cell more than a few blocks off runs along the maze's own one-block pillars. Three ways on, best first:
     * <ol>
     *   <li>one etherwarp straight onto the cell;</li>
     *   <li>two: onto an open board cell he CAN see, from which the cell can be seen, checked from that cell's own sneaking eye. A neighbor of
     *       the cell always qualifies when he can see it: the aim from one cell away is steep enough to clear any pillar;</li>
     *   <li>a walk, through the Interactive Map's pathing ({@link AutoPuzzleUtil#pathIfMapOn}, which honors the auto-puzzle pathing toggle), to
     *       the block above the cell.</li>
     * </ol>
     * Each refusal names itself once, so a stall says which of the three ran out.
     */
    private static void getOnto(Minecraft client, LocalPlayer player, BlockPos currSpot, boolean reposition) {
        if (Activities.isRunning("mapwarps")) {
            say("waiting: a map walk is under way toward " + AutoPuzzleUtil.fmt(currSpot));
            return; // a walk this started is still under way
        }
        if (reposition && warpToward(client, player, currSpot, true)) {
            return;
        }
        if (AutoPuzzleUtil.pathIfMapOn(currSpot, null)) {
            say("walking to the silverfish's cell " + AutoPuzzleUtil.fmt(currSpot) + " (reposition "
                    + (reposition ? "found no warp" : "is off") + ")");
            return;
        }
        say("waiting: cannot get onto the silverfish's cell " + AutoPuzzleUtil.fmt(currSpot) + " - "
                + (reposition ? "no etherwarp line onto it or onto a cell that sees it" : "Etherwarp Reposition is off")
                + ", and pathing / the Interactive Map is off");
        AutoPuzzleActivity.waitsForHim(CAMERA);
    }

    /**
     * The open board cell nearest the target that he can etherwarp onto and from which the target can be
     * etherwarped onto, or null. Board cells only: the ice at the solver's own height, with the maze layer above
     * it clear - the same read {@link IcePathSolverFeature} makes.
     */
    private static BlockPos hopToward(Minecraft client, LocalPlayer player, BlockPos target) {
        int[] cr = com.killer560.hub.dungeon.DungeonModel.currentRoomClayAndRotation();
        if (cr == null || client.level == null) {
            return null;
        }
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int row = 0; row < 17; row++) {
            for (int col = 0; col < 17; col++) {
                BlockPos ice = com.killer560.hub.puzzlesolvers.PuzzleCoords.real(23 - col, 66, 24 - row, cr);
                if (ice.getY() != target.getY() || ice.equals(target)
                        || !client.level.getBlockState(ice.above()).isAir()) {
                    continue;
                }
                double d = ice.distSqr(target);
                if (d >= bestDist) {
                    continue;
                }
                Vec3 eyeThere = new Vec3(ice.getX() + 0.5, ice.getY() + 1 + AutoPuzzleUtil.EYE_SNEAKING,
                        ice.getZ() + 0.5);
                if (TeleportUtils.getEtherwarpDirection(eyeThere, target, 57.0)
                        == null) {
                    continue;
                }
                if (AutoPuzzleUtil.etherwarpAim(client.level, player, ice) == null) {
                    continue;
                }
                best = ice;
                bestDist = d;
            }
        }
        return best;
    }

    private static void reset(Minecraft client) {
        if (firstShoveTick >= 0) {
            LOGGER.info("[AutoIcePath] reset: left the room, switched off or changed world after {} hit(s) at the last"
                            + " cell, {} tick(s) since the first one, chest finished={} (tick {})",
                    shovesAtCell, SessionRecorderSink.tick() - firstShoveTick, CHEST.isFinished(), SessionRecorderSink.tick());
        }
        firstShoveTick = -1L;
        REPOSITION.cancel(client);
        AutoReposition.releaseSneak(client);
        CAMERA.release(client.player);
        lastHit = nextHit = NEVER;
        settle = 0;
        searchedFrom = null;
        NEVER_REACHED.clear();
        lastShotTime = 0L;
        bow = false;
        stopsLeftAtShove = Integer.MAX_VALUE;
        CHEST.reset(client);
        shoveCell = null;
        shovesAtCell = 0;
    }
}
